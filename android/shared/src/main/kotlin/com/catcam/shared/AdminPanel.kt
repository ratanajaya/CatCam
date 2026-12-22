package com.catcam.shared

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

/** The only way to activate is a local, confirmed PIN and recovery-code rehearsal. */
@Composable
internal fun AdminPanel(policy: StationPolicy, locked: Boolean, show: Boolean,
                       open: (Boolean) -> Unit, update: (Boolean) -> Unit, manage: () -> Unit) {
    val context = LocalContext.current
    val admin = remember { Administrator(context) }
    var configured by remember { mutableStateOf(admin.configured) }
    var notice by remember { mutableStateOf("") }
    BackHandler(enabled = locked) { open(false) }
    if (!show) {
        OutlinedButton(onClick = { notice = ""; open(true) }) { Text(if (locked) "Administrator" else "Dedicated Station setup") }
        return
    }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var backedUp by remember { mutableStateOf(false) }
    fun action(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                notice = "Could not apply the change. Check the device policy and recovery settings."
            } finally {
                update(policy.locked)
                configured = admin.configured
                pin = ""
                repeat = ""
                code = ""
                busy = false
            }
        }
    }
    @Composable fun secret(label: String, value: String, max: Int, set: (String) -> Unit) {
        OutlinedTextField(value, { if (it.length <= max && it.all { c -> c in '0'..'9' }) set(it) },
            label = { Text(label) }, singleLine = true, enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            visualTransformation = PasswordVisualTransformation())
    }
    Text(if (locked) "Station administrator" else "Dedicated Station", style = MaterialTheme.typography.titleLarge)
    if (!configured && !locked) {
        if (recovery == null) {
            Text("Set a local administrator PIN of 6–12 digits. Use a different PIN from your Android screen lock.")
            secret("Administrator PIN", pin, 12) { pin = it }
            secret("Repeat PIN", repeat, 12) { repeat = it }
            Button(enabled = !busy && AdminCode.validPin(pin) && pin == repeat,
                onClick = { recovery = AdminCode.recovery() }) { Text("Create recovery code") }
        } else {
            val generated = checkNotNull(recovery)
            Text("Store this 20-digit recovery code off the phone. It can exit the kiosk without the PIN.")
            Text(generated.chunked(4).joinToString(" "), style = MaterialTheme.typography.titleMedium)
            secret("Confirm recovery code", code, 20) { code = it }
            Button(enabled = !busy && code == generated, onClick = {
                action {
                    withContext(Dispatchers.Default) { admin.prepare(pin, generated) }
                    recovery = null
                    notice = "Codes saved. Test both from your backup before activation."
                }
            }) { Text("Save administrator codes") }
        }
    } else {
        secret(if (locked) "PIN or recovery code" else "Administrator PIN", pin, if (locked) 20 else 12) { pin = it }
        if (locked) {
            Text("Use your PIN for maintenance or your recovery code to exit the kiosk.")
            Button(enabled = !busy && AdminCode.validPin(pin), onClick = {
                action {
                    if (withContext(Dispatchers.Default) { admin.verify(pin, false) }) {
                        open(false)
                        manage()
                    } else notice = "Code unavailable or incorrect. Wait up to five minutes before retrying."
                }
            }) { Text("Maintenance") }
            OutlinedButton(enabled = !busy && pin.isNotEmpty(), onClick = {
                action {
                    if (withContext(Dispatchers.Default) { admin.verify(pin, true) }) {
                        policy.exit()
                        admin.clear()
                        open(false)
                        notice = "Dedicated mode ended. Create new codes to re-enter."
                    } else notice = "Code unavailable or incorrect. Wait up to five minutes before retrying."
                }
            }) { Text("Exit kiosk") }
        } else {
            secret("Recovery code from backup", code, 20) { code = it }
            suspend fun verifyBoth(): Boolean {
                val ok = withContext(Dispatchers.Default) {
                    code.length == 20 && admin.verify(pin, false) && admin.verify(code, true)
                }
                notice = if (ok) "Both administrator codes verified."
                    else "Incorrect codes or too many attempts. Wait up to five minutes and retry."
                return ok
            }
            Button(enabled = !busy, onClick = { action { verifyBoth() } }) { Text("Test recovery") }
            Text(when {
                !policy.enrolled -> "Device Owner enrollment required. No policies are active."
                !policy.ready -> "Unlock the Realme and grant camera and microphone access."
                else -> "This makes Cat Cam your Home screen. Keep recovery access available."
            })
            if (policy.ready) {
                Row {
                    Checkbox(backedUp, { backedUp = it }, enabled = !busy)
                    Text("I verified the phone backup, signing key backup and recovery plan.")
                }
                Button(enabled = backedUp && !busy, onClick = {
                    action {
                        if (verifyBoth()) {
                            policy.enter()
                            open(false)
                        }
                    }
                }) { Text("Activate dedicated mode") }
            }
            TextButton(enabled = !busy, onClick = {
                action {
                    if (withContext(Dispatchers.Default) { admin.verify(pin, false) }) admin.clear()
                    else notice = "Enter the current PIN to change it."
                }
            }) { Text("Reset codes with PIN") }
        }
    }
    if (notice.isNotBlank()) Text(notice)
    TextButton(enabled = !busy, onClick = { open(false) }, modifier = Modifier.padding(bottom = 8.dp)) { Text("Cancel") }
}
