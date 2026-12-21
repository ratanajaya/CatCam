package com.catcam.station

import com.catcam.media.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS

internal class CameraProbe(val activity: PreviewActivity, val lens: Lens) : AutoCloseable {
    val capture = StationCapture(activity, activity.egl.eglBaseContext, lens)

    fun start() {
        val rendered = CountDownLatch(1)
        activity.view.addFrameListener({ rendered.countDown() }, 0f)
        capture.preview(activity.view)
        check(rendered.await(3, SECONDS)) { "Preview did not render" }
        val deadline = System.nanoTime() + SECONDS.toNanos(4)
        while (capture.frames.get() < 15 && System.nanoTime() < deadline) Thread.sleep(20)
        check(capture.frames.get() >= 15)
    }

    override fun close() {
        try {
            capture.preview(null)
            check(capture.idle && capture.activeLens == null)
            val video = capture.frames.get()
            val audio = capture.blocks.get()
            Thread.sleep(250)
            check(video == capture.frames.get() && audio == capture.blocks.get()) {
                "Media still arriving with no consumers"
            }
        } finally {
            capture.close()
        }
    }

    fun summary() = "$lens ${lens.width}x${lens.height} frames=${capture.frames.get()} " +
        "pcm=${capture.blocks.get()} closed=${capture.idle}"
}
