package com.catcam.shared

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import java.util.concurrent.atomic.AtomicLong

internal enum class ViewerPanel(val title: String, val description: String? = null) {
    CCTV("CCTV", "Watch and listen live while connected. No cloud recording."),
    RECORD("Record Video", "Save clips on the Station until stopped or for a set time, even after you disconnect."),
    CALL("Video Call", "Talk and see each other. The Station answers automatically."),
    CLIPS("Clips"),
    MANAGE("Manage")
}

internal fun Status.sessionLabel(video: Boolean): String {
    val mode = when {
        !intercom -> "CCTV"
        video -> "Video call active"
        else -> "Voice call active"
    }
    return when {
        recording?.current != null -> "$mode · Recording on Station"
        !intercom -> "$mode · Live only"
        else -> mode
    }
}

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
                      initialPanel: ViewerPanel = ViewerPanel.CCTV,
                      stop: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val renderer = remember { SurfaceViewRenderer(context).apply {
        contentDescription = "Station camera"
        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
    } }
    val self = remember { SurfaceViewRenderer(context).apply {
        contentDescription = "Your camera"
        setZOrderMediaOverlay(true)
        setMirror(true)
        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
    } }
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
    var panel by remember { mutableStateOf(initialPanel) }
    var expanded by remember { mutableStateOf(false) }
    var libraryVersion by remember { mutableIntStateOf(0) }
    val retry = remember { Channel<Unit>(Channel.CONFLATED) }

    fun change(change: Adjustment) {
        if (busy || controls?.trySend(change)?.isSuccess != true) return
        busy = true
        label = when ((change as? Adjustment.Remote)?.command) {
            is Command.StartRecording -> "Starting recording…"
            is Command.StopRecording -> "Saving clip…"
            is Command.DeleteClip -> "Deleting clip…"
            is Command.Intercom -> "Hanging up…"
            else -> if (change is Adjustment.Call) "Calling Station…" else "Applying change…"
        }
    }

    val call = status?.takeIf { it.intercom }
    val calling = call != null
    val fullScreen = calling && expanded
    BackHandler { if (fullScreen) expanded = false else stop() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactHeight = minOf(maxWidth * 9 / 16, maxHeight * 0.38f)
        Column(Modifier.fillMaxSize()) {
            CallVideo(renderer, self.takeIf { calling && video },
                Modifier.fillMaxWidth().then(if (fullScreen) Modifier.weight(1f) else Modifier.height(compactHeight)))
            Column(Modifier.fillMaxWidth().then(if (fullScreen) Modifier else Modifier.weight(1f))
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                status?.let { Text(it.sessionLabel(video), style = MaterialTheme.typography.titleMedium) }
                if (label.isNotEmpty()) Text(label)
                if (failed) Button(onClick = { retry.trySend(Unit) }) { Text("Retry connection") }
                if (call != null) {
                    if (health?.speaker == 0) {
                        TextButton(enabled = !busy, onClick = {
                            change(Adjustment.Manage(Change(Setting.SPEAKER, 100, call.lens)))
                        }) { Text("Unmute Station speaker") }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { expanded = !expanded }) {
                            Text(if (fullScreen) "Controls" else "Full screen")
                        }
                        OutlinedButton(enabled = !busy, onClick = { change(Adjustment.MuteCaller) }) {
                            Text(if (muted) "Unmute mic" else "Mute mic")
                        }
                        Button(enabled = !busy, colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                            onClick = { change(Adjustment.Remote(Command.Intercom(false))) }) { Text("Hang up") }
                    }
                }
                if (!fullScreen) {
                    status?.let { current ->
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ViewerPanel.entries.forEach { option ->
                                FilterChip(selected = panel == option, onClick = { panel = option },
                                    label = { Text(option.title) })
                            }
                        }
                        when (panel) {
                            ViewerPanel.CCTV -> LiveControls(current, quality, sound, !busy, ::change)
                            ViewerPanel.RECORD -> RecordingControls(current.recording, safety, !busy) {
                                change(Adjustment.Remote(it))
                            }
                            ViewerPanel.CALL -> if (!calling) CallOptions(!busy, ::change) { label = it }
                            ViewerPanel.CLIPS -> key(libraryVersion) {
                                if (health == null) Text("Waiting for Station…")
                                else peer?.let { active ->
                                    Library(active.library, directory, !busy) {
                                        change(Adjustment.Remote(Command.DeleteClip(it.recordingId, it.clipId)))
                                    }
                                }
                            }
                            ViewerPanel.MANAGE -> RemotePanel(health, !busy) { change(Adjustment.Manage(it)) }
                        }
                        Unit
                    }
                    OutlinedButton(onClick = stop) { Text(if (calling) "End call and disconnect" else "Disconnect") }
                }
            }
        }
    }

    LaunchedEffect(id, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val egl = EglBase.create()
            renderer.init(egl.eglBaseContext, null)
            self.init(egl.eglBaseContext, null)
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
                                viewer.start(context, egl.eglBaseContext, sound) { frame ->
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
                            label = ""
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
                                        if (applied) "" else "Setting unavailable. Refresh and try again."
                                    }
                                    is Adjustment.Call -> {
                                        val started = withContext(Dispatchers.IO) {
                                            viewer.peer.startCaller(change.video, self)
                                        }
                                        if (!started) {
                                            self.clearImage()
                                            "Call unavailable. Check the microphone and camera."
                                        }
                                        else {
                                            status = withContext(Dispatchers.IO) { viewer.change(Command.Intercom(true)) }
                                            if (status?.intercom != true) {
                                                withContext(Dispatchers.IO) { viewer.peer.stopCaller() }
                                                self.clearImage()
                                                "The Station couldn’t start call audio. Check its speaker and try again."
                                            } else {
                                                muted = false
                                                video = change.video
                                                expanded = change.video
                                                ""
                                            }
                                        }
                                    }
                                    Adjustment.MuteCaller -> {
                                        withContext(Dispatchers.IO) { viewer.peer.muteCaller(!muted) }
                                        muted = !muted
                                        ""
                                    }
                                    Adjustment.Audio -> {
                                        withContext(Dispatchers.IO) { viewer.peer.pc.setAudioPlayout(!sound) }
                                        sound = !sound
                                        ""
                                    }
                                    is Adjustment.Quality -> {
                                        if (withContext(Dispatchers.IO) { viewer.peer.requestQuality(change.value) }) {
                                            quality = change.value
                                            ""
                                        } else "Quality unavailable. Current limits kept. Try again."
                                    }
                                    is Adjustment.Remote -> {
                                        val command = change.command
                                        if (command is Command.Intercom && !command.enabled) {
                                            withContext(Dispatchers.IO) { viewer.peer.stopCaller() }
                                            self.clearImage()
                                        }
                                        val updated = withContext(Dispatchers.IO) { viewer.change(command) }
                                        status = updated
                                        if (!updated.intercom) {
                                            video = false
                                            expanded = false
                                        }
                                        if (command is Command.DeleteClip) libraryVersion++
                                        if (command is Command.SwitchLens && updated.lens != command.lens)
                                            "Camera change failed. Check the Station and try again."
                                        else ""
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
                            video = false
                            expanded = false
                            muted = false
                            label = "Disconnected"
                            withContext(NonCancellable + Dispatchers.IO) { viewer.close() }
                            renderer.clearImage()
                            self.clearImage()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val denied = e is ApiError && e.status == 403
                        if (denied || !connected) {
                            connected = false
                            label = if (denied) "Access denied. Your Station is still saved."
                                else "Could not connect. Check the connection and Station permissions."
                            failed = true
                            retry.receive()
                        } else {
                            label = "Connection lost. Retrying…"
                            delay(3000)
                        }
                    }
                }
            } finally {
                self.release()
                renderer.release()
                egl.release()
            }
        }
    }
}

