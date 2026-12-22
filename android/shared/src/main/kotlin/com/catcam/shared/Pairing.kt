package com.catcam.shared

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.io.IOException
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.Date

@Composable
internal fun Pairing(station: Boolean) {
    if (BuildConfig.ENDPOINT.isBlank() || BuildConfig.FIREBASE_KEY.isBlank()) {
        Text("Pairing is unavailable in this build. The Cat Cam service is not configured.")
        return
    }
    val context = LocalContext.current.applicationContext
    val api = remember { PairApi(DeviceIdentity(context, "catcam-device")) }
    if (station) StationPairing(api) else ControllerPairing(api)
}

@Composable
private fun StationPairing(api: PairApi) {
    val app = LocalContext.current.applicationContext as CatCamApp
    var screen by remember { mutableStateOf<StationDisplay?>(null) }
    val activity = checkNotNull(androidx.activity.compose.LocalActivity.current)
    val policy = remember { checkNotNull(app.stationPolicy(activity)) }
    var locked by remember { mutableStateOf(policy.locked) }
    var admin by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf(false) }
    var policyIssue by remember { mutableStateOf(false) }
    val idle = remember { StationDisplay() }
    (screen ?: idle.takeIf { locked })?.let { display ->
        StationScreen(display, admin || managing) { admin = true }
        LaunchedEffect(display, locked) { if (locked) display.dimIdle = true }
    }
    var permissionNotice by remember { mutableStateOf("") }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        permissionNotice = if (result.size == 2 && result.values.all { it }) "Camera and microphone allowed"
            else "Live View needs camera and microphone access. Check Android settings."
    }
    var code by remember { mutableStateOf<String?>(null) }
    var paired by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("Checking pairing…") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val store = remember { ClipStore(java.io.File(app.filesDir, "recordings")) }
    // Take one snapshot before any capture starts. Never offer a running writer's file.
    var interrupted by remember { mutableStateOf(store.interrupted()) }

    fun finishMaintenance() {
        managing = false
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                admin = false
                finishMaintenance()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(managing) {
        if (managing) {
            delay(180_000)
            finishMaintenance()
        }
    }

    fun disconnected() {
        paired = null
        code = null
        message = "Getting a new pairing code…"
        finishMaintenance()
    }

    LaunchedEffect(policy, lifecycle, locked) {
        if (!locked) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            policyIssue = runCatching { policy.resume() }.isFailure
        }
    }
    // Poll only while waiting for the first Controller. The service reuses
    // the displayed code across activity restarts and consumes it on pairing.
    LaunchedEffect(api, lifecycle, paired) {
        if (paired != null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var backoff = 3000L
            while (isActive) {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val current = api.call("inspect")
                        if (current.has("controllerId") && !current.has("pendingId") || current.has("code"))
                            current else api.call("issueCode")
                    }
                    paired = result.optString("controllerId").ifEmpty { null }
                    if (paired != null) {
                        code = null
                        message = "Controller paired"
                        finishMaintenance()
                        break
                    }
                    code = PairCode.display(result.getString("code"))
                    message = ""
                    backoff = 3000L
                    delay(3000)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    code = null
                    message = "Waiting for a connection. Retrying automatically…"
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(60_000L)
                }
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
                            link.streaming && media.recording -> "Live View active • Recording"
                            media.recording -> "Recording • Waiting for a request"
                            link.streaming -> "Live View active"
                            else -> "Connected • Waiting for a request"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (failure: Exception) {
                        if (failure is ApiError && failure.status == 403) {
                            disconnected()
                            break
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
    if (!admin && !managing) code?.let { digits ->
        Text("Pairing code", style = MaterialTheme.typography.titleLarge)
        Text(digits, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
            fontSize = 38.sp, color = MaterialTheme.colorScheme.primary)
        Text("Enter this code in Cat Cam Controller. You only need to do this once.")
        Text("The code refreshes automatically until paired.", style = MaterialTheme.typography.bodySmall)
    }
    if (policyIssue && locked) Text("Kiosk could not resume. Use administrator exit to recover.")
    if (!managing) {
        AdminPanel(policy, locked, admin, { admin = it }, { locked = it }) {
            managing = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        if (locked || admin) return
    } else {
        BackHandler { finishMaintenance() }
        OutlinedButton(onClick = { finishMaintenance() }) { Text("Done") }
        Text("Maintenance closes automatically after three minutes.")
    }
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
        UnpairButton(!busy) {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { api.call("revoke", JSONObject().put("controllerId", id)) }
                    disconnected()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    permissionNotice = "Could not unpair. Check the connection and try again."
                } finally { busy = false }
            }
        }
    }
}

