package com.catcam.shared

import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.webrtc.SurfaceViewRenderer
import kotlin.math.roundToInt

@Composable
internal fun StationScreen(display: StationDisplay?, dedicated: Boolean = false, confirming: Boolean = false, exit: (() -> Unit)? = null) {
    val context = LocalContext.current
    val window = checkNotNull(androidx.activity.compose.LocalActivity.current).window
    val brightness = when {
        confirming -> -1
        display == null -> 5
        display.dimIdle && !display.live -> 5
        else -> display.brightness
    }
    val keepAwake = dedicated || display?.dimIdle == true || display?.caller == true
    DisposableEffect(brightness, keepAwake) {
        val original = window.attributes.screenBrightness
        window.attributes = window.attributes.apply { screenBrightness = if (brightness < 0) -1f else brightness / 100f }
        if (keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window.attributes = window.attributes.apply { screenBrightness = original }
            if (keepAwake) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    if (display?.caller == true && !confirming) {
        Dialog({}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false,
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            val renderer = remember(context) { SurfaceViewRenderer(context) }
            DisposableEffect(renderer, display) {
                // An unrelated EGL root can swap black frames while reporting normal FPS.
                // The media engine owns the root and outlives the call dialog.
                renderer.init(display.decoderContext, null)
                display.attach(renderer)
                onDispose {
                    display.attach(null)
                    renderer.release()
                }
            }
            Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    AndroidView({ renderer }, Modifier.fillMaxSize().wrapContentSize())
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Call in progress", color = Color.White, modifier = Modifier.weight(1f))
                    if (dedicated && exit != null) ExitGesture(request = exit)
                }
            }
        }
    }
}

@Composable
internal fun RemotePanel(health: Health?, enabled: Boolean, submit: (Change) -> Unit) {
    Text("Remote Management", style = MaterialTheme.typography.titleLarge)
    if (health == null) {
        Text("Waiting for a current Station report…")
        return
    }
    Text("Last contact · " + timestamp(health.lastContact))
    val battery = if (health.battery in 0..100) "${health.battery}%" else "Unknown"
    val thermal = listOf("Normal", "Light", "Moderate", "Severe", "Critical", "Emergency", "Shutdown")
        .getOrNull(health.thermal) ?: "Unknown"
    Text("Battery $battery" + (if (health.charging) " · Charging" else "") +
        (health.tenthsC?.let { " · ${it / 10f} °C" } ?: ""))
    Text("Thermal status · $thermal\n${health.freeBytes / 1048576} MiB free")
    Text(health.network.name + if (health.validated) " · Internet verified" else " · Internet unverified")
    val camera = health.camera
    fun send(key: Setting, value: Int) =
        submit(Change(key, value, camera?.lens ?: com.catcam.shared.session.Lens.FRONT))
    @Composable fun toggle(key: Setting, label: String, current: Boolean) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            Switch(current, { send(key, if (it) 1 else 0) }, enabled = enabled)
        }
    }
    @Composable fun adjust(key: Setting, label: String, value: Int, low: Int, high: Int) {
        if (high <= low) return
        var position by remember(value, camera?.lens, enabled) { mutableFloatStateOf(value.toFloat()) }
        val amount = position.roundToInt()
        Text(label + " · " + if (key == Setting.ZOOM) "${amount / 10f}×" else amount.toString())
        Slider(position, { position = it }, valueRange = low.toFloat()..high.toFloat(), enabled = enabled,
            onValueChangeFinished = { send(key, position.roundToInt()) })
    }
    HorizontalDivider()
    if (camera == null) Text("No active camera") else {
        Text("${camera.lens.name.lowercase().replaceFirstChar { it.uppercase() }} camera settings")
        adjust(Setting.ZOOM, "Zoom", camera.zoom, 10, camera.maxZoom)
        adjust(Setting.EXPOSURE, "Exposure compensation steps", camera.exposure, camera.minExposure, camera.maxExposure)
        if (camera.adjustableFocus) toggle(Setting.INFINITY, "Focus at infinity", camera.infinity)
        else Text("Focus is fixed or controlled by the camera")
        if (camera.flash) toggle(Setting.TORCH, "Torch", camera.torch) else Text("No torch on this lens")
    }
    toggle(Setting.MIC, "Send room audio to Controller", health.microphone)
    Text("Station recordings keep room audio.", style = MaterialTheme.typography.bodySmall)
    adjust(Setting.SPEAKER, "Station call speaker %", health.speaker, 0, 100)
    adjust(Setting.BRIGHTNESS, "Display brightness %", health.brightness.takeIf { it > 0 } ?: 50, 5, 100)
    if (health.brightness < 0) Text("Using system brightness")
    else TextButton(enabled = enabled, onClick = { send(Setting.BRIGHTNESS, -1) }) { Text("Use system brightness") }
    toggle(Setting.DIM_IDLE, "Dim screen between views", health.dimIdle)
    HorizontalDivider()
    Text("Recent Station events", style = MaterialTheme.typography.titleMedium)
    health.events.asReversed().forEach { Text(timestamp(it.at) + " · " + it.event.name.lowercase()) }
    Text("Restarting ends the call. CCTV reconnects automatically and the Station keeps recording.")
    OutlinedButton(enabled = enabled, onClick = { send(Setting.RESTART, 1) }) { Text("Restart connection") }
}
