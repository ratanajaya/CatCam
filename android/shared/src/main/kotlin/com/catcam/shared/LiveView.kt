package com.catcam.shared

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
    data class Call(val video: Boolean) : Adjustment
    data class Manage(val value: Change) : Adjustment
    data object MuteCaller : Adjustment
    data object Audio : Adjustment
}

@Composable
internal fun LiveView(api: PairApi, id: String, directory: java.io.File = java.io.File(LocalContext.current.filesDir, "downloads"),
                      stop: () -> Unit) {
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
    var peer by remember { mutableStateOf<RtcPeer?>(null) }
    var health by remember { mutableStateOf<Health?>(null) }
    var muted by remember { mutableStateOf(false) }
    var video by remember { mutableStateOf(false) }
    var panel by remember { mutableIntStateOf(0) }
    var libraryVersion by remember { mutableIntStateOf(0) }
    val retry = remember { Channel<Unit>(Channel.CONFLATED) }

    AndroidView(factory = { renderer }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f))
    Text(label)
    if (failed) Button(onClick = { retry.trySend(Unit) }) { Text("Retry Live View") }
    status?.let { current ->
        fun change(change: Adjustment) {
            if (busy) return
            busy = true
            label = when ((change as? Adjustment.Remote)?.command) {
                is Command.StartRecording -> "Starting recording…"
                is Command.StopRecording -> "Saving clip…"
                is Command.DeleteClip -> "Deleting clip…"
                else -> "Applying change…"
            }
            if (controls?.trySend(change)?.isSuccess != true) busy = false
        }
        if (current.intercom) {
            Text(if (video) "Video Intercom active" else "Voice call active")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = !busy, onClick = { change(Adjustment.MuteCaller) }) {
                    Text(if (muted) "Unmute mic" else "Mute mic")
                }
                Button(enabled = !busy, onClick = { change(Adjustment.Remote(Command.Intercom(false))) }) {
                    Text("Hang up")
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Monitor", "Intercom", "Clips", "Manage").forEachIndexed { index, title ->
                FilterChip(selected = panel == index, onClick = { panel = index }, label = { Text(title) })
            }
        }
        when (panel) {
            0 -> LiveControls(current, safety, quality, sound, !busy, ::change)
            1 -> if (!current.intercom) {
                var requested by remember { mutableStateOf<Boolean?>(null) }
                val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    val wantVideo = requested ?: return@rememberLauncherForActivityResult
                    requested = null
                    if (it[Manifest.permission.RECORD_AUDIO] == true && (!wantVideo || it[Manifest.permission.CAMERA] == true))
                        change(Adjustment.Call(wantVideo))
                    else label = "Allow microphone access for calls and camera access for video in Android settings."
                }
                Text("The Station answers automatically. If recording, it saves both voices and only its own video.")
                for (withVideo in listOf(true, false)) {
                    Button(enabled = !busy && requested == null, onClick = {
                        val needs = if (withVideo) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                            else arrayOf(Manifest.permission.RECORD_AUDIO)
                        if (needs.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED })
                            change(Adjustment.Call(withVideo))
                        else {
                            requested = withVideo
                            permissions.launch(needs)
                        }
                    }) { Text(if (withVideo) "Start Video Intercom" else "Start voice call") }
                }
            }
            2 -> key(libraryVersion) {
                if (health == null) Text("Waiting for Station…")
                else peer?.let { active ->
                    Library(active.library, directory, !busy) {
                        change(Adjustment.Remote(Command.DeleteClip(it.recordingId, it.clipId)))
                    }
                }
            }
            3 -> RemotePanel(health, !busy) { change(Adjustment.Manage(it)) }
        }
        Unit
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
                            peer = viewer.peer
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
                                health = viewer.peer.management?.latest()
                                val change = withTimeoutOrNull(3000) { changes.receive() } ?: continue
                                label = when (change) {
                                    is Adjustment.Manage -> {
                                        val applied = withContext(Dispatchers.IO) {
                                            viewer.peer.management?.request(change.value) == true
                                        }
                                        if (applied) "Live View" else "Setting unavailable. Refresh and try again."
                                    }
                                    is Adjustment.Call -> {
                                        val started = withContext(Dispatchers.IO) {
                                            viewer.peer.startCaller(context.applicationContext, change.video)
                                        }
                                        if (!started) "Call unavailable. Check the microphone and camera."
                                        else {
                                            status = withContext(Dispatchers.IO) { viewer.change(Command.Intercom(true)) }
                                            check(status?.intercom == true)
                                            muted = false
                                            video = change.video
                                            "Live View"
                                        }
                                    }
                                    Adjustment.MuteCaller -> {
                                        withContext(Dispatchers.IO) { viewer.peer.muteCaller(!muted) }
                                        muted = !muted
                                        "Live View"
                                    }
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
                                        if (command is Command.Intercom && !command.enabled) {
                                            withContext(Dispatchers.IO) { viewer.peer.stopCaller() }
                                        }
                                        val updated = withContext(Dispatchers.IO) { viewer.change(command) }
                                        status = updated
                                        if (command is Command.DeleteClip) libraryVersion++
                                        if (command is Command.SwitchLens && updated.lens != command.lens)
                                            "Camera change failed. Check the Station and try again."
                                        else "Live View"
                                    }
                                }
                                busy = false
                            }
                        } finally {
                            controls = null
                            peer = null
                            health = null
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
                            label = if (denied) "Access denied. Your Station is still saved."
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
