package com.catcam.shared

import android.os.SystemClock
import com.catcam.shared.session.*
import java.util.UUID
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.SessionDescription
import org.webrtc.VideoSink
import kotlinx.serialization.json.Json
import org.json.JSONObject

private fun JSONObject.scope() =
    Scope(getString("stationId"), getString("controllerId"), getString("sessionId"))

private fun JSONObject.message(key: String) =
    decodeMessage(Json.parseToJsonElement(getString(key)))

private fun PairApi.send(message: Message, sdp: String? = null) {
    val payload = JSONObject().put("stationId", message.scope.stationId)
        .put("message", JSONObject(message.toJson().toString()))
    call("send", payload.put("sdp", sdp))
}

internal fun PairApi.session(action: String, scope: Scope) = call(action, JSONObject()
    .put("stationId", scope.stationId).put("sessionId", scope.sessionId))

// One connection per foreground lifetime. Replace it after any uncertain exchange.
internal class StationLink(private val api: PairApi, private val media: StationMedia? = null) : AutoCloseable {
    private var connectionId = UUID.randomUUID().toString()
    private var scope: Scope? = null
    private var session: StationSession? = null
    private var peer: RtcPeer? = null
    private val log = Diagnostics()
    var failureLocation: String? = null
        private set
    private var reachable = false
    val streaming get() = peer != null

    override fun close() {
        resetSession()
        connectionId = UUID.randomUUID().toString()
    }

    private fun resetSession() {
        session?.close()
        session = null
        scope = null
        peer?.close()
        peer = null
    }

    fun heartbeat() {
        try {
            exchange()
        } catch (failure: Exception) {
            if (reachable) log.add(Event.LOST)
            reachable = false
            close()
            throw failure
        }
    }

    private fun exchange() {
        val sampledAt = SystemClock.elapsedRealtime()
        val beat = api.call("heartbeat", JSONObject().put("connectionId", connectionId))
        if (!reachable) log.add(Event.CONNECTED)
        reachable = true
        if (!beat.has("sessionId")) {
            if (session != null) resetSession()
            return
        }
        val current = beat.scope()
        val serverMs = beat.getLong("nowMs")
        if (current != scope) {
            session?.close()
            peer?.close()
            peer = null
            scope = current
            val fresh = StationSession(current, media?.status(serverMs) ?: Status(Lens.FRONT, false, false))
            session = fresh
            api.send(State(1, current, fresh.snapshot))
        }
        peer?.checkConnection()
        if (peer != null) {
            // Bound file reads by the remaining Controller lease, including network delay.
            val until = sampledAt + 15_000 - (serverMs - beat.getLong("watchingMs"))
            check(until > SystemClock.elapsedRealtime())
            if (peer?.heartbeat(beat.getLong("lastContactMs"), until, log) == true) {
                close()
                return
            }
        }
        peer?.processQuality()
        peer?.reportSafety()
        val active = checkNotNull(session)
        if (!beat.has("request")) {
            // A timer or safety stop can finish the clip without a Controller command.
            if (active.snapshot.status.recording?.current != null && media != null) {
                val updated = media.status(serverMs)
                if (updated != active.snapshot.status) {
                    if (updated.recording?.current == null) log.add(Event.STOPPED)
                    api.send(active.publish(updated))
                }
            }
            return
        }
        val request = beat.message("request") as Request
        // Include the whole round trip so a delayed response cannot extend the lease.
        val now = serverTimeMs(serverMs, sampledAt, SystemClock.elapsedRealtime())
        var answer: String? = null
        val reply = active.handle(request, true, now) { command ->
            when (command) {
                Command.ReadStatus -> Unit
                is Command.Intercom -> {
                    val applied = checkNotNull(peer).intercom(command.enabled)
                    log.add(if (!applied) Event.REJECTED else if (command.enabled) Event.CALL else Event.HANGUP)
                }
                is Command.DeleteClip -> {
                    check(streaming && media != null)
                    ClipStore(media.directory).delete(command.recordingId, command.clipId)
                    log.add(Event.DELETED)
                }
                is Command.StartRecording -> {
                    check(streaming && media != null)
                    require(command.durationMs == null || command.durationMs <= MAX_SAFE - serverMs - 60_000)
                    media.startRecording(request.requestId, command.durationMs)
                    log.add(if (media.recording) Event.RECORDING else Event.REJECTED)
                }
                is Command.StopRecording -> {
                    check(streaming && media != null)
                    media.stopRecording(command.recordingId)
                    log.add(Event.STOPPED)
                }
                is Command.SwitchLens -> {
                    check(streaming && media != null)
                    media.switchLens(command)
                }
                is Command.LiveView -> {
                    if (command.enabled) {
                        check(peer == null && media != null && beat.has("offer"))
                        val settings = api.session("ice", current)
                        check(settings.getLong("nowMs") < request.expiresAtMs)
                        val next = RtcPeer(settings, media.context, station = media)
                        peer = next
                        try {
                            answer = next.answer(beat.getString("offer"))
                        } catch (failure: Exception) {
                            if (BuildConfig.DEBUG) {
                                failureLocation = generateSequence<Throwable>(failure) { it.cause }.take(3).joinToString {
                                    it.javaClass.simpleName + " " + it.stackTrace.firstOrNull { line ->
                                        line.className.startsWith("com.catcam")
                                    }
                                }
                            }
                            throw failure
                        }
                        log.add(Event.LIVE)
                    } else {
                        peer?.close()
                        peer = null
                    }
                }
            }
            val sampledNow = serverTimeMs(serverMs, sampledAt, SystemClock.elapsedRealtime()) ?: serverMs
            media?.status(sampledNow) ?: active.snapshot.status
        }
        api.send(reply, answer)
        if (reply is Rejection && reply.code == Code.FAILED) close()
    }
}

