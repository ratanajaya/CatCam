package com.catcam.shared

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_DENIED
import android.os.Bundle
import android.os.SystemClock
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
                controller(client())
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

    private fun controller(api: PairApi) {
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
