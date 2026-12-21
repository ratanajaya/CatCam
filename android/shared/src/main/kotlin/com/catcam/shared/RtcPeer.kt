package com.catcam.shared

import com.catcam.shared.session.Status
import org.json.JSONObject
import org.webrtc.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit.SECONDS

/** The Station owns capture, EGL and the factory across peer replacements. */
interface StationMedia : AutoCloseable {
    val factory: PeerConnectionFactory
    fun status(nowMs: Long): Status
    fun live(observer: CapturerObserver?)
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
    val gathered = CompletableFuture<Unit>()
    override fun onAddTrack(receiver: RtpReceiver, streams: Array<MediaStream>) {
        val track = receiver.track() as? VideoTrack ?: return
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
    private val station: StationMedia? = null,
    egl: EglBase.Context? = null,
    sink: VideoSink? = null
) : AutoCloseable {
    private val config = configuration(settings)
    private val events = Events(sink)
    private val factory = station?.factory ?: PeerConnectionFactory.builder()
        .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl)).createPeerConnectionFactory()
    val pc = factory.createPeerConnection(config, events) ?: run {
        if (station == null) factory.dispose()
        error("Peer unavailable")
    }
    private var video: VideoSource? = null
    private var audio: AudioSource? = null
    private var videoTrack: VideoTrack? = null
    private var audioTrack: AudioTrack? = null
    private var attached = false

    fun offer(): String {
        check(station == null)
        pc.setAudioRecording(false)
        val recv = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
        pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, recv)
        pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, recv)
        val offer = Description()
        pc.createOffer(offer, MediaConstraints())
        return local(offer)
    }

    fun answer(offer: String): String {
        val media = checkNotNull(station)
        pc.setAudioPlayout(false)
        // Add tracks before applying the offer so they bind to the offered m-lines.
        val picture = factory.createVideoSource(false).also { video = it }
        picture.adaptOutputFormat(640, 360, 24)
        picture.capturerObserver.onCapturerStarted(true)
        val microphone = factory.createAudioSource(MediaConstraints()).also { audio = it }
        videoTrack = factory.createVideoTrack("picture", picture).also { pc.addTrack(it, listOf("station")) }
        audioTrack = factory.createAudioTrack("sound", microphone).also { pc.addTrack(it, listOf("station")) }
        remote(SessionDescription.Type.OFFER, offer)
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
        if (station == null) pc.dispose() else station.disposePeer(pc)
        if (attached) station?.live(null)
        video?.capturerObserver?.onCapturerStopped()
        videoTrack?.dispose()
        audioTrack?.dispose()
        video?.dispose()
        audio?.dispose()
        if (station == null) factory.dispose()
    }
}
