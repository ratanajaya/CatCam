package com.catcam.shared

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_DENIED
import android.os.Bundle
import android.os.SystemClock
import android.graphics.Rect
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import java.io.File
import java.util.UUID
import androidx.compose.material3.MaterialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.IOException
import org.webrtc.EglBase
import org.webrtc.RTCStatsReport
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS

/** ADB-only fixture. No credentials, IDs or challenges in arguments or results. */
open class PairProbe : Instrumentation() {
    private lateinit var args: Bundle
    private lateinit var fixture: String
    private var step = "setup"
    private val media get() = args.getString("media") == "true"
    protected val controls get() = args.getString("controls") == "true"
    protected val extended get() = controls && args.getString("scenario") != "monitor"
    private val featuresOnly get() = args.getString("scenario") == "features"
    private val callOnly get() = args.getString("scenario") == "call"
    private val isStation get() = targetContext.packageName.removeSuffix(".displayprobe") == "com.catcam.station"
    private lateinit var hostActivity: PairProbeActivity
    private val hosted get() = args.getString("hosted") == "true"
    private val relayTest get() = args.getString("relay") == "true"
    private var measurements = ""

    override fun onCreate(arguments: Bundle) {
        super.onCreate(arguments)
        args = arguments
        start()
    }

    override fun onStart() {
        val identity = DeviceIdentity(targetContext, "catcam-probe")
        // Match normal foreground app networking and capture policy on the phone.
        val host = startActivitySync(Intent(targetContext, PairProbeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        hostActivity = host as PairProbeActivity
        val result = runCatching {
            if (args.getString("displayOnly") == "true") {
                step = "render shared texture"
                displayProbe(args.getString("unsharedControl") == "true")
                measurements = "renderedMagenta=true"
                return@runCatching
            }
            if (args.getString("deniedOnly") == "true") {
                check(targetContext.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PERMISSION_DENIED)
                if (isStation) {
                    check(runCatching { targetContext.applicationContext.let { it as CatCamApp }.stationMedia()!!.use {
                        it.live(object : org.webrtc.CapturerObserver {
                            override fun onCapturerStarted(success: Boolean) {}
                            override fun onCapturerStopped() {}
                            override fun onFrameCaptured(frame: org.webrtc.VideoFrame) {}
                        })
                    } }.isFailure)
                } else {
                    val egl = EglBase.create()
                    try {
                        RtcPeer(JSONObject("""{"iceServers":[],"iceTransportPolicy":"all"}"""), targetContext, egl = egl.eglBaseContext).use {
                            it.offer()
                            check(!it.startCaller(true))
                            check(!it.startCaller(false))
                        }
                    } finally { egl.release() }
                }
                measurements = "denied=true"
                return@runCatching
            }
            fun local(name: String) = "http://127.0.0.1:" + args.getString(name)!!.toInt()
            fixture = local("fixture")
            fun client(): PairApi {
                if (hosted) {
                    check(BuildConfig.ENDPOINT.startsWith("https://") && BuildConfig.FIREBASE_KEY.isNotEmpty())
                    return PairApi(identity)
                }
                val auth = local("auth")
                return PairApi(identity, local("api"), "demo",
                    "$auth/identitytoolkit.googleapis.com", "$auth/securetoken.googleapis.com")
            }
            identity.clear()
            if (hosted) {
                val enrolled = client().call("inspect")
                peer("identity", JSONObject().put("uid", enrolled.getString("stationId")))
            }
            if (!media) {
                check(targetContext.checkSelfPermission(android.Manifest.permission.CAMERA) == PERMISSION_DENIED)
                check(targetContext.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PERMISSION_DENIED)
            }
            if (isStation) {
                val challenge = client().call("issueCode")
                step = "refresh"
                val api = client()
                check(api.call("inspect").getString("stationId") == challenge.getString("stationId"))
                station(api, challenge)
            } else {
                controller(client(), hostActivity)
            }
        }
        runOnMainSync { host.finish() }
        identity.clear()
        val error = result.exceptionOrNull()
        val summary = if (error == null) "PairProbe passed $measurements"
            else "PairProbe failed at $step (${error.javaClass.simpleName} ${(error as? ApiError)?.status}) $measurements " +
                error.stackTrace.firstOrNull { it.className.startsWith("com.catcam") }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", summary) })
    }

    private fun peer(action: String, body: JSONObject = JSONObject()): JSONObject {
        step = action
        return postJson("$fixture/$action", body)
    }

    private fun waitForReply(link: StationLink, action: String, body: JSONObject = JSONObject()) {
        val end = SystemClock.elapsedRealtime() + 60000
        do {
            Thread.sleep(150)
            link.heartbeat()
            check(SystemClock.elapsedRealtime() < end)
        } while (!peer(action, body).getBoolean("ready"))
    }

    private fun settings(link: StationLink, lens: String) {
        waitForReply(link, "health", JSONObject().put("lens", lens))
        fun change(key: String, value: Int, allowed: Boolean = true) {
            val body = JSONObject().put("lens", lens).put("setting", key)
                .put("value", value.toString()).put("allowed", allowed)
            peer("adjust", body)
            waitForReply(link, "adjusted", body)
            measurements += "$key=$value/$allowed "
        }
        if (lens == "FRONT") {
            change("TORCH", 1, false)
            change("INFINITY", 1, false)
            change("ZOOM", 2000, false)
            change("ZOOM", 15)
            change("EXPOSURE", -2)
            change("SPEAKER", 75)
            change("SPEAKER", 100)
            change("MIC", 0)
            change("MIC", 1)
            change("BRIGHTNESS", 25)
            change("BRIGHTNESS", -1)
            change("DIM_IDLE", 1)
            change("DIM_IDLE", 0)
        } else {
            change("INFINITY", 1)
            change("INFINITY", 0)
            change("TORCH", 1)
            change("TORCH", 0)
        }
    }

    protected open fun counters(source: StationMedia) = 0 to 0
    protected open fun speakerTone(): String = "unavailable"

    // Simulate the decoder's external texture without camera access or a server.
    private fun displayProbe(unsharedControl: Boolean) {
        val root = EglBase.create()
        // Optional negative control reproduces v10's unrelated display root.
        val separate = if (unsharedControl) EglBase.create() else null
        val display = StationDisplay((separate ?: root).eglBaseContext)
        val helper = checkNotNull(org.webrtc.SurfaceTextureHelper.create("Test caller", root.eglBaseContext))
        helper.setTextureSize(320, 180)
        val surface = android.view.Surface(helper.surfaceTexture)
        try {
            helper.startListening(display.video)
            runOnMainSync {
                display.caller = true
                hostActivity.setContent { MaterialTheme { StationScreen(display, dedicated = true, exit = {}) } }
            }
            waitForIdleSync()
            fun draw() {
                val canvas = surface.lockCanvas(null)
                canvas.drawColor(android.graphics.Color.MAGENTA)
                surface.unlockCanvasAndPost(canvas)
            }
            repeat(8) { draw(); Thread.sleep(100) }
            checkCallerPicture { draw() }
            checkExitLayout()
        } finally {
            helper.stopListening()
            runOnMainSync { display.caller = false }
            waitForIdleSync()
            surface.release()
            helper.dispose()
            separate?.release()
            root.release()
        }
    }

    private fun checkExitLayout() {
        fun exitBounds(node: AccessibilityNodeInfo): Rect? {
            if (!node.refresh() || node.packageName != targetContext.packageName) return null
            if (node.text?.toString() == "Hold to exit kiosk" && node.isVisibleToUser) {
                return Rect().also { node.getBoundsInScreen(it) }
            }
            return (0 until node.childCount).firstNotNullOfOrNull { node.getChild(it)?.let(::exitBounds) }
        }
        val automation = uiAutomation
        val exit = (1..25).firstNotNullOfOrNull {
            Thread.sleep(100)
            automation.rootInActiveWindow?.let(::exitBounds)
        }
        checkNotNull(exit) { "Exit control not found" }
        val picture = Rect()
        runOnMainSync {
            val video = renderers().single()
            val (x, y) = IntArray(2).also { video.getLocationOnScreen(it) }
            picture.set(x, y, x + video.width, y + video.height)
        }
        measurements += "video=${picture.toShortString()} exit=${exit.toShortString()} "
        check(!picture.isEmpty && !exit.isEmpty && picture.bottom <= exit.top) { "Exit covers caller" }
    }

    private fun renderers(): List<org.webrtc.SurfaceViewRenderer> = buildList {
        fun visit(view: android.view.View) {
            if (view is org.webrtc.SurfaceViewRenderer && view.isShown) add(view)
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) visit(view.getChildAt(i))
            }
        }
        android.view.inspector.WindowInspector.getGlobalWindowViews().forEach(::visit)
    }

