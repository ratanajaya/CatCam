package com.catcam.media

import android.content.Context
import org.webrtc.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS

internal class Camera(context: Context, egl: EglBase.Context, private val lens: Lens,
    private val consume: (VideoFrame) -> Unit) :
    CameraVideoCapturer.CameraEventsHandler, CapturerObserver, AutoCloseable {
    private val cameras = Camera2Enumerator(context)
    private val id = cameras.deviceNames.first {
        if (lens == Lens.FRONT) cameras.isFrontFacing(it) else cameras.isBackFacing(it)
    }
    private val capturer = checkNotNull(cameras.createCapturer(id, this))
    private val helper = checkNotNull(SurfaceTextureHelper.create("StationCamera", egl))
    private val ready = CountDownLatch(1)
    private val closed = CountDownLatch(1)
    @Volatile var failure: String? = null
        private set
    var rotation = 0
        private set

    fun start(context: Context) {
        capturer.initialize(helper, context, this)
        capturer.startCapture(lens.width, lens.height, 30)
        check(ready.await(10, SECONDS)) { "Camera startup timed out" }
        check(failure == null) { failure.orEmpty() }
    }

    override fun onFrameCaptured(frame: VideoFrame) {
        if (ready.count != 0L) {
            if (frame.buffer.width != lens.width || frame.buffer.height != lens.height) {
                onCameraError("Unexpected camera format")
                return
            }
            rotation = frame.rotation
            ready.countDown()
        }
        consume(frame)
    }

    override fun close() {
        try {
            capturer.stopCapture()
            if (failure == null) check(closed.await(6, SECONDS)) { "Camera did not close" }
        } finally {
            capturer.dispose()
            helper.dispose()
        }
    }

    override fun onCameraError(message: String) {
        failure = message
        ready.countDown()
    }
    override fun onCameraDisconnected() = onCameraError("Disconnected")
    override fun onCameraFreezed(message: String) = onCameraError(message)
    override fun onCameraClosed() = closed.countDown()
    override fun onCameraOpening(name: String) {}
    override fun onFirstFrameAvailable() {}
    override fun onCapturerStarted(success: Boolean) { if (!success) onCameraError("Open failed") }
    override fun onCapturerStopped() {}
}
