package com.catcam.station

import android.content.Context
import android.os.SystemClock
import com.catcam.media.Recorder
import com.catcam.media.StationCapture
import com.catcam.shared.CatCamApp
import com.catcam.shared.StationMedia
import com.catcam.shared.RecordingSafety
import com.catcam.shared.session.*
import org.webrtc.*
import java.io.File
import java.util.UUID
import java.time.Duration

class StationApp : CatCamApp() {
    override fun stationMedia() = CameraMedia(this)
}

class CameraMedia(context: Context, directory: File = File(context.filesDir, "recordings")) : StationMedia {
    private val egl = EglBase.create()
    private val capture = StationCapture(context, egl.eglBaseContext)
    val recorder = Recorder(context, capture, directory)
    private var streaming = false
    private var lastId: String? = null
    private var deadline: Long? = null
    override val factory get() = capture.factory
    override val recording get() = recorder.state()?.current != null

    override fun live(observer: CapturerObserver?) {
        capture.live(observer)
        streaming = observer != null
    }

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
            Recording(id, state.current?.let(::clip), state.completed.map(::clip), deadline,
                state.reason?.let { StopReason.valueOf(it.name) })
        }
        return Status(Lens.valueOf(capture.lens.name), streaming, false, recording)
    }

    override fun close() {
        recorder.close()
        capture.close()
        egl.release()
    }
}