@Composable
internal fun CallVideo(station: SurfaceViewRenderer, self: SurfaceViewRenderer?, modifier: Modifier) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        // Let the fitted Station renderer size this box. A landscape feed may occupy
        // only the middle of a portrait screen, well below the top of the viewport.
        Box {
            AndroidView(factory = { station })
            if (self != null) BoxWithConstraints(Modifier.matchParentSize(), contentAlignment = Alignment.TopEnd) {
                val width = minOf(maxWidth * 0.28f, maxHeight * 0.36f, 132.dp)
                Box(Modifier.padding(12.dp).width(width).aspectRatio(3f / 4f)
                    .background(Color.White).padding(2.dp)) {
                    AndroidView(factory = { self }, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun CallOptions(enabled: Boolean, change: (Adjustment) -> Unit, notice: (String) -> Unit) {
    val context = LocalContext.current
    var requested by remember { mutableStateOf<Boolean?>(null) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val video = requested ?: return@rememberLauncherForActivityResult
        requested = null
        if (it[Manifest.permission.RECORD_AUDIO] == true && (!video || it[Manifest.permission.CAMERA] == true))
            change(Adjustment.Call(video))
        else notice("Allow microphone access for calls and camera access for video in Android settings.")
    }
    Text("The Station answers automatically. Recordings include both voices and only the Station’s video.")
    for (video in listOf(true, false)) {
        fun start() {
            val needs = if (video) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                else arrayOf(Manifest.permission.RECORD_AUDIO)
            if (needs.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED })
                change(Adjustment.Call(video))
            else {
                requested = video
                permissions.launch(needs)
            }
        }
        val ready = enabled && requested == null
        if (video) Button(enabled = ready, onClick = ::start) { Text("Start video call") }
        else OutlinedButton(enabled = ready, onClick = ::start) { Text("Start voice call") }
    }
}

@Composable
private fun LiveControls(status: Status, quality: LiveQuality, sound: Boolean,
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
}
