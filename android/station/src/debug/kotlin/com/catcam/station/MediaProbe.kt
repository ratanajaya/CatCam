package com.catcam.station

import com.catcam.media.*
import android.Manifest.permission.CAMERA
import android.Manifest.permission.RECORD_AUDIO
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.hardware.camera2.CameraManager
import android.media.MediaPlayer
import android.os.Bundle
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS

// Invoked by adb shell am instrument. No exported camera activity or network listener.
class MediaProbe : Instrumentation() {
    private lateinit var args: Bundle
    private val report = StringBuilder()

    override fun onCreate(arguments: Bundle) {
        super.onCreate(arguments)
        args = arguments
        start()
    }

    override fun onStart() {
        val result = runCatching { runProbe() }
        result.exceptionOrNull()?.let { report.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", "\n$report") })
    }

    private fun runProbe() {
        val mode = args.getString("mode")
        check(targetContext.checkSelfPermission(CAMERA) == PERMISSION_GRANTED) {
            "Camera denied. Preview unavailable."
        }
        if (mode != "preview") check(targetContext.checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED) {
            "Microphone denied"
        }
        val intent = Intent(targetContext, PreviewActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = startActivitySync(intent) as PreviewActivity
        try {
            check(activity.visible.await(10, SECONDS)) { "Unlock the phone" }
            if (mode != "preview") {
                require(mode in listOf("switch", "timer", "record", "live", "combined", "reconnect", "intercom"))
                exercise(activity, requireNotNull(mode))
                return
            }
            report.appendLine(inventory(activity.getSystemService(CameraManager::class.java)))
            for (lens in listOf(Lens.FRONT, Lens.REAR, Lens.FRONT)) {
                val camera = CameraProbe(activity, lens)
                camera.use { it.start() }
                report.appendLine(camera.summary())
            }
        } finally {
            runOnMainSync { activity.finish() }
            waitForIdleSync()
        }
    }

    private fun exercise(activity: PreviewActivity, mode: String) {
        val lens = Lens.valueOf(requireNotNull(args.getString("lens")))
        val camera = CameraProbe(activity, lens)
        val file = File(activity.cacheDir, "probe.mp4")
        camera.use {
            // Exercise a truly headless recording with no other source consumer.
            if (mode != "timer") camera.start()
            Recorder(activity, camera.capture, activity.cacheDir).use { recorder ->
                when (mode) {
                    "intercom" -> intercom(camera, recorder, file)
                    "reconnect" -> reconnect(camera.capture, recorder, file)
                    "switch" -> switchLenses(camera, recorder)
                    "timer" -> {
                        val start = recorder.start(duration = java.time.Duration.ofSeconds(4))
                        Thread.sleep(4800)
                        val result = checkNotNull(recorder.state())
                        check(result.id == start.id && result.current == null)
                        save(result, file, StopReason.EXPIRED)
                    }
                    "record" -> {
                        val start = recorder.start()
                        Thread.sleep(5000)
                        save(recorder.stop(start.id), file)
                    }
                    else -> LivePeer(camera.capture).use { peer ->
                        peer.connect(requireNotNull(args.getString("port")).toInt())
                        if (mode == "combined") {
                            Thread.sleep(1000)
                            peer.sample()
                            val start = recorder.start()
                            repeat(2) {
                                Thread.sleep(2000)
                                peer.sample()
                            }
                            Thread.sleep(1000)
                            save(recorder.stop(start.id), file)
                            peer.sample()
                            Thread.sleep(1500)
                        } else {
                            Thread.sleep(4000)
                        }
                        peer.sample()
                    }
                }
            }
        }
        report.appendLine(camera.summary())
        if (mode == "switch") {
            repeat(3) { playback(activity, File(activity.cacheDir, "switch$it.mp4")) }
        } else if (mode != "live") playback(activity, file)
    }

    private fun switchLenses(camera: CameraProbe, recorder: Recorder) {
        val start = recorder.start(duration = java.time.Duration.ofSeconds(15))
        Thread.sleep(2000)
        for (target in listOf(Lens.REAR, Lens.FRONT)) {
            val before = android.os.SystemClock.elapsedRealtime()
            val next = recorder.switchLens(start.id, target)
            val elapsed = android.os.SystemClock.elapsedRealtime() - before
            report.appendLine("Switch to $target took ${elapsed}ms, active=${camera.capture.activeLens}")
            check(next.deadlineMs == start.deadlineMs && next.id == start.id)
            check(next.current?.lens == target && camera.capture.activeLens == target)
            Thread.sleep(2000)
        }
        val clips = recorder.stop(start.id).completed
        check(clips.map { it.lens } == listOf(Lens.FRONT, Lens.REAR, Lens.FRONT))
        clips.forEachIndexed { i, clip ->
            check(clip.file.renameTo(File(camera.activity.cacheDir, "switch$i.mp4")))
        }
    }

    private fun intercom(camera: CameraProbe, recorder: Recorder, file: File) {
        val capture = camera.capture
        val start = recorder.start(duration = java.time.Duration.ofSeconds(40))
        checkNotNull(start.current)
        capture.preview(null)
        val display = camera.activity.view
        val rendered = CountDownLatch(1)
        display.addFrameListener({ rendered.countDown() }, 0f)
        Intercom(camera.activity, capture, display).use { call ->
            LivePeer(capture, call).use { peer ->
                peer.connect(requireNotNull(args.getString("port")).toInt())
                check(rendered.await(5, SECONDS)) { "No incoming picture" }
                Thread.sleep(1800)
                val first = capture.audibleBlocks.get()
                peer.sample("mute")
                Thread.sleep(500)
                val quiet = capture.audibleBlocks.get()
                Thread.sleep(1500)
                val muted = capture.audibleBlocks.get() - quiet
                peer.sample("unmute")
                val before = capture.audibleBlocks.get()
                Thread.sleep(1800)
                val resumed = capture.audibleBlocks.get() - before
                peer.sample()
                report.appendLine("Caller frames=${call.displayedFrames} AEC=${capture.echoControl} " +
                    "audible blocks=$first muted=$muted resumed=$resumed")
                check(call.displayedFrames > 10 && first > 50 && muted < 5 && resumed > 50)
            }
        }
        capture.preview(display)
        val blocks = capture.blocks.get()
        val frames = capture.frames.get()
        Thread.sleep(2000)
        check(recorder.state() == start)
        report.appendLine("After intercom frames=${capture.frames.get()-frames} blocks=${capture.blocks.get()-blocks}")
        check(capture.frames.get() > frames && capture.blocks.get() - blocks > 150)
        save(recorder.stop(start.id), file)
    }

    private fun reconnect(capture: StationCapture, recorder: Recorder, file: File) {
        val start = recorder.start()
        checkNotNull(start.current)
        repeat(2) {
            LivePeer(capture).use { peer ->
                peer.connect(requireNotNull(args.getString("port")).toInt())
                Thread.sleep(1500)
                peer.sample()
            }
            val frames = capture.frames.get()
            val blocks = capture.blocks.get()
            Thread.sleep(1500)
            check(recorder.state() == start)
            val video = capture.frames.get() - frames
            val audio = capture.blocks.get() - blocks
            check(video > 0 && audio > 100)
            report.appendLine("After hang-up frames=$video PCM blocks=$audio")
        }
        save(recorder.stop(start.id), file)
    }

    private fun save(result: Recording, file: File, expected: StopReason = StopReason.MANUAL) {
        check(result.reason == expected) { "Stop reason ${result.reason}" }
        val clip = result.completed.single()
        check(clip.file.renameTo(file))
        report.appendLine("Finalized ${result.reason} ${clip.lens} bytes=${file.length()}")
    }

    private fun playback(activity: PreviewActivity, file: File) {
        runOnMainSync { activity.view.release() }
        val player = MediaPlayer()
        try {
            val done = CountDownLatch(1)
            val rendered = CountDownLatch(1)
            player.setDisplay(activity.view.holder)
            player.setDataSource(file.path)
            player.setVolume(0f, 0f)
            player.setOnInfoListener { _, code, _ ->
                if (code == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) rendered.countDown()
                false
            }
            player.setOnCompletionListener { done.countDown() }
            player.setOnErrorListener { _, _, _ -> true }
            player.prepare()
            player.start()
            check(rendered.await(3, SECONDS) && done.await(60, SECONDS)) { "Playback failed" }
            report.appendLine("Playback complete ${player.duration} ms")
        } finally {
            player.release()
        }
    }
}