    private fun checkSelfView(expected: Boolean) {
        val frame = CountDownLatch(1)
        val remote = Rect()
        val preview = Rect()
        fun measure(view: android.view.View, result: Rect) {
            val (x, y) = IntArray(2).also { view.getLocationOnScreen(it) }
            result.set(x, y, x + view.width, y + view.height)
        }
        waitForIdleSync()
        runOnMainSync {
            val views = renderers()
            views.singleOrNull { it.contentDescription == "Station camera" }?.let { measure(it, remote) }
            views.singleOrNull { it.contentDescription == "Your camera" }?.let { self ->
                measure(self, preview)
                self.addFrameListener({ frame.countDown() }, 0f)
            }
        }
        check(!remote.isEmpty && !preview.isEmpty == expected)
        if (expected) {
            measurements += "station=${remote.toShortString()} self=${preview.toShortString()} "
            check(remote.contains(preview)) { "Self view is outside the Station picture" }
            check(preview.width() < remote.width() && preview.height() < remote.height())
            check(frame.await(3, SECONDS)) { "No self-view frames" }
        }
    }

    // receiver.mjs sends a magenta canvas with a moving cyan stripe. A decoder
    // frame count alone also passes when GL cannot sample the decoder texture.
    private fun checkCallerPicture(requestFrame: () -> Unit = {}) {
        val result = CompletableFuture<Boolean>()
        runOnMainSync {
            renderers().single().addFrameListener({ frame ->
                try {
                    val colors = IntArray(frame.width * frame.height)
                    frame.getPixels(colors, 0, frame.width, 0, 0, frame.width, frame.height)
                    val magenta = colors.count {
                        android.graphics.Color.red(it) > 180 && android.graphics.Color.green(it) < 80 &&
                            android.graphics.Color.blue(it) > 180
                    }
                    result.complete(magenta > colors.size / 2)
                } finally {
                    frame.recycle()
                }
            }, 0.125f)
        }
        requestFrame()
        val visible = result.get(3, SECONDS)
        measurements += "renderedMagenta=$visible "
        check(visible) { "Caller test picture did not render" }
    }

