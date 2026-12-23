package com.catcam.media

import android.content.Context
import android.media.AudioFormat
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger

interface CaptureSink {
    fun onFrame(frame: VideoFrame)
    fun onPcm(data: ByteArray)
}

/** One per Station. Call blocking transitions off the UI and WebRTC callback threads. */
class StationCapture(context: Context, val egl: EglBase.Context, initial: Lens = Lens.FRONT) : AutoCloseable {
    private val app = context.applicationContext
    private val callbacks = Any()
    private var preview: VideoSink? = null
    private var live: CapturerObserver? = null
    private var recording: CaptureSink? = null
    private val mixer = VoiceMixer()
    private var intercom = false
    val audibleBlocks = AtomicInteger()
    val echoControl get() = device.platformAudioProcessingState.echoCancellation.isActive
    private var camera: Camera? = null
    val frames = AtomicInteger()
    val blocks = AtomicInteger()
    @Volatile private var firstAudio = CountDownLatch(1)
    @Volatile private var pendingPlayout: CountDownLatch? = null
    @Volatile private var boundary: AudioBoundary? = null
    private val device = JavaAudioDeviceModule.builder(app)
        .setSampleRate(48000)
        .setPlaybackSamplesReadyCallback { samples ->
            // The SDK calls this after writing to Android. Silence is valid during a call.
            pendingPlayout?.countDown()
            if (samples.sampleRate == 48000 && samples.channelCount == 1 &&
                samples.audioFormat == AudioFormat.ENCODING_PCM_16BIT && samples.data.size == 960) {
                synchronized(callbacks) {
                    if (intercom) {
                        if (recording != null) mixer.offer(samples.data)
                        if (samples.data.indices.step(2).any { kotlin.math.abs(samples.data[it+1].toInt()) > 1 }) {
                            audibleBlocks.incrementAndGet()
                        }
                    }
                }
            }
        }
        .setSamplesReadyCallback { samples ->
            if (samples.sampleRate == 48000 && samples.channelCount == 1 &&
                samples.audioFormat == AudioFormat.ENCODING_PCM_16BIT && samples.data.size == 960) {
                blocks.incrementAndGet()
                firstAudio.countDown()
                synchronized(callbacks) { recording?.onPcm(mixer.mix(samples.data)) }
            }
            boundary?.let {
                it.reached.countDown()
                it.resume.await(2, SECONDS)
            }
        }.createAudioDeviceModule()
    val factory: PeerConnectionFactory = PeerConnectionFactory.builder()
        .setAudioDeviceModule(device)
        .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl, false, true))
        .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl))
        .createPeerConnectionFactory()

    private val owners = CaptureOwners(object : Sources {
        override fun openCamera(lens: Lens) {
            val next = Camera(app, egl, lens) { frame ->
                frames.incrementAndGet()
                synchronized(callbacks) {
                    preview?.onFrame(frame)
                    recording?.onFrame(frame)
                    live?.onFrameCaptured(frame)
                }
            }
            try {
                next.start(app)
                camera = next
            } catch (error: Throwable) {
                next.close()
                throw error
            }
        }

        override fun closeCamera() {
            val previous = camera
            camera = null
            previous?.close()
        }

        override fun startMic() {
            check(app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED) { "Microphone permission required" }
            firstAudio = CountDownLatch(1)
            try {
                check(device.requestStartRecording()) { "Cannot acquire microphone" }
                check(firstAudio.await(3, SECONDS)) { "No microphone samples" }
            } catch (error: Throwable) {
                device.requestStopRecording()
                throw error
            }
        }
        override fun stopMic() = device.requestStopRecording()
    }, initial)

    val optics get() = camera?.optics
    @Synchronized fun adjust(zoom: Int, exposure: Int, torch: Boolean, infinity: Boolean) =
        checkNotNull(camera).adjust(zoom, exposure, torch, infinity)

    val lens get() = owners.lens
    @Synchronized internal fun select(next: Lens) = owners.select(next)
    val activeLens get() = if (camera == null) null else lens
    val rotation get() = checkNotNull(camera).rotation
    val idle get() = !owners.camera && !owners.mic

    private class AudioBoundary {
        val reached = CountDownLatch(1)
        val resume = CountDownLatch(1)
    }

    // The SDK decides to forward a block to native WebRTC before the blocking
    // read. Detach the sender between reads so a late block can't hit a freed buffer.
    fun disposePeer(pc: PeerConnection) = atAudioBoundary { pc.dispose() }

    fun atAudioBoundary(action: () -> Unit) {
        val pause = AudioBoundary()
        boundary = pause
        try {
            pause.reached.await(1, SECONDS)
            action()
        } finally {
            boundary = null
            pause.resume.countDown()
        }
    }

    @Synchronized fun preview(sink: VideoSink?) {
        if (sink != null) owners.acquire(Consumer.PREVIEW)
        synchronized(callbacks) { preview = sink }
        if (sink == null) owners.release(Consumer.PREVIEW)
    }

    @Synchronized fun live(observer: CapturerObserver?) {
        if (observer != null) owners.acquire(Consumer.LIVE)
        synchronized(callbacks) { live = observer }
        if (observer == null) owners.release(Consumer.LIVE)
    }

    @Synchronized fun record(sink: CaptureSink?) {
        if (sink != null) owners.acquire(Consumer.RECORD)
        synchronized(callbacks) {
            mixer.clear()
            recording = sink
        }
        if (sink == null) owners.release(Consumer.RECORD)
    }

    internal fun intercom(enabled: Boolean) = synchronized(callbacks) {
        intercom = enabled
        mixer.clear()
    }

    internal fun awaitPlayout(): Boolean {
        val block = CountDownLatch(1)
        pendingPlayout = block
        return try {
            block.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
        } finally {
            pendingPlayout = null
        }
    }

    internal fun muteSpeaker(muted: Boolean) = device.setSpeakerMute(muted)

    @Synchronized override fun close() {
        try {
            owners.close()
        } finally {
            factory.dispose()
            device.release()
        }
    }
}
