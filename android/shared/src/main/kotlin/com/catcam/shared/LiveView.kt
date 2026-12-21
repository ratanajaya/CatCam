package com.catcam.shared

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.catcam.shared.session.Lens
import com.catcam.shared.session.Command
import com.catcam.shared.session.Status
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.webrtc.EglBase
import org.webrtc.SurfaceViewRenderer
import java.util.concurrent.atomic.AtomicLong

private sealed interface Adjustment {
    data class Quality(val value: LiveQuality) : Adjustment
    data class Remote(val command: Command) : Adjustment
    data object Audio : Adjustment
}

@Composable
internal fun LiveView(api: PairApi, id: String, stop: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val renderer = remember { SurfaceViewRenderer(context) }
    var label by remember { mutableStateOf("Connecting…") }
    var status by remember { mutableStateOf<Status?>(null) }
    var safety by remember { mutableStateOf<RecordingSafety?>(null) }
    var quality by remember { mutableStateOf(LiveQuality.STANDARD) }
    var sound by remember { mutableStateOf(true) }
    var controls by remember { mutableStateOf<Channel<Adjustment>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val retry = remember { Channel<Unit>(Channel.CONFLATED) }

    AndroidView(factory = { renderer }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f))
    Text(label)
    if (failed) Button(onClick = { retry.trySend(Unit) }) { Text("Retry Live View") }
    status?.let { current ->
        LiveControls(current, safety, quality, sound, !busy) { change ->
            if (!busy) {
                busy = true
                label = when ((change as? Adjustment.Remote)?.command) {
                    is Command.StartRecording -> "Starting recording…"
                    is Command.StopRecording -> "Saving clip…"
                    else -> "Applying change…"
                }
                if (controls?.trySend(change)?.isSuccess != true) busy = false
            }
        }
    }
    OutlinedButton(onClick = stop) { Text("End Live View") }

    LaunchedEffect(id, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val egl = EglBase.create()
            renderer.init(egl.eglBaseContext, null)
            var connected = false
            try {
                while (isActive) {
                    failed = false
                    label = if (connected) "Reconnecting…" else "Connecting…"
                    val viewer = Viewer(api, id)
                    val changes = Channel<Adjustment>(1)
                    try {
                        try {
                            val first = CompletableDeferred<Unit>()
                            val lastFrame = AtomicLong()
                            val initial = withContext(Dispatchers.IO) {
                                viewer.start(egl.eglBaseContext, sound) { frame ->
                                    renderer.onFrame(frame)
                                    lastFrame.set(SystemClock.elapsedRealtime())
                                    first.complete(Unit)
                                }
                            }
                            check(withTimeoutOrNull(10000) { first.await() } != null)
                            connected = true
                            controls = changes
                            status = initial.status
                            label = "Live View"
                            if (quality != LiveQuality.STANDARD) {
                                busy = true
                                changes.trySend(Adjustment.Quality(quality))
                                quality = LiveQuality.STANDARD
                            }
                            while (isActive && withContext(Dispatchers.IO) { viewer.watch() }) {
                                check(SystemClock.elapsedRealtime() - lastFrame.get() < 10000)
                                status = viewer.currentStatus
                                safety = viewer.peer.safety()
                                val change = withTimeoutOrNull(3000) { changes.receive() } ?: continue
                                label = when (change) {
                                    Adjustment.Audio -> {
                                        withContext(Dispatchers.IO) { viewer.peer.pc.setAudioPlayout(!sound) }
                                        sound = !sound
                                        "Live View"
                                    }
                                    is Adjustment.Quality -> {
                                        if (withContext(Dispatchers.IO) { viewer.peer.requestQuality(change.value) }) {
                                            quality = change.value
                                            "Live View"
                                        } else "Quality unavailable. Current limits kept. Try again."
                                    }
                                    is Adjustment.Remote -> {
                                        val command = change.command
                                        val updated = withContext(Dispatchers.IO) { viewer.change(command) }
                                        status = updated
                                        if (command is Command.SwitchLens && updated.lens != command.lens)
                                            "Camera change failed. Check the Station and try again."
                                        else "Live View"
                                    }
                                }
                                busy = false
                            }
                        } finally {
                            controls = null
                            changes.close()
                            status = null
                            safety = null
                            busy = false
                            label = "Live View disconnected"
                            renderer.clearImage()
                            withContext(NonCancellable + Dispatchers.IO) { viewer.close() }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val denied = e is ApiError && e.status == 403
                        if (denied || !connected) {
                            connected = false
                            label = if (denied) "Station access denied. Check pairing."
                                else "Live View could not start. Check the connection and Station permissions."
                            failed = true
                            retry.receive()
                        } else {
                            label = "Connection lost. Retrying…"
                            delay(3000)
                        }
                    }
                }
            } finally {
                renderer.release()
                egl.release()
            }
        }
    }
}

@Composable
private fun LiveControls(status: Status, safety: RecordingSafety?, quality: LiveQuality, sound: Boolean,
                         enabled: Boolean, change: (Adjustment) -> Unit) {
    val front = status.lens == Lens.FRONT
    val target = if (front) Lens.REAR else Lens.FRONT
    Text(if (front) "Front camera" else "Rear camera", style = MaterialTheme.typography.titleMedium)
    val active = status.recording?.takeIf { it.current != null }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = enabled, onClick = { change(Adjustment.Audio) }) {
            Text(if (sound) "Mute" else "Unmute")
        }
        OutlinedButton(enabled = enabled, onClick = {
            change(Adjustment.Remote(Command.SwitchLens(target, active?.recordingId)))
        }) {
            Text(if (front) "Use rear camera" else "Use front camera")
        }
    }
    Text("Live limits · ${quality.label}")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LiveQuality.entries.forEach { option ->
            FilterChip(selected = quality == option, enabled = enabled,
                onClick = { change(Adjustment.Quality(option)) },
                label = { Text("${option.height}p") })
        }
    }
    Text("Video adapts to the connection. Mute affects playback here only.",
        style = MaterialTheme.typography.bodySmall)
    HorizontalDivider()
    RecordingControls(status.recording, safety, enabled) { change(Adjustment.Remote(it)) }
}
