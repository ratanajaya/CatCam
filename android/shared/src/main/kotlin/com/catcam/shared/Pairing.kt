package com.catcam.shared

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.Date

@Composable
internal fun Pairing(title: String, station: Boolean) {
    val configured = BuildConfig.ENDPOINT.isNotBlank() && BuildConfig.FIREBASE_KEY.isNotBlank()
    val api = (LocalContext.current.applicationContext as CatCamApp).deviceApi
    if (station || !configured) {
        AppScreen(title) {
            if (!configured) Text("The Cat Cam service is not configured in this build.")
            if (station) StationPairing(api)
        }
    } else ControllerPairing(title, api)
}

@Composable
private fun StationPairing(api: PairApi) {
    val app = LocalContext.current.applicationContext as CatCamApp
    var screen by remember { mutableStateOf<StationDisplay?>(null) }
    val activity = checkNotNull(androidx.activity.compose.LocalActivity.current)
    val policy = remember { checkNotNull(app.stationPolicy(activity)) }
    var locked by remember { mutableStateOf(policy.locked) }
    var confirming by remember { mutableStateOf(false) }
    var policyIssue by remember { mutableStateOf(false) }
    if (screen != null || locked) {
        StationScreen(screen, locked, confirming) { confirming = true }
        LaunchedEffect(screen, locked) { if (locked) screen?.dimIdle = true }
    }
    var permissionNotice by remember { mutableStateOf("") }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        permissionNotice = if (result.size == 2 && result.values.all { it }) "Camera and microphone allowed"
            else "The Station needs camera and microphone access. Check Android settings."
    }
    var paired by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("Connecting…") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val store = remember { ClipStore(java.io.File(app.filesDir, "recordings")) }
    // Take one snapshot before any capture starts. Never offer a running writer's file.
    var interrupted by remember { mutableStateOf(store.interrupted()) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) confirming = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(policy, lifecycle, locked) {
        if (!locked) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            policyIssue = runCatching { policy.resume() }.isFailure
        }
    }
    LaunchedEffect(api, lifecycle, paired) {
        if (paired != null || BuildConfig.ENDPOINT.isBlank() || BuildConfig.FIREBASE_KEY.isBlank()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var backoff = 3000L
            while (isActive) {
                try {
                    val result = withContext(Dispatchers.IO) { api.call("inspect") }
                    if (!result.has("pendingId")) paired = result.optString("controllerId").ifEmpty { null }
                    if (paired != null) {
                        message = "Connecting…"
                        break
                    }
                    message = "Waiting for Controller installation…"
                    backoff = 3000L
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    message = "Waiting for a connection. Retrying automatically…"
                    backoff = (backoff * 2).coerceAtMost(30_000L)
                }
                delay(backoff)
            }
        }
    }
    LaunchedEffect(lifecycle, paired) {
        if (paired == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val media = checkNotNull(app.stationMedia())
            screen = media.display
            val link = StationLink(api, media)
            try {
                while (isActive) {
                    try {
                        withContext(Dispatchers.IO) { link.heartbeat() }
                        message = when {
                            link.streaming && media.recording -> "CCTV active • Recording on Station"
                            media.recording -> "Recording on Station • Controller disconnected"
                            link.streaming -> "CCTV active • Live only"
                            else -> "Connected • Waiting for a request"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (failure: Exception) {
                        if (failure is ApiError && failure.status == 403) {
                            // A stale session can also produce 403. Verify the grant
                            // before closing media and interrupting an independent recording.
                            val current = withContext(Dispatchers.IO) {
                                runCatching { api.call("inspect") }.getOrNull()
                            }
                            if (current != null && current.optString("controllerId") != paired) {
                                paired = null
                                break
                            }
                        }
                        message = if (media.recording) "Recording • Connection lost. Retrying…"
                            else "Station unreachable. Retrying…"
                    }
                    delay(3000)
                }
            } finally {
                screen = null
                withContext(NonCancellable + Dispatchers.IO) {
                    link.close()
                    media.close()
                }
            }
        }
    }

    if (message.isNotEmpty()) Text(message)
    if (policyIssue && locked) Text("Kiosk could not resume. Hold to exit and try again.")
    Kiosk(policy, locked, confirming, { confirming = it }, { locked = it })
    if (locked) return
    if (interrupted.isNotEmpty()) {
        var confirm by remember { mutableStateOf(false) }
        Text("Found ${interrupted.size} unfinished clip(s) at startup. They are outside the library.")
        OutlinedButton(onClick = { confirm = true }) { Text("Discard unfinished clips") }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Discard ${interrupted.size} unfinished clip(s)?") },
            text = { Text("This permanently deletes the interrupted files. Saved recordings stay in the library.") },
            confirmButton = { TextButton(onClick = {
                confirm = false
                interrupted = interrupted.filterNot { store.discardInterrupted(it) }
            }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
        )
    }
    OutlinedButton(onClick = {
        permissions.launch(arrayOf(android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO))
    }) { Text("Allow camera and microphone") }
    if (permissionNotice.isNotEmpty()) Text(permissionNotice)
    paired?.let { id ->
        RevokeButton(!busy) {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { api.call("revoke", JSONObject().put("controllerId", id)) }
                    paired = null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    permissionNotice = "Could not remove access. Check the connection and try again."
                } finally { busy = false }
            }
        }
    }
}

