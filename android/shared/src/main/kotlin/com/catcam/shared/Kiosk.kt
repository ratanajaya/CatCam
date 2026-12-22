package com.catcam.shared

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun ExitGesture(modifier: Modifier = Modifier, request: () -> Unit) {
    Surface(modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Text("Hold to exit kiosk", Modifier.combinedClickable(
            role = Role.Button, onClick = {}, onLongClickLabel = "Show exit confirmation",
            onLongClick = request
        ).padding(horizontal = 20.dp, vertical = 16.dp))
    }
}

@Composable
internal fun Kiosk(policy: StationPolicy, locked: Boolean, confirming: Boolean,
                   request: (Boolean) -> Unit, update: (Boolean) -> Unit) {
    var notice by remember { mutableStateOf("") }
    BackHandler(enabled = locked) { request(false) }
    if (locked) {
        ExitGesture { request(true) }
        if (confirming) {
            LaunchedEffect(Unit) {
                delay(30_000)
                request(false)
            }
            AlertDialog(
                onDismissRequest = { request(false) },
                title = { Text("Exit kiosk?") },
                text = { Text("Android Home will be available. Leaving Cat Cam can interrupt remote viewing.") },
                confirmButton = { TextButton(onClick = {
                    request(false)
                    try {
                        policy.exit()
                        notice = ""
                    } catch (_: Exception) {
                        notice = "Could not exit kiosk. Hold to try again."
                    }
                    update(policy.locked)
                }) { Text("Exit kiosk") } },
                dismissButton = { TextButton(onClick = { request(false) }) { Text("Stay in kiosk") } }
            )
        }
    } else if (policy.enrolled) {
        var backedUp by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        if (policy.ready) {
            Text("Dedicated mode makes Cat Cam your Home screen. Hold and confirm to exit.")
            Row {
                Checkbox(backedUp, { backedUp = it }, enabled = !busy)
                Text("I verified the phone backup, signing key backup and recovery plan.")
            }
            Button(enabled = backedUp && !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        policy.enter()
                        notice = ""
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        notice = "Could not activate kiosk. Check device policy and permissions."
                    } finally {
                        update(policy.locked)
                        busy = false
                    }
                }
            }) { Text("Activate dedicated mode") }
        } else Text("Unlock the Realme and grant camera and microphone access to activate kiosk.")
    } else Text("Dedicated mode requires Device Owner enrollment.")
    if (notice.isNotEmpty()) Text(notice)
}