    private fun call(link: StationLink, source: StationMedia, loss: Boolean) {
        fun enable(value: Boolean) {
            val body = JSONObject().put("enabled", value)
            peer("call", body)
            link.heartbeat()
            peer("calling", body)
            check(source.display.caller == value && source.recording == !callOnly && link.streaming)
        }
        val initial = counters(source).second
        enable(true)
        Thread.sleep(2200)
        link.heartbeat()
        val (frames, blocks) = counters(source)
        measurements += "callerFrames=$frames audioBlocks=${blocks - initial} "
        check(frames > 0 && blocks > initial)
        checkCallerPicture()
        if (callOnly) {
            step = "exit layout"
            checkExitLayout()
            val audio = targetContext.getSystemService(android.media.AudioManager::class.java)
            check(audio.mode == android.media.AudioManager.MODE_IN_COMMUNICATION)
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                check(audio.communicationDevice?.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                measurements += "speaker=true volume=${audio.getStreamVolume(android.media.AudioManager.STREAM_VOICE_CALL)} "
            }
            measurements += "playingDb=${speakerTone()} "
        }
        if (!loss) {
            peer("mute", JSONObject().put("muted", true))
            Thread.sleep(700)
            val start = counters(source).second
            Thread.sleep(1600)
            val muted = counters(source).second - start
            measurements += "mutedBlocks=$muted "
            if (callOnly) measurements += "mutedDb=${speakerTone()} "
            check(muted < 10)
            peer("mute", JSONObject().put("muted", false))
            Thread.sleep(1800)
            val resumed = counters(source).second - start - muted
            measurements += "resumedBlocks=$resumed "
            if (callOnly) measurements += "resumedDb=${speakerTone()} "
            check(resumed > 50)
            enable(false)
            Thread.sleep(1600)
            link.heartbeat()
        }
    }