@Composable
private fun RevokeButton(enabled: Boolean, unpair: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    TextButton(enabled = enabled, onClick = { confirm = true }) { Text("Remove Controller access") }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Remove Controller access?") },
        text = { Text("Live access will end. Restoring access requires the installer. Saved clips stay on both devices.") },
        confirmButton = { TextButton(enabled = enabled, onClick = { confirm = false; unpair() }) { Text("Remove Controller access") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
    )
}

@Composable
private fun ControllerPairing(title: String, api: PairApi) {
    val prefs = LocalContext.current.getSharedPreferences("pairing", Context.MODE_PRIVATE)
    var stationId by remember { mutableStateOf(prefs.getString("station", null)) }
    var selection by remember(stationId) { mutableStateOf<ViewerPanel?>(null) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { store, key ->
            if (key == "station") stationId = store.getString(key, null)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        stationId = prefs.getString("station", null)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val selected = selection
    val id = stationId
    if (selected != null && id != null) {
        LiveView(api, id, initialPanel = selected) { selection = null }
    } else AppScreen(title) {
        ControllerHome(api, id) { selection = it }
    }
}

@Composable
private fun ControllerHome(api: PairApi, stationId: String?, open: (ViewerPanel) -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    // Also populate the public installation ID on upgrades from Controller v2.
    LaunchedEffect(api) {
        while (isActive) {
            try {
                withContext(Dispatchers.IO) { api.deviceToken() }
                if (stationId == null) message = ""
                break
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (stationId == null) message = "Waiting for internet. Retrying automatically…"
                delay(3000)
            }
        }
    }
    val directory = java.io.File(LocalContext.current.filesDir, "downloads")
    var downloads by remember { mutableStateOf(false) }
    if (downloads) {
        OutlinedButton(onClick = { downloads = false }) { Text("Back to Station") }
        Library(null, directory, true)
        return
    }
    stationId?.let { id ->
        Text("Choose a mode", style = MaterialTheme.typography.titleLarge)
        ViewerPanel.entries.forEach { mode ->
            if (mode.description != null) {
                OutlinedCard(onClick = { open(mode) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(mode.title, style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary)
                        Text(mode.description, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Text("Station clips and settings also open the live camera.", style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !busy, onClick = { open(ViewerPanel.CLIPS) }) { Text("Station clips") }
            OutlinedButton(enabled = !busy, onClick = { open(ViewerPanel.MANAGE) }) { Text("Manage Station") }
        }
        OutlinedButton(enabled = !busy, onClick = {
            busy = true
            message = "Checking Station…"
            scope.launch {
                try {
                    val contact = withContext(Dispatchers.IO) { api.readStatus(id) }
                    val last = contact.lastContactMs?.let { Date(it).toString() } ?: "Never"
                    val health = if (contact.snapshot != null) "Station responded" else "Station offline"
                    message = "$health\nLast contact  $last"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is ApiError && e.status == 403) message = "Access denied. Your Station is still saved."
                    else message = "Cannot reach the Station. Check the internet connection."
                } finally {
                    busy = false
                }
            }
        }) { Text("Check Station") }
    } ?: run {
        Text("Waiting for Station setup", style = MaterialTheme.typography.titleLarge)
        Text("The installer connects this phone to your Station automatically.")
    }
    if (message.isNotEmpty()) Text(message)
    OutlinedButton(enabled = !busy, onClick = { downloads = true }) { Text("Downloaded clips") }
}
