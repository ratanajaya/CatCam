package com.catcam.shared

import android.content.Context
import android.graphics.ImageDecoder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.*
import org.json.JSONObject
import org.webrtc.EglBase
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSink
import java.util.Date

@Composable
internal fun Pairing(station: Boolean) {
    Text("Station Pairing", style = MaterialTheme.typography.headlineSmall)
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
    var permissionNotice by remember { mutableStateOf("") }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        permissionNotice = if (result.size == 2 && result.values.all { it }) "Camera and microphone allowed"
            else "Live View needs camera and microphone access. Check Android settings."
    }
    var qr by remember { mutableStateOf<PairCode?>(null) }
    var pending by remember { mutableStateOf<JSONObject?>(null) }
    var paired by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("Checking pairing…") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    fun action(work: suspend () -> Unit) {
        busy = true
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Could not complete pairing. Check the connection and refresh."
            } finally {
                busy = false
            }
        }
    }

    suspend fun inspect() {
        val result = withContext(Dispatchers.IO) { api.call("inspect") }
        pending = result.takeIf { it.has("pendingId") }
        paired = if (pending == null) result.optString("controllerId").ifEmpty { null } else null
        if (pending != null || paired != null) qr = null
        message = when {
            paired != null -> "Controller paired"
            pending != null -> "Check the account and device ID against the Controller."
            qr != null -> "Waiting for a scan. The code expires after two minutes."
            else -> "Create a code for your Controller."
        }
    }

    LaunchedEffect(api) { action { inspect() } }
    LaunchedEffect(lifecycle, paired) {
        if (paired == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val media = checkNotNull(app.stationMedia())
            val link = StationLink(api, media)
            try {
                while (isActive) {
                    try {
                        withContext(Dispatchers.IO) { link.heartbeat() }
                        message = if (link.streaming) "Live View active" else "Connected • Waiting for a request"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        message = "Station unreachable. Retrying…"
                    }
                    delay(3000)
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    link.close()
                    media.close()
                }
            }
        }
    }

    Text(message)
    qr?.let { code ->
        Image(remember(code) { code.bitmap().asImageBitmap() }, "Station pairing code", Modifier.size(260.dp))
    }
    val candidate = pending
    val controllerId = paired
    if (candidate != null) {
        Text(candidate.getString("email"))
        Text("Device ID  " + candidate.getString("controllerId"))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (approve in listOf(true, false)) {
                Button(enabled = !busy, onClick = {
                    action {
                        withContext(Dispatchers.IO) {
                            api.call("decide", JSONObject().put("pendingId", candidate.getString("pendingId"))
                                .put("approve", approve))
                        }
                        inspect()
                    }
                }) { Text(if (approve) "Approve" else "Deny") }
            }
        }
    } else if (controllerId != null) {
        Text("Device ID  $controllerId")
        OutlinedButton(onClick = {
            permissions.launch(arrayOf(android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO))
        }) { Text("Allow camera and microphone") }
        if (permissionNotice.isNotEmpty()) Text(permissionNotice)
        var confirm by remember { mutableStateOf(false) }
        OutlinedButton(onClick = { confirm = true }, enabled = !busy) { Text("Revoke access") }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Disconnect this Controller?") },
            text = { Text("It will need a new pairing code to reconnect.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    action {
                        withContext(Dispatchers.IO) {
                            api.call("revoke", JSONObject().put("controllerId", controllerId))
                        }
                        inspect()
                    }
                }) { Text("Revoke") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
        )
    } else {
        Button(enabled = !busy, onClick = {
            action {
                val code = withContext(Dispatchers.IO) { api.call("challenge") }
                qr = PairCode(code.getString("stationId"), code.getString("challenge"))
                message = "Scan with the Controller, then refresh here. Valid for two minutes."
            }
        }) { Text("Create new QR code") }
    }
    OutlinedButton(enabled = !busy, onClick = { action { inspect() } }) { Text("Refresh pairing") }
}

