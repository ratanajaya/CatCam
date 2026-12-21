package com.catcam.station

import android.util.Base64
import org.webrtc.*
import com.catcam.media.StationCapture
import com.catcam.media.Intercom
import java.io.BufferedReader
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit.SECONDS

// Exchange complete, non-trickled descriptions over an adb reverse socket.
// No public signaling, STUN, TURN or recording on the PC.
internal class LivePeer(private val capture: StationCapture, private val intercom: Intercom? = null) : AutoCloseable {
    private val factory = capture.factory
    private val video = factory.createVideoSource(false)
    private val audio = factory.createAudioSource(MediaConstraints())
    private val picture = factory.createVideoTrack("picture", video)
    private val sound = factory.createAudioTrack("sound", audio)
    private val events = Events(intercom)
    private val pc = checkNotNull(factory.createPeerConnection(
        PeerConnection.RTCConfiguration(emptyList()).apply {
            enableIceGatheringOnAnyAddressPorts = true
        }, events))
    private val socket = Socket()
    private lateinit var input: BufferedReader
    private lateinit var output: PrintWriter

    fun connect(port: Int) {
        socket.connect(InetSocketAddress("127.0.0.1", port), 3000)
        socket.soTimeout = 20000
        input = socket.getInputStream().bufferedReader()
        output = PrintWriter(socket.getOutputStream(), true)
        video.adaptOutputFormat(640, 360, 24)
        video.capturerObserver.onCapturerStarted(true)
        capture.live(video.capturerObserver)
        pc.addTrack(picture, listOf("station"))
        pc.addTrack(sound, listOf("station"))
        val offer = Description()
        pc.createOffer(offer, MediaConstraints())
        val local = Description()
        pc.setLocalDescription(local, offer.created.get(5, SECONDS))
        local.applied.get(5, SECONDS)
        events.gathered.get(8, SECONDS)
        val sdp = pc.localDescription.description
        output.println(Base64.encodeToString(sdp.toByteArray(), Base64.NO_WRAP))
        val answer = String(Base64.decode(input.readLine(), Base64.DEFAULT))
        val remote = Description()
        pc.setRemoteDescription(remote, SessionDescription(SessionDescription.Type.ANSWER, answer))
        remote.applied.get(5, SECONDS)
        sample()
    }

    fun sample(signal: String = "sample") {
        output.println(signal)
        check(input.readLine() == "ok") { "Receiver failed to confirm media" }
    }

    override fun close() {
        socket.close()
        intercom?.close()
        capture.disposePeer(pc)
        capture.live(null)
        video.capturerObserver.onCapturerStopped()
        picture.dispose()
        sound.dispose()
        video.dispose()
        audio.dispose()
    }

    private class Description : SdpObserver {
        val created = CompletableFuture<SessionDescription>()
        val applied = CompletableFuture<Unit>()
        override fun onCreateSuccess(sdp: SessionDescription) { created.complete(sdp) }
        override fun onSetSuccess() { applied.complete(Unit) }
        override fun onCreateFailure(reason: String) { created.completeExceptionally(Exception(reason)) }
        override fun onSetFailure(reason: String) { applied.completeExceptionally(Exception(reason)) }
    }

    private class Events(private val intercom: Intercom?) : PeerConnection.Observer {
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<MediaStream>) {
            (receiver.track() as? VideoTrack)?.let { intercom?.incoming(it) }
        }
        val gathered = CompletableFuture<Unit>()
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
}
