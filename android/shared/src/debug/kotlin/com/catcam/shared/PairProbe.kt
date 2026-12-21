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
import androidx.compose.foundation.layout.Column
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
        val result = runCatching {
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
            if (targetContext.packageName == "com.catcam.station") {
                val challenge = client().call("challenge")
                step = "refresh"
                val api = client()
                check(api.call("inspect").getString("stationId") == challenge.getString("stationId"))
                station(api, challenge)
            } else {
                controller(client(), host as PairProbeActivity)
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

    private fun station(api: PairApi, challenge: JSONObject) {
        val claimed = peer("claim", challenge)
        val pending = api.call("inspect")
        val id = pending.getString("controllerId")
        check(claimed.getString("controllerId") == id)
        api.call("decide", JSONObject().put("pendingId", pending.getString("pendingId")).put("approve", true))
        if (media) {
            run {
                step = "record"
                withRecording { source ->
                    StationLink(api, source).use { link ->
                        repeat(if (relayTest) 3 else 2) { index ->
                            link.heartbeat()
                            peer("open")
                            link.heartbeat()
                            peer("live", JSONObject().put("relay", !hosted && index == 1))
                            step = "answer"
                            link.heartbeat()
                            check(link.streaming)
                            peer("sample")
                            if (controls && index == 0) {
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
                                for ((name, height) in listOf("LOW" to 180, "4K" to 180, "HIGH" to 720, "STANDARD" to 360)) {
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
                            } else if (controls) {
                                peer("stop")
                                link.heartbeat()
                                peer("stopped")
                                check(link.streaming && !source.recording)
                                measurements += "recording=true "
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
                    runBlocking { viewer.start(egl.eglBaseContext) { frames.countDown() } }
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
                    if (!node.isVisibleToUser || !node.isEnabled || bounds.isEmpty) return false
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
                MaterialTheme { Column { LiveView(api, id) { ended.countDown() } } }
            }
        }
        find("Retry Live View")
        peer("online")
        peer("sender", JSONObject().put("ui", true))
        find("Retry Live View", true)
        find("Front camera")
        find("Mute", true)
        find("Unmute", true)
        find("180p", true)
        find("Live limits · 180p · 10 fps · 350 kbps")
        find("Mute")
        find("720p", true)
        find("Quality unavailable. Current limits kept. Try again.")
        find("Live limits · 180p · 10 fps · 350 kbps")
        find("1024 MiB free • 256 MiB reserved")
        find("5 min", true)
        find("Start recording", true)
        find("Recording • Clip 1 · Front")
        val deadline = deadlineLabel(peer("deadline").getLong("deadlineMs"))
        find(deadline)
        find("Use rear camera", true)
        find("Rear camera")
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
        find("End Live View", true)
        check(ended.await(3, SECONDS))
        runOnMainSync { host.setContent {} }
        waitForIdleSync()
        measurements += "controls=true restoredDeadlineAndClips=true "
    }

    private fun controller(api: PairApi, host: PairProbeActivity) {
        val fixture = peer("challenge")
        val code = PairCode(fixture.getString("stationId"), fixture.getString("challenge"))
        step = "QR decode"
        val scanned = PairCode.decode(code.bitmap())
        check(scanned == code && runCatching { PairCode.parse("https://example.invalid") }.isFailure)
        step = "sign in"
        val claim = api.enroll(scanned, fixture.getString("email"), fixture.getString("password"))
        peer("confirm", claim)
        step = "read status"
        val result = runBlocking { api.readStatus(scanned.stationId) }
        check(result.snapshot?.revision == 1L && !result.snapshot.status.liveView)
        if (media) receive(api, scanned.stationId)
        if (controls) liveScreen(api, scanned.stationId, host)
        if (!hosted) {
            peer("offline")
            val unavailable = runCatching { runBlocking { api.readStatus(scanned.stationId) } }.exceptionOrNull()
            check(unavailable is IOException)
            peer("online")
        }
        peer("revoke")
        val revoked = runCatching {
            api.call("status", JSONObject().put("stationId", scanned.stationId))
        }.exceptionOrNull()
        check(revoked is ApiError && revoked.status == 403)
    }
}