@Composable
private fun ControllerPairing(api: PairApi) {
    val prefs = LocalContext.current.getSharedPreferences("pairing", Context.MODE_PRIVATE)
    var stationId by remember { mutableStateOf(prefs.getString("station", null)) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var qr by remember { mutableStateOf<PairCode?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        qr = result.contents?.let { runCatching { PairCode.parse(it) }.getOrNull() }
        message = if (qr == null) "Scan a valid Cat Cam code." else "Station code scanned."
    }
    val resolver = LocalContext.current.contentResolver
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri?.scheme != "content") return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                qr = withContext(Dispatchers.IO) {
                    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                        val size = maxOf(info.size.width, info.size.height)
                        decoder.setTargetSampleSize((size / 1024).coerceAtLeast(1))
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                    PairCode.decode(bitmap)
                }
                message = "Station code scanned."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                qr = null
                message = "Choose an image with a valid Cat Cam code."
            } finally {
                busy = false
            }
        }
    }

    Text(message)
    stationId?.let { id ->
        var watching by remember(id) { mutableStateOf(false) }
        if (watching) {
            LiveView(api, id) { watching = false }
            return
        }
        Text("Station  $id")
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
                    message = if (e is ApiError && e.status == 403) "Access unavailable. Check Station approval."
                        else "Cannot reach the Station. Check the internet connection."
                } finally {
                    busy = false
                }
            }
        }) { Text("Check Station") }
    }
    Text("Pair a Station", style = MaterialTheme.typography.titleMedium)
    OutlinedButton(enabled = !busy, onClick = {
        scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("Scan the Station code").setBeepEnabled(false).setBarcodeImageEnabled(false))
    }) { Text("Scan QR code") }
    OutlinedButton(enabled = !busy, onClick = { imagePicker.launch("image/*") }) { Text("Open QR image") }
    val scanned = qr ?: return
    OutlinedTextField(email, { email = it }, label = { Text("Verified email") }, singleLine = true, enabled = !busy)
    OutlinedTextField(password, { password = it }, label = { Text("Password") },
        visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy)
    Button(enabled = !busy && email.isNotBlank() && password.isNotEmpty(), onClick = {
        busy = true
        scope.launch {
            try {
                val response = withContext(Dispatchers.IO) { api.enroll(scanned, email.trim(), password) }
                stationId = scanned.stationId
                prefs.edit { putString("station", scanned.stationId) }
                qr = null
                message = "Approve on the Station after comparing this device ID\n" + response.getString("controllerId")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Pairing failed. Check the account and scan a fresh code."
            } finally {
                password = ""
                busy = false
            }
        }
    }) { Text("Sign in and request pairing") }
}

@Composable
private fun LiveView(api: PairApi, id: String, stop: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val renderer = remember { SurfaceViewRenderer(context) }
    var label by remember { mutableStateOf("Connecting…") }
    AndroidView(factory = { renderer }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f))
    Text(label)
    Button(onClick = stop) { Text("End Live View") }
    LaunchedEffect(id, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val egl = EglBase.create()
            renderer.init(egl.eglBaseContext, null)
            var connected = false
            try {
                while (isActive) {
                    try {
                        val firstFrame = CompletableDeferred<Unit>()
                        val sink = VideoSink { frame ->
                            renderer.onFrame(frame)
                            firstFrame.complete(Unit)
                        }
                        val viewer = Viewer(api, id)
                        try {
                            withContext(Dispatchers.IO) { viewer.start(egl.eglBaseContext, sink) }
                            check(withTimeoutOrNull(10000) { firstFrame.await() } != null)
                            connected = true
                            label = "Live View"
                            while (isActive && withContext(Dispatchers.IO) { viewer.watch() }) delay(3000)
                        } finally {
                            withContext(NonCancellable + Dispatchers.IO) { viewer.close() }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is ApiError && e.status == 403) {
                            label = "Station access denied"
                            break
                        }
                        if (!connected) {
                            label = "Live View could not start. Check Station access and permissions."
                            break
                        }
                        label = "Live View unavailable. Retrying…"
                        delay(3000)
                    }
                    label = "Reconnecting…"
                }
            } finally {
                renderer.release()
                egl.release()
            }
        }
    }
}
