package com.catcam.shared

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import org.webrtc.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Live View negotiates return senders but opens neither Controller device until a call. */
internal class Caller(
    private val factory: PeerConnectionFactory,
    private val pc: PeerConnection,
    private val egl: EglBase.Context,
    private val picture: RtpSender,
    private val voice: RtpSender
) : AutoCloseable {
    private var camera: CameraVideoCapturer? = null
    private var helper: SurfaceTextureHelper? = null
    private var video: VideoSource? = null
    private var microphone: AudioSource? = null
    private var sound: AudioTrack? = null
    private var image: VideoTrack? = null

    fun start(context: Context, withVideo: Boolean) {
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        if (withVideo) {
            check(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            val cameras = Camera2Enumerator(context)
            val front = cameras.deviceNames.first(cameras::isFrontFacing)
            val capture = checkNotNull(cameras.createCapturer(front, null)).also { camera = it }
            val texture = checkNotNull(SurfaceTextureHelper.create("CallerCamera", egl)).also { helper = it }
            val source = factory.createVideoSource(false).also { video = it }
            val first = CompletableFuture<Boolean>()
            val observer = source.capturerObserver
            capture.initialize(texture, context, object : CapturerObserver by observer {
                override fun onCapturerStarted(success: Boolean) {
                    observer.onCapturerStarted(success)
                    if (!success) first.complete(false)
                }
                override fun onFrameCaptured(frame: VideoFrame) {
                    observer.onFrameCaptured(frame)
                    first.complete(true)
                }
            })
            capture.startCapture(640, 360, 20)
            check(first.get(5, TimeUnit.SECONDS))
            image = factory.createVideoTrack("caller-video", source)
            check(picture.setTrack(image, false))
        }
        val audio = factory.createAudioSource(MediaConstraints()).also { microphone = it }
        sound = factory.createAudioTrack("caller-voice", audio)
        check(voice.setTrack(sound, false))
        pc.setAudioRecording(true)
    }

    fun mute(muted: Boolean) {
        val track = checkNotNull(sound)
        track.setEnabled(!muted)
        check(track.enabled() == !muted)
    }

    override fun close() {
        pc.setAudioRecording(false)
        voice.setTrack(null, false)
        picture.setTrack(null, false)
        camera?.stopCapture()
        camera?.dispose()
        helper?.dispose()
        image?.dispose()
        video?.dispose()
        sound?.dispose()
        microphone?.dispose()
    }
}