@Composable
private fun UnpairButton(enabled: Boolean, unpair: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    TextButton(enabled = enabled, onClick = { confirm = true }) { Text("Unpair") }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Unpair this Controller?") },
        text = { Text("Live access will end. The Station will show a new pairing code. Saved clips stay on both devices.") },
        confirmButton = { TextButton(enabled = enabled, onClick = { confirm = false; unpair() }) { Text("Unpair") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
    )
}

@Composable
private fun ControllerPairing(api: PairApi) {
    val prefs = LocalContext.current.getSharedPreferences("pairing", Context.MODE_PRIVATE)
    var stationId by remember { mutableStateOf(prefs.getString("station", null)) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun forget() {
        prefs.edit().remove("station").apply()
        stationId = null
        code = ""
        message = "Unpaired. Enter the code on the Station to connect again."
    }

    val directory = java.io.File(LocalContext.current.filesDir, "downloads")
    var downloads by remember { mutableStateOf(false) }
    if (downloads) {
        OutlinedButton(onClick = { downloads = false }) { Text("Back to Station") }
        Library(null, directory, true)
        return
    }
    stationId?.let { id ->
        var watching by remember(id) { mutableStateOf(false) }
        if (watching) {
            LiveView(api, id) { watching = false }
            return
        }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(id, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    withContext(Dispatchers.IO) { api.call("status", JSONObject().put("stationId", id)) }
                } catch (e: IOException) {
                    // Offline is a normal state. Only explicit denial ends the saved pairing.
                    if (e is ApiError && e.status == 403 && stationId == id) forget()
                }
            }
        }
        Text("Station paired", style = MaterialTheme.typography.titleLarge)
        Text("Open Live View for Intercom, Station recordings and remote settings.")
        Button(enabled = !busy, onClick = { watching = true }) { Text("Start Live View") }
        Button(enabled = !busy, onClick = {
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
                    if (e is ApiError && e.status == 403) forget()
                    else message = "Cannot reach the Station. Check the internet connection."
                } finally {
                    busy = false
                }
            }
        }) { Text("Check Station") }
        UnpairButton(!busy) {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { api.call("unpair", JSONObject().put("stationId", id)) }
                    forget()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is ApiError && e.status == 403) forget()
                    else message = "Could not unpair. Reconnect and try again."
                } finally { busy = false }
            }
        }
    } ?: run {
        Text("Pair your Station", style = MaterialTheme.typography.titleLarge)
        Text("Enter the eight digits shown on Cat Cam Station.")
        OutlinedTextField(code, { raw ->
            PairCode.input(raw)?.let { code = it; message = "" }
        }, label = { Text("Pairing code") }, singleLine = true, enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        Button(enabled = !busy && code.length == PairCode.LENGTH, onClick = {
            val entered = code
            busy = true
            message = ""
            scope.launch {
                try {
                    val id = withContext(Dispatchers.IO) {
                        val result = try {
                            api.pair(entered)
                        } catch (e: IOException) {
                            if (e is ApiError && e.status < 500) throw e
                            delay(750)
                            api.pair(entered)
                        }
                        val paired = result.getString("stationId")
                        check(prefs.edit().putString("station", paired).commit())
                        paired
                    }
                    stationId = id
                    code = ""
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Exception) {
                    message = when ((failure as? ApiError)?.status) {
                        403, 410 -> "That code is invalid or expired. Check the current code on the Station."
                        429 -> "Too many attempts. Try again in a minute."
                        else -> "Could not pair. Check your connection and try again."
                    }
                } finally { busy = false }
            }
        }) { Text(if (busy) "Pairing…" else "Pair") }
    }
    if (message.isNotEmpty()) Text(message)
    OutlinedButton(enabled = !busy, onClick = { downloads = true }) { Text("Downloaded clips") }
}
