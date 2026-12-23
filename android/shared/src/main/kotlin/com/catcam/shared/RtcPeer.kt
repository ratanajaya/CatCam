package com.catcam.shared

import com.catcam.shared.session.Status
import com.catcam.shared.session.Command
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.webrtc.*
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit.SECONDS

/** The Station owns capture, EGL and the factory across peer replacements. */
interface StationMedia : AutoCloseable {
    val context: android.content.Context
    val directory: java.io.File
    val display: StationDisplay
    val camera: CameraSettings?
    var microphone: Boolean
    var speaker: Int
    fun adjust(next: CameraSettings)
    fun intercom(enabled: Boolean, incoming: VideoTrack?)
    fun awaitPlayout(): Boolean
    val factory: PeerConnectionFactory
    fun status(nowMs: Long): Status
    fun live(observer: CapturerObserver?)
    fun switchLens(command: Command.SwitchLens)
    fun startRecording(requestId: String, durationMs: Long?)
    fun stopRecording(recordingId: String)
    fun safety(): RecordingSafety
    val recording: Boolean
    fun atAudioBoundary(action: () -> Unit)
    fun disposePeer(connection: PeerConnection)
}

private class Description : SdpObserver {
    val created = CompletableFuture<SessionDescription>()
    val applied = CompletableFuture<Unit>()
    override fun onCreateSuccess(sdp: SessionDescription) { created.complete(sdp) }
    override fun onSetSuccess() { applied.complete(Unit) }
    override fun onCreateFailure(reason: String) { created.completeExceptionally(Exception("SDP creation failed")) }
    override fun onSetFailure(reason: String) { applied.completeExceptionally(Exception("SDP rejected")) }
}

private class Events(private val sink: VideoSink?) : PeerConnection.Observer {
    @Volatile var picture: VideoTrack? = null
    @Volatile var voice: AudioTrack? = null
    val gathered = CompletableFuture<Unit>()
    override fun onAddTrack(receiver: RtpReceiver, streams: Array<MediaStream>) {
        val incoming = receiver.track()
        if (incoming is AudioTrack) voice = incoming
        val track = incoming as? VideoTrack ?: return
        picture = track
        sink?.let { track.addSink(it) }
    }
    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
        if (state == PeerConnection.IceGatheringState.COMPLETE) gathered.complete(Unit)
    }
    override fun onIceCandidate(candidate: IceCandidate) {}
    override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) {}
    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
    override fun onIceConnectionReceivingChange(receiving: Boolean) {}
    override fun onSignalingChange(state: PeerConnection.SignalingState) {}
    override fun onAddStream(stream: MediaStream) {}
    override fun onRemoveStream(stream: MediaStream) {}
    override fun onDataChannel(channel: DataChannel) {}
    override fun onRenegotiationNeeded() {}
}

private fun configuration(settings: JSONObject): PeerConnection.RTCConfiguration {
    val servers = settings.getJSONArray("iceServers")
    val ice = (0 until servers.length()).map { i ->
        val server = servers.getJSONObject(i)
        val urls = server.getJSONArray("urls")
        PeerConnection.IceServer.builder(List(urls.length()) { urls.getString(it) })
            .setUsername(server.getString("username"))
            .setPassword(server.getString("credential")).createIceServer()
    }
    return PeerConnection.RTCConfiguration(ice).apply {
        enableIceGatheringOnAnyAddressPorts = true
        sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
        if (settings.getString("iceTransportPolicy") == "relay") {
            check(ice.isNotEmpty())
            iceTransportsType = PeerConnection.IceTransportsType.RELAY
        }
    }
}