internal class Viewer(
    private val api: PairApi,
    private val stationId: String,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime
) : AutoCloseable {
    private var scope: Scope? = null
    private var connection: RtcPeer? = null
    private var renewAt = Long.MAX_VALUE
    private lateinit var controller: ControllerSession
    val peer get() = checkNotNull(connection)

    private fun status() = api.call("status", JSONObject().put("stationId", stationId))

    suspend fun start(context: android.content.Context, egl: EglBase.Context, sound: Boolean = true, sink: VideoSink): Snapshot {
        val presence = status()
        check(presence.getBoolean("online"))
        val current = api.call("open", JSONObject().put("stationId", stationId)
            .put("connectionId", presence.getString("connectionId"))).scope()
        scope = current
        controller = ControllerSession(current)
        val settings = api.session("ice", current)
        if (settings.has("expiresAtMs")) renewAt = elapsed() +
            settings.getLong("expiresAtMs") - settings.getLong("nowMs") - 120_000
        connection = RtcPeer(settings, context.applicationContext, egl = egl, sink = sink)
        peer.pc.setAudioPlayout(sound)
        val offer = peer.offer()
        val timeout = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < timeout) {
            delay(300)
            val feed = status()
            check(feed.getBoolean("online") && feed.getString("sessionId") == current.sessionId)
            if (!feed.has("response")) continue
            val message = feed.message("response")
            if (!controller.receive(message)) continue
            check(controller.ready)
            val snapshot = checkNotNull(controller.snapshot)
            if (message is Ack) {
                check(snapshot.status.liveView)
                peer.remote(SessionDescription.Type.ANSWER, feed.getString("answer"))
                watch()
                return snapshot
            }
            val now = feed.getLong("nowMs")
            val request = Request(1, current, UUID.randomUUID().toString(), snapshot.revision,
                now, now + 14_000, Command.LiveView(true))
            check(controller.begin(request))
            api.send(request, offer)
        }
        throw ApiError(408)
    }

    val currentStatus get() = checkNotNull(controller.snapshot).status

    suspend fun change(command: Command): Status {
        require(command is Command.SwitchLens || command is Command.StartRecording || command is Command.StopRecording ||
            command is Command.Intercom || command is Command.DeleteClip)
        val current = checkNotNull(scope)
        val previous = checkNotNull(controller.snapshot)
        val now = api.session("watch", current).getLong("nowMs")
        val request = Request(1, current, UUID.randomUUID().toString(), previous.revision,
            now, now + 14_000, command)
        check(controller.begin(request))
        api.send(request)
        val timeout = SystemClock.elapsedRealtime() + 15_000
        var nextWatch = SystemClock.elapsedRealtime() + 4000
        while (SystemClock.elapsedRealtime() < timeout) {
            delay(300)
            if (SystemClock.elapsedRealtime() >= nextWatch) {
                watch()
                nextWatch = SystemClock.elapsedRealtime() + 4000
            }
            val feed = status()
            check(feed.getBoolean("online") && feed.getString("sessionId") == current.sessionId)
            if (!feed.has("response")) continue
            val message = feed.message("response")
            if (!controller.receive(message)) continue
            check(controller.ready)
            if (message is Ack) return message.snapshot.status.also { check(it.liveView) }
        }
        throw ApiError(408)
    }

    fun watch(): Boolean {
        peer.checkConnection()
        api.session("watch", checkNotNull(scope))
        if (currentStatus.recording?.current != null) {
            val feed = status()
            check(feed.getBoolean("online") && feed.getString("sessionId") == scope?.sessionId)
            if (feed.has("response")) {
                val update = feed.message("response")
                if (update is State) controller.receive(update)
            }
        }
        return elapsed() < renewAt
    }

    override fun close() {
        connection?.close()
        connection = null
        scope?.let { runCatching { api.session("hangup", it) } }
        scope = null
    }
}

internal data class Contact(val lastContactMs: Long?, val snapshot: Snapshot?)

internal suspend fun PairApi.readStatus(stationId: String): Contact {
    fun status() = call("status", JSONObject().put("stationId", stationId))
    val presence = status()
    if (!presence.getBoolean("online")) {
        return Contact(presence.optLong("lastContactMs").takeIf { it > 0 }, null)
    }
    val opened = call("open", JSONObject().put("stationId", stationId)
        .put("connectionId", presence.getString("connectionId")))
    val scope = opened.scope()
    val controller = ControllerSession(scope)
    val started = SystemClock.elapsedRealtime()
    var sent = false
    while (SystemClock.elapsedRealtime() - started < 15_000) {
        delay(500)
        val feed = status()
        check(feed.getBoolean("online") && feed.getString("sessionId") == scope.sessionId)
        if (!feed.has("response")) continue
        val response = feed.message("response")
        if (!controller.receive(response)) continue
        check(controller.ready)
        val current = checkNotNull(controller.snapshot)
        if (sent && response is Ack) return Contact(feed.getLong("lastContactMs"), current)
        val now = feed.getLong("nowMs")
        val request = Request(1, scope, UUID.randomUUID().toString(), current.revision,
            now, now + 10_000, Command.ReadStatus)
        check(controller.begin(request))
        send(request)
        sent = true
    }
    throw ApiError(408)
}