    private fun station(api: PairApi, challenge: JSONObject) {
        val claimed = peer("claim", challenge)
        val id = api.call("inspect").getString("controllerId")
        check(claimed.getString("controllerId") == id)
        if (callOnly) {
            check(!hosted && targetContext.packageName == "com.catcam.station.displayprobe")
            val app = targetContext.applicationContext as CatCamApp
            checkNotNull(app.stationMedia()).use { source ->
                runOnMainSync {
                    // Render the kiosk controls without changing device policy or locking the phone.
                    hostActivity.setContent { MaterialTheme { StationScreen(source.display, dedicated = true, exit = {}) } }
                }
                StationLink(api, source).use { link ->
                    link.heartbeat()
                    peer("open")
                    link.heartbeat()
                    peer("live")
                    link.heartbeat()
                    check(link.streaming)
                    peer("sample")
                    call(link, source, false)
                    check(!source.display.caller && link.streaming && !source.recording)
                }
            }
            api.call("revoke", JSONObject().put("controllerId", id))
            peer("revoked")
            return
        }
        if (media) {
            run {
                step = "record"
                withRecording { source ->
                    if (extended) runOnMainSync {
                        hostActivity.setContent { MaterialTheme { StationScreen(source.display) } }
                    }
                    StationLink(api, source).use { link ->
                        repeat(if (relayTest) 3 else 2) { index ->
                            link.heartbeat()
                            peer("open")
                            link.heartbeat()
                            peer("live", JSONObject().put("relay", !hosted && index == 1))
                            step = "answer"
                            link.heartbeat()
                            if (!link.streaming) measurements += "failed=${link.failureLocation} "
                            check(link.streaming)
                            peer("sample")
                            if (controls && index == 0) {
                                if (extended) settings(link, "FRONT")
                                peer("timer")
                                link.heartbeat()
                                check(source.recording)
                                val expires = SystemClock.elapsedRealtime() + 6500
                                while (source.recording && SystemClock.elapsedRealtime() < expires) Thread.sleep(200)
                                link.heartbeat()
                                peer("expired")
                                measurements += "expired=true "
                                peer("start")
                                link.heartbeat()
                                peer("started")
                                if (extended) call(link, source, false)
                                if (!featuresOnly) for ((name, height) in listOf("LOW" to 180, "4K" to 180, "HIGH" to 720, "STANDARD" to 360)) {
                                    peer("quality", JSONObject().put("name", name))
                                    val expected = JSONObject().put("name", if (name == "4K") "REJECTED" else name)
                                        .put("height", height.toString())
                                    // WebRTC can take several seconds to ramp back up after the low cap.
                                    val deadline = SystemClock.elapsedRealtime() + 25000
                                    do {
                                        Thread.sleep(250)
                                        link.heartbeat()
                                        check(SystemClock.elapsedRealtime() < deadline) { "Quality $name" }
                                    } while (!peer("qualityReply", expected).getBoolean("confirmed"))
                                    measurements += "$name=$height "
                                }
                                val rear = JSONObject().put("lens", "REAR")
                                peer("switch", rear)
                                link.heartbeat()
                                peer("switched", rear)
                                measurements += "rear=true "
                                if (extended) {
                                    settings(link, "REAR")
                                    peer("files")
                                    waitForReply(link, "download", JSONObject().put("resume", false))
                                    call(link, source, true)
                                }
                            } else if (controls) {
                                peer("stop")
                                link.heartbeat()
                                peer("stopped")
                                check(link.streaming && !source.recording)
                                measurements += "recording=true "
                                if (extended) {
                                    waitForReply(link, "download", JSONObject().put("resume", true))
                                    peer("delete")
                                    link.heartbeat()
                                    peer("deleted")
                                    peer("adjust", JSONObject().put("setting", "RESTART").put("lens", "REAR").put("value", "1"))
                                    repeat(12) {
                                        if (link.streaming) { Thread.sleep(200); link.heartbeat() }
                                    }
                                    check(!link.streaming)
                                    measurements += "files=true restart=true "
                                }
                            }
                            if (relayTest && index == 0) {
                                val deadline = SystemClock.elapsedRealtime() + 45_000
                                while (!peer("renewal").getBoolean("due")) {
                                    check(SystemClock.elapsedRealtime() < deadline)
                                    Thread.sleep(1000)
                                    link.heartbeat()
                                }
                                measurements += "realRenewal=true "
                            }
                            if (relayTest && index == 1) {
                                peer("drop")
                                val deadline = SystemClock.elapsedRealtime() + 25_000
                                while (link.streaming && SystemClock.elapsedRealtime() < deadline) {
                                    Thread.sleep(1000)
                                    try { link.heartbeat() } catch (_: IllegalStateException) { check(!link.streaming) }
                                }
                                check(!link.streaming)
                                link.heartbeat()
                                measurements += "transportLoss=true "
                            } else if (hosted) {
                                peer("offline") // Authorized hang-up, not an internet-outage test.
                                link.heartbeat()
                            } else if (index == 0) {
                                peer("offline")
                                check(runCatching { link.heartbeat() }.exceptionOrNull() is IOException)
                                if (extended) check(!source.display.caller && source.recording)
                                peer("online")
                            } else link.heartbeat()
                            check(!link.streaming)
                        }
                    }
                }
            }
            api.call("revoke", JSONObject().put("controllerId", id))
            peer("revoked")
            return
        }
        val link = StationLink(api)
        link.heartbeat()
        peer("open")
        link.heartbeat()
        peer("request")
        link.heartbeat()
        peer("ack")
        peer("offline")
        check(runCatching { link.heartbeat() }.exceptionOrNull() is IOException)
        peer("online")
        link.heartbeat()
        peer("reconnect")
        api.call("revoke", JSONObject().put("controllerId", id))
        peer("revoked")
    }

