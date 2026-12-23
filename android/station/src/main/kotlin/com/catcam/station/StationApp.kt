package com.catcam.station

import android.content.Context
import android.os.SystemClock
import com.catcam.media.Intercom
import com.catcam.shared.CameraSettings
import com.catcam.shared.StationDisplay
import com.catcam.media.Recorder
import com.catcam.media.StationCapture
import com.catcam.shared.CatCamApp
import com.catcam.shared.StationMedia
import com.catcam.shared.StationPolicy
import com.catcam.shared.RecordingSafety
import com.catcam.shared.session.*
import org.webrtc.*
import java.io.File
import java.util.UUID
import java.time.Duration

class StationApp : CatCamApp() {
    override fun stationPolicy(activity: android.app.Activity): StationPolicy = DedicatedStation(activity)
    override fun stationMedia() = CameraMedia(this)
}

class CameraMedia(override val context: Context, override val directory: File = File(context.filesDir, "recordings")) : StationMedia {
    private val egl = EglBase.create()
    private val capture = StationCapture(context, egl.eglBaseContext)
    val recorder = Recorder(context, capture, directory)
    override val display = StationDisplay(capture.egl)
    private var call: Intercom? = null
    val callerFrames get() = call?.displayedFrames ?: 0
    val callerAudio get() = capture.audibleBlocks.get()
    override var microphone = true
    override var speaker = 100
        set(value) {
            call?.ensureAudible(value)
            field = value
        }
    override val camera get() = capture.optics?.let {
        CameraSettings(Lens.valueOf(capture.lens.name), it.maxZoom, it.minExposure, it.maxExposure,
            it.flash, it.adjustableFocus, it.zoom, it.exposure, it.torch, it.infinity)
    }
    override fun adjust(next: CameraSettings) {
        check(camera?.lens == next.lens)
        capture.adjust(next.zoom, next.exposure, next.torch, next.infinity)
    }

    override fun intercom(enabled: Boolean, incoming: VideoTrack?) {
        if (enabled && call == null) {
            val next = Intercom(context, capture, display.video)
            call = next
            incoming?.let { next.incoming(it) }
        } else if (!enabled) {
            call?.close()
            call = null
        }
        display.caller = enabled
    }
    override fun awaitPlayout() = checkNotNull(call).awaitPlayout(speaker)
    private var lastId: String? = null
    private var deadline: Long? = null
    override val factory get() = capture.factory
    override val recording get() = recorder.state()?.current != null

    override fun live(observer: CapturerObserver?) {
        capture.live(observer)
        display.live = observer != null
    }

    override fun atAudioBoundary(action: () -> Unit) = capture.atAudioBoundary(action)

    override fun disposePeer(connection: PeerConnection) = capture.disposePeer(connection)

    override fun safety(): RecordingSafety {
        val sample = recorder.safety()
        return RecordingSafety(sample.freeBytes, sample.blocked?.let { StopReason.valueOf(it.name) })
    }

    override fun startRecording(requestId: String, durationMs: Long?) {
        recorder.start(UUID.nameUUIDFromBytes(requestId.toByteArray()), durationMs?.let(Duration::ofMillis))
    }

    override fun stopRecording(recordingId: String) {
        recorder.stop(UUID.fromString(recordingId))
    }

    override fun switchLens(command: Command.SwitchLens) {
        val target = com.catcam.media.Lens.valueOf(command.lens.name)
        try {
            recorder.switchLiveLens(command.recordingId?.let(UUID::fromString), target)
        } catch (failure: Exception) {
            // CaptureOwners restores the old camera when possible. Report its actual lens.
            if (capture.activeLens == null) throw failure
        }
        check(capture.activeLens != null)
    }

    override fun status(nowMs: Long): Status {
        fun clip(value: com.catcam.media.Clip) = Clip(value.id.toString(), Lens.valueOf(value.lens.name))
        val recording = recorder.state()?.let { state ->
            val id = state.id.toString()
            if (lastId != id) {
                lastId = id
                deadline = state.deadlineMs?.let { nowMs + it - SystemClock.elapsedRealtime() }
            }
            Recording(id, state.current?.let(::clip), state.completed.filter { it.file.isFile }.map(::clip), deadline,
                state.reason?.let { StopReason.valueOf(it.name) })
        }
        return Status(Lens.valueOf(capture.lens.name), display.live, call != null, recording)
    }

    override fun close() {
        intercom(false, null)
        recorder.close()
        capture.close()
        egl.release()
    }
}
