package com.catcam.shared

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import java.io.File
import java.text.DateFormat
import java.util.Date

internal fun timestamp(ms: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(ms))
private fun SavedClip.label() = "${timestamp(modified)} · ${bytes / 1024} KiB · ${clipId.take(6)}"

@Composable
internal fun Library(reader: ClipReader?, directory: File, enabled: Boolean, delete: (SavedClip) -> Unit = {}) {
    var page by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var clips by remember { mutableStateOf<List<SavedClip>>(emptyList()) }
    var message by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<SavedClip?>(null) }
    var playing by remember { mutableStateOf<SavedClip?>(null) }
    var download by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    val ready = enabled && !loading && download == null
    Text(if (reader == null) "Downloaded clips" else "Station recordings", style = MaterialTheme.typography.titleLarge)
    LaunchedEffect(page, refresh, reader) {
        loading = true
        clips = emptyList()
        message = "Loading clips…"
        try {
            clips = withContext(Dispatchers.IO) {
                reader?.page(page * PAGE) ?: ClipStore(directory).list().drop(page * PAGE).take(PAGE)
            }
            message = if (clips.isEmpty()) "No clips here" else ""
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = "Cannot read clips. Reconnect and refresh."
        } finally { loading = false }
    }
    if (reader != null) Text("Preview streams from the Station. Download keeps a private copy on this Controller.")
    Row {
        if (page > 0) TextButton(enabled = ready, onClick = { page-- }) { Text("Newer") }
        TextButton(enabled = ready, onClick = { refresh++ }) { Text("Refresh clips") }
        if (clips.size == PAGE) TextButton(enabled = ready, onClick = { page++ }) { Text("Older") }
    }
    if (message.isNotEmpty()) Text(message)
    download?.let { task -> OutlinedButton(onClick = { task.cancel() }) { Text("Pause download") } }
    clips.forEach { clip ->
        HorizontalDivider()
        Text(clip.label())
        val task = remember(clip, directory) { Download(directory, clip) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(enabled = ready, onClick = { playing = clip }) {
                Text(if (reader == null) "Play" else "Preview")
            }
            if (reader != null) {
                if (task.saved.isFile) Text("Downloaded")
                else OutlinedButton(enabled = ready, onClick = {
                    download = scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                val job = currentCoroutineContext().job
                                task.copy(reader, active = { job.isActive }) {
                                    message = if (it == clip.bytes) "Checking integrity…"
                                        else "Downloading ${clip.clipId.take(6)} · ${it * 100 / clip.bytes}%"
                                }
                            }
                            message = "Download verified"
                        } catch (e: CancellationException) {
                            message = "Download paused"
                            throw e
                        } catch (_: NoSpace) {
                            message = "Free up space on this Controller and resume."
                        } catch (_: IntegrityFailure) {
                            message = "Integrity check failed. Download again."
                        } catch (_: Exception) {
                            message = "Transfer interrupted. Reconnect and resume."
                        } finally { download = null }
                    }
                }) { Text(if (task.received > 0L) "Resume" else "Download") }
            }
            TextButton(enabled = ready, onClick = { confirm = clip }) { Text("Delete") }
        }
    }
    playing?.let { clip -> Playback(clip, reader, directory) { playing = null } }
    confirm?.let { clip ->
        val where = if (reader == null) "Controller" else "Station"
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text("Delete from $where?") },
            text = { Text(clip.label() + "\nThis removes only this clip from the $where. It cannot be undone.") },
            confirmButton = {
                TextButton(enabled = ready, onClick = {
                    confirm = null
                    if (reader == null) {
                        if (Download(directory, clip).saved.delete()) refresh++ else message = "Could not delete this copy."
                    } else delete(clip)
                }) { Text("Delete clip") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}

@Composable
private fun Playback(clip: SavedClip, reader: ClipReader?, directory: File, close: () -> Unit) {
    val context = LocalContext.current
    val texture = remember { TextureView(context) }
    var message by remember { mutableStateOf("Buffering…") }
    var ratio by remember { mutableFloatStateOf(16f / 9f) }
    var paused by remember { mutableStateOf(false) }
    val worker = remember { HandlerThread("ClipPlayback").also { it.start() } }
    val handler = remember { Handler(worker.looper) }
    val player = remember { MediaPlayer() }
    val preview = remember { reader?.let { Preview(it, clip) } }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                AndroidView({ texture }, Modifier.fillMaxWidth().weight(1f, fill = false).aspectRatio(ratio))
                Text(message)
                Row {
                    if (message == "Playing" || paused) TextButton(onClick = {
                        paused = !paused
                        if (paused) player.pause() else player.start()
                        message = if (paused) "Paused" else "Playing"
                    }) { Text(if (paused) "Resume playback" else "Pause") }
                    TextButton(onClick = close) { Text("Close player") }
                }
            }
        }
    }
    DisposableEffect(texture) {
        val failure = "Playback interrupted. Close and try again."
        player.setOnPreparedListener {
            if (it.videoHeight > 0) ratio = it.videoWidth.toFloat() / it.videoHeight
            it.start()
            message = "Playing"
        }
        player.setOnCompletionListener { message = "Playback finished" }
        player.setOnErrorListener { _, _, _ -> paused = false; message = failure; true }
        val listener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(value: SurfaceTexture, w: Int, h: Int) {
                val surface = Surface(value)
                handler.post {
                    try {
                        player.setSurface(surface)
                        if (preview != null) player.setDataSource(preview)
                        else player.setDataSource(File(directory, clip.name).path)
                        player.prepareAsync()
                    } catch (_: Exception) { message = failure }
                    finally { surface.release() }
                }
            }
            override fun onSurfaceTextureDestroyed(value: SurfaceTexture) = true
            override fun onSurfaceTextureSizeChanged(value: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureUpdated(value: SurfaceTexture) {}
        }
        texture.surfaceTextureListener = listener
        texture.surfaceTexture?.let { listener.onSurfaceTextureAvailable(it, texture.width, texture.height) }
        onDispose {
            texture.surfaceTextureListener = null
            preview?.close()
            handler.post { player.release(); worker.quitSafely() }
        }
    }
}