    protected open fun withRecording(block: (StationMedia) -> Unit): Unit = error("Station only")

    private val downloads by lazy { File(targetContext.cacheDir, "controller-test/${UUID.randomUUID()}") }

    private fun exerciseFiles(viewer: Viewer, index: Int) {
        if (index > 1) return
        step = "file channel $index"
        val reader = viewer.peer.library
        val end = SystemClock.elapsedRealtime() + 6000
        while (viewer.peer.management?.latest() == null && SystemClock.elapsedRealtime() < end) Thread.sleep(100)
        checkNotNull(viewer.peer.management?.latest())
        val clip = reader.page(0).single()
        val task = Download(downloads, clip)
        if (index == 0) {
            Preview(reader, clip).use {
                val bytes = ByteArray(64)
                check(it.readAt(0, bytes, 0, bytes.size) == bytes.size)
                check(it.readAt(clip.bytes - 8, bytes, 0, bytes.size) == 8)
                it.close()
                check(it.readAt(0, bytes, 0, bytes.size) == -1)
            }
            check(runCatching { task.copy(reader, { 0 }, { true }) {} }.exceptionOrNull() is NoSpace)
            var running = true
            check(runCatching { task.copy(reader, active = { running }) { running = false } }.isFailure)
            check(task.received == RANGE.toLong() && !task.saved.exists())
        } else {
            check(task.received == RANGE.toLong())
            task.copy(reader, active = { true }) {}
            check(task.received == 0L && task.saved.length() == clip.bytes)
            val played = CountDownLatch(1)
            val player = android.media.MediaPlayer()
            try {
                player.setDataSource(task.saved.path)
                player.setOnCompletionListener { played.countDown() }
                player.setVolume(0f, 0f)
                player.prepare()
                measurements += "duration=${player.duration} "
                check(player.duration > 3000)
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(task.saved.path)
                    check(retriever.frameAtTime != null)
                } finally { retriever.release() }
                player.start()
                check(played.await(8, SECONDS))
            } finally { player.release() }
            check(task.saved.delete())
            measurements += "resumed=${clip.bytes} played=true "
        }
    }

    private fun receive(api: PairApi, id: String) {
        val egl = EglBase.create()
        try {
            for ((index, relay) in (if (relayTest) listOf(true, true, true) else if (hosted) listOf(false, false) else listOf(false, true, true)).withIndex()) {
                peer("sender", JSONObject().put("relay", relay))
                var elapsed = 0L
                val viewer = if (relayTest) Viewer(api, id) else Viewer(api, id) { elapsed }
                viewer.use {
                    val frames = CountDownLatch(8)
                    step = "viewer relay=$relay"
                    runBlocking { viewer.start(targetContext, egl.eglBaseContext) { frames.countDown() } }
                    step = "frames relay=$relay"
                    val received = frames.await(15, SECONDS)
                    if (!received) {
                        val debug = CompletableFuture<RTCStatsReport>()
                        viewer.peer.pc.getStats { debug.complete(it) }
                        val types = debug.get(3, SECONDS).statsMap.values.filter { it.type == "local-candidate" }
                            .map { it.members["candidateType"].toString() }.distinct().joinToString(",")
                        measurements += "pc=${viewer.peer.pc.connectionState()} ice=${viewer.peer.pc.iceConnectionState()} candidates=$types "
                    }
                    check(received)
                    check(viewer.watch())
                    val report = CompletableFuture<RTCStatsReport>()
                    viewer.peer.pc.getStats { report.complete(it) }
                    val stats = report.get(3, SECONDS).statsMap
                    val audio = stats.values.first { it.type == "inbound-rtp" && it.members["kind"] == "audio" }
                    check(audio.members["bytesReceived"].toString().toLong() > 0)
                    val transport = stats.values.first { it.type == "transport" }
                    val pair = stats.getValue(transport.members["selectedCandidatePairId"].toString())
                    val route = stats.getValue(pair.members["localCandidateId"].toString()).members["candidateType"]
                    check((route == "relay") == relay)
                    measurements += "received=$route "
                    if (extended) exerciseFiles(viewer, index)
                    if (relayTest && index == 0) {
                        val deadline = SystemClock.elapsedRealtime() + 45_000
                        while (viewer.watch()) {
                            check(SystemClock.elapsedRealtime() < deadline)
                            Thread.sleep(1000)
                        }
                        measurements += "realRenewal=true "
                    } else if (relayTest && index == 1) {
                        peer("drop")
                        val deadline = SystemClock.elapsedRealtime() + 25_000
                        var lost = false
                        while (!lost && SystemClock.elapsedRealtime() < deadline) {
                            Thread.sleep(1000)
                            lost = runCatching { viewer.watch() }.isFailure
                        }
                        check(lost)
                        measurements += "transportLoss=true "
                    } else if (!relayTest) {
                        elapsed = 59 * 60_000L
                        check(!viewer.watch())
                    }
                }
            }
        } finally {
            egl.release()
        }
    }

    private fun liveScreen(api: PairApi, id: String, host: PairProbeActivity) {
        fun find(text: String, click: Boolean = false) {
            step = "UI $text click=$click"
            fun visit(node: AccessibilityNodeInfo): Boolean {
                if (!node.refresh() || node.packageName != targetContext.packageName) return false
                if (node.text?.toString() == text) {
                    if (!click) return true
                    val bounds = Rect()
                    node.getBoundsInScreen(bounds)
                    if (!node.isVisibleToUser || bounds.isEmpty) {
                        node.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                        return false
                    }
                    if (!node.isEnabled) return false
                    // Compose dialogs have their own window. Deliver clicks to that window's
                    // accessibility action instead of dispatching through the activity behind it.
                    if (text in listOf("Close player", "Cancel", "Delete clip")) {
                        var target: AccessibilityNodeInfo? = node
                        while (target != null && !target.isClickable) target = target.parent
                        return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                    }
                    // Dispatch inside this test activity only, using the rendered text bounds.
                    runOnMainSync {
                        val offset = IntArray(2)
                        host.window.decorView.getLocationOnScreen(offset)
                        val down = SystemClock.uptimeMillis()
                        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                                bounds.exactCenterX() - offset[0], bounds.exactCenterY() - offset[1], 0)
                            host.dispatchTouchEvent(event)
                            event.recycle()
                        }
                    }
                    return true
                }
                return (0 until node.childCount).any { node.getChild(it)?.let(::visit) == true }
            }
            val until = SystemClock.elapsedRealtime() + 15000
            while (SystemClock.elapsedRealtime() < until) {
                if (uiAutomation.rootInActiveWindow?.let(::visit) == true) {
                    if (click) {
                        waitForIdleSync()
                        Thread.sleep(400)
                    }
                    return
                }
                Thread.sleep(150)
            }
            error("Missing control")
        }
        peer("offline")
        val ended = CountDownLatch(1)
        runOnMainSync {
            host.setContent {
                MaterialTheme {
                    LiveView(api, id, downloads) { ended.countDown() }
                }
            }
        }
        find("Retry connection")
        peer("online")
        peer("sender", JSONObject().put("ui", true))
        find("Retry connection", true)
        find("Front camera")
        if (extended) {
            find("Video Call", true)
            find("Start video call", true)
            find("Video call active")
            val until = SystemClock.elapsedRealtime() + 8000
            while (!peer("caller").getBoolean("ready")) {
                check(SystemClock.elapsedRealtime() < until)
                Thread.sleep(250)
            }
            checkSelfView(true)
            find("Mute mic", true)
            find("Unmute mic", true)
            find("Hang up", true)
            find("Start voice call")
            checkSelfView(false)
            find("Start voice call", true)
            find("Voice call active")
            checkSelfView(false)
            find("Hang up", true)
            if (callOnly) {
                find("Start video call")
                checkSelfView(false)
                measurements += "selfView=true voiceOnly=true hangup=true "
                find("Disconnect", true)
                check(ended.await(3, SECONDS))
                runOnMainSync { host.setContent {} }
                waitForIdleSync()
                return
            }
            find("Manage", true)
            find("Battery 76% · Charging · 31.0 °C")
            find("No torch on this lens")
            find("Clips", true)
            find("Preview", true)
            find("Playing")
            find("Close player", true)
            find("Download", true)
            find("Download verified")
            find("Delete", true)
            find("Cancel", true)
            find("Delete", true)
            find("Delete clip", true)
            find("No clips here")
            check(ClipStore(downloads).list().size == 1)
            find("CCTV", true)
            measurements += "intercom=true voiceOnly=true preview=true delete=true "
        }
        find("Mute", true)
        find("Unmute", true)
        find("180p", true)
        find("Live limits · 180p · 10 fps · 350 kbps")
        find("Mute")
        find("720p", true)
        find("Quality unavailable. Current limits kept. Try again.")
        find("Live limits · 180p · 10 fps · 350 kbps")
        find("Record Video", true)
        find("1024 MiB free • 256 MiB reserved")
        find("5 min", true)
        find("Start recording on Station", true)
        find("Recording • Clip 1 · Front")
        val deadline = deadlineLabel(peer("deadline").getLong("deadlineMs"))
        find(deadline)
        find("CCTV", true)
        find("Use rear camera", true)
        find("Rear camera")
        find("Record Video", true)
        find("Saved on Station · 1 Front")
        find("Recording • Clip 2 · Rear")
        peer("interrupt")
        find("Connection lost. Retrying…")
        find("Recording • Clip 2 · Rear")
        find("Saved on Station · 1 Front")
        find(deadline)
        find("Stop recording", true)
        find("Stopped manually")
        find("Saved on Station · 1 Front, 2 Rear")
        peer("lowStorage")
        find("Low storage • Free up space on the Station")
        find("128 MiB free • 256 MiB reserved")
        find("Disconnect", true)
        check(ended.await(3, SECONDS))
        runOnMainSync { host.setContent {} }
        waitForIdleSync()
        measurements += "controls=true restoredDeadlineAndClips=true "
    }

    private fun controller(api: PairApi, host: PairProbeActivity) {
        val fixture = peer("challenge")
        step = "pair by code"
        val claim = api.call("pair", JSONObject().put("code", fixture.getString("code")))
        val stationId = claim.getString("stationId")
        check(stationId == fixture.getString("stationId"))
        peer("confirm", claim)
        step = "read status"
        val result = runBlocking { api.readStatus(stationId) }
        check(result.snapshot?.revision == 1L && !result.snapshot.status.liveView)
        try {
            if (media && !callOnly) receive(api, stationId)
            if (controls) liveScreen(api, stationId, host)
        } finally {
            if (extended && downloads.exists()) {
                for (file in checkNotNull(downloads.listFiles())) check(file.isFile && file.delete())
                check(downloads.delete())
            }
        }
        if (!hosted) {
            peer("offline")
            val unavailable = runCatching { runBlocking { api.readStatus(stationId) } }.exceptionOrNull()
            check(unavailable is IOException)
            peer("online")
        }
        peer("revoke")
        val revoked = runCatching {
            api.call("status", JSONObject().put("stationId", stationId))
        }.exceptionOrNull()
        check(revoked is ApiError && revoked.status == 403)
    }
}