internal class RtcPeer(
    settings: JSONObject,
    private val context: android.content.Context,
    private val station: StationMedia? = null,
    private val egl: EglBase.Context? = null,
    sink: VideoSink? = null
) : AutoCloseable {
    private val config = configuration(settings)
    private val events = Events(sink)
    private val callerAudio = if (station == null) CallerAudio(context) else null
    private val factory = station?.factory ?: PeerConnectionFactory.builder()
        .setAudioDeviceModule(checkNotNull(callerAudio).device)
        .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl, false, true))
        .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl)).createPeerConnectionFactory()
    val pc = factory.createPeerConnection(config, events) ?: run {
        if (station == null) factory.dispose()
        callerAudio?.device?.release()
        error("Peer unavailable")
    }
    private var video: VideoSource? = null
    private var audio: AudioSource? = null
    private var videoTrack: VideoTrack? = null
    private var audioTrack: AudioTrack? = null
    private var attached = false
    private var sender: RtpSender? = null
    private var outboundVideo: RtpSender? = null
    private var outboundAudio: RtpSender? = null
    private var caller: Caller? = null
    private var files: FileChannel? = null
    val library: ClipReader get() = checkNotNull(files)
    var management: Management? = null
        private set

    fun startCaller(video: Boolean, preview: VideoSink? = null): Boolean {
        check(caller == null)
        val next = Caller(factory, pc, checkNotNull(egl), checkNotNull(outboundVideo), checkNotNull(outboundAudio),
            checkNotNull(callerAudio), preview.takeIf { video })
        return try {
            next.start(context, video)
            caller = next
            true
        } catch (_: Exception) {
            next.close()
            false
        }
    }

    fun muteCaller(muted: Boolean) = checkNotNull(caller).mute(muted)
    fun stopCaller() {
        caller?.close()
        caller = null
    }

    fun intercom(enabled: Boolean): Boolean {
        val source = checkNotNull(station)
        if (enabled) {
            try {
                val voice = checkNotNull(events.voice)
                if (!voice.enabled()) check(voice.setEnabled(true))
                voice.setVolume(source.speaker / 100.0)
                source.intercom(true, events.picture)
                startCallAudio(pc::setAudioPlayout, source::awaitPlayout)
            } catch (_: Exception) {
                // A confirmed rollback can be reported in the normal Station snapshot.
                intercom(false)
                return false
            }
        } else {
            pc.setAudioPlayout(false)
            source.intercom(false, null)
        }
        return true
    }

    fun heartbeat(contact: Long, until: Long, log: Diagnostics): Boolean {
        val source = checkNotNull(station)
        files?.authorize(until)
        return management?.heartbeat(contact, log) { change ->
            when (change.setting) {
                Setting.MIC -> {
                    source.atAudioBoundary { setUplink(change.toggle()) }
                    source.microphone = change.toggle()
                }
                Setting.SPEAKER -> {
                    require(change.value in 0..100)
                    checkNotNull(events.voice).setVolume(change.value / 100.0)
                    source.speaker = change.value
                }
                Setting.BRIGHTNESS -> {
                    require(change.value == -1 || change.value in 5..100)
                    source.display.brightness = change.value
                }
                Setting.DIM_IDLE -> source.display.dimIdle = change.toggle()
                Setting.RESTART -> require(change.value == 1)
                else -> source.adjust(change.optics(checkNotNull(source.camera)))
            }
        } == true
    }
    private var channel: DataChannel? = null
    private var safetyChannel: DataChannel? = null
    private val safetyReports = SafetyReports()
    private val messages = ArrayBlockingQueue<String>(1)

    // A single ordered request at a time. Callbacks only copy bounded data.
    // Sender changes and disposal run on the same thread as the Station heartbeat.
    private fun controlChannels() {
        val managementInit = DataChannel.Init().apply { negotiated = true; id = 4 }
        management = Management(checkNotNull(pc.createDataChannel("catcam-management-v1", managementInit)), station)
        val fileInit = DataChannel.Init().apply { negotiated = true; id = 6 }
        files = FileChannel(checkNotNull(pc.createDataChannel("catcam-files-v1", fileInit)), station?.let { ClipStore(it.directory) })
        val safetyInit = DataChannel.Init().apply { negotiated = true; id = 2 }
        safetyChannel = pc.createDataChannel("catcam-safety-v1", safetyInit)
        if (station == null) safetyChannel?.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previous: Long) {}
            override fun onStateChange() {}
            override fun onMessage(buffer: DataChannel.Buffer) {
                if (!buffer.binary && buffer.data.remaining() in 1..128) {
                    safetyReports.receive(Charsets.UTF_8.decode(buffer.data).toString(), android.os.SystemClock.elapsedRealtime())
                }
            }
        })
        val init = DataChannel.Init().apply { negotiated = true; id = 0 }
        channel = pc.createDataChannel("catcam-quality-v1", init)?.also {
            it.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(previous: Long) {}
                override fun onStateChange() {}
                override fun onMessage(buffer: DataChannel.Buffer) {
                    if (!buffer.binary && buffer.data.remaining() in 1..16) {
                        messages.offer(Charsets.US_ASCII.decode(buffer.data).toString())
                    }
                }
            })
        }
    }

    fun reportSafety() {
        val output = safetyChannel ?: return
        if (output.state() != DataChannel.State.OPEN || output.bufferedAmount() != 0L) return
        val text = Json.encodeToString(checkNotNull(station).safety())
        output.send(DataChannel.Buffer(ByteBuffer.wrap(text.toByteArray()), false))
    }

    fun safety() = safetyReports.latest(android.os.SystemClock.elapsedRealtime())

    private fun send(value: String): Boolean {
        val data = ByteBuffer.wrap(value.toByteArray(Charsets.US_ASCII))
        return channel?.send(DataChannel.Buffer(data, false)) == true
    }

    fun requestQuality(quality: LiveQuality): Boolean {
        val control = channel ?: return false
        if (control.state() != DataChannel.State.OPEN || !send(quality.name)) return false
        // Never reuse this exchange after an uncertain outcome.
        return when (messages.poll(8, SECONDS)) {
            quality.name -> true
            "REJECTED" -> false
            else -> error("Quality unconfirmed")
        }
    }

    fun processQuality() {
        val request = messages.poll() ?: return
        check(send(qualityReply(request, ::applyQuality)))
    }

    private fun applyQuality(quality: LiveQuality): Boolean {
        val target = checkNotNull(sender)
        val params = target.parameters
        val encoding = params.encodings.singleOrNull() ?: return false
        encoding.maxBitrateBps = quality.kbps * 1000
        encoding.maxFramerate = quality.fps
        if (!target.setParameters(params)) return false
        checkNotNull(video).adaptOutputFormat(quality.width, quality.height, quality.fps)
        return true
    }

    fun offer(): String {
        check(station == null)
        pc.setAudioRecording(false)
        val sendReceive = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
        outboundVideo = pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, sendReceive).sender
        outboundAudio = pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, sendReceive).sender
        controlChannels()
        val offer = Description()
        pc.createOffer(offer, MediaConstraints())
        return local(offer)
    }

    private fun setUplink(enabled: Boolean) {
        val track = checkNotNull(audioTrack)
        if (track.enabled() != enabled) track.setEnabled(enabled)
        check(track.enabled() == enabled)
    }

    fun answer(offer: String): String {
        val media = checkNotNull(station)
        pc.setAudioPlayout(false)
        // Add tracks before applying the offer so they bind to the offered m-lines.
        val picture = factory.createVideoSource(false).also { video = it }
        picture.capturerObserver.onCapturerStarted(true)
        val microphone = factory.createAudioSource(MediaConstraints()).also { audio = it }
        videoTrack = factory.createVideoTrack("picture", picture).also { sender = pc.addTrack(it, listOf("station")) }
        audioTrack = factory.createAudioTrack("sound", microphone).also { pc.addTrack(it, listOf("station")) }
        setUplink(media.microphone)
        if (offer.contains("m=application ")) controlChannels()
        remote(SessionDescription.Type.OFFER, offer)
        check(applyQuality(LiveQuality.STANDARD))
        media.live(picture.capturerObserver)
        attached = true
        val answer = Description()
        pc.createAnswer(answer, MediaConstraints())
        return local(answer)
    }

    private fun local(sdp: Description): String {
        val local = Description()
        pc.setLocalDescription(local, sdp.created.get(5, SECONDS))
        local.applied.get(5, SECONDS)
        events.gathered.get(10, SECONDS)
        return pc.localDescription.description
    }

    fun remote(type: SessionDescription.Type, value: String) {
        val remote = Description()
        pc.setRemoteDescription(remote, SessionDescription(type, value))
        remote.applied.get(5, SECONDS)
    }

    fun checkConnection() {
        check(pc.connectionState() !in listOf(PeerConnection.PeerConnectionState.FAILED,
            PeerConnection.PeerConnectionState.DISCONNECTED, PeerConnection.PeerConnectionState.CLOSED))
    }

    override fun close() {
        files?.close()
        management?.close()
        stopCaller()
        station?.let { media ->
            intercom(false)
            media.camera?.takeIf { it.torch }?.let { runCatching { media.adjust(it.copy(torch = false)) } }
        }
        if (station == null) safetyChannel?.unregisterObserver()
        safetyChannel?.dispose()
        channel?.unregisterObserver()
        channel?.dispose()
        if (station == null) pc.dispose() else station.disposePeer(pc)
        if (attached) station?.live(null)
        video?.capturerObserver?.onCapturerStopped()
        videoTrack?.dispose()
        audioTrack?.dispose()
        video?.dispose()
        audio?.dispose()
        if (station == null) factory.dispose()
        callerAudio?.device?.release()
    }
}
