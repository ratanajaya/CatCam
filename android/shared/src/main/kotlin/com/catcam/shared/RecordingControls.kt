package com.catcam.shared

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.catcam.shared.session.Command
import com.catcam.shared.session.Lens
import com.catcam.shared.session.Recording
import com.catcam.shared.session.StopReason
import java.text.DateFormat
import java.util.Date

internal enum class RecordingTimer(val label: String, private val minutes: Int? = null) {
    MANUAL("Until stopped"), FIVE("5 min", 5), FIFTEEN("15 min", 15), THIRTY("30 min", 30),
    SIXTY("60 min", 60), CUSTOM("Custom");

    fun start(custom: String): Command.StartRecording? {
        if (this == MANUAL) return Command.StartRecording()
        val value = minutes ?: custom.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return Command.StartRecording(value * 60_000L)
    }
}

internal fun deadlineLabel(deadlineMs: Long?): String {
    if (deadlineMs == null) return "No timer"
    val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
    return "Stops at " + format.format(Date(deadlineMs))
}

private fun StopReason.description() = when (this) {
    StopReason.MANUAL -> "Stopped manually"
    StopReason.EXPIRED -> "Timer ended"
    StopReason.STORAGE -> "Low storage • Free up space on the Station"
    StopReason.THERMAL -> "Station too hot • Allow it to cool"
    StopReason.FAILED -> "Recording failed • Check the Station camera and storage"
}

private fun Lens.label() = if (this == Lens.FRONT) "Front" else "Rear"

@Composable
internal fun RecordingControls(recording: Recording?, safety: RecordingSafety?, enabled: Boolean,
                               submit: (Command) -> Unit) {
    var timer by remember { mutableStateOf(RecordingTimer.MANUAL) }
    var custom by remember { mutableStateOf("") }
    val clip = recording?.current
    Text(if (clip == null) "Save video on the Station" else "Recording • Clip ${recording.completed.size + 1} · ${clip.lens.label()}",
        style = MaterialTheme.typography.titleMedium)
    Text("Recording continues after you disconnect. Low storage or overheating can stop it.",
        style = MaterialTheme.typography.bodySmall)
    Text(if (safety == null) "Waiting for Station storage status…"
        else "${safety.freeBytes / 1_048_576} MiB free • 256 MiB reserved")
    val reason = recording?.reason
    if (reason != null) Text(reason.description())
    if (safety?.blocked != null && safety.blocked != reason) {
        Text(safety.blocked.description(), color = MaterialTheme.colorScheme.error)
    }
    if (recording != null && recording.completed.isNotEmpty()) {
        Text("Saved on Station · " + recording.completed.mapIndexed { index, saved ->
            "${index + 1} ${saved.lens.label()}"
        }.joinToString(", "))
    }
    if (clip != null) {
        Text(deadlineLabel(recording.deadlineMs))
        Text("Switching cameras starts a new clip.",
            style = MaterialTheme.typography.bodySmall)
        Button(enabled = enabled, onClick = { submit(Command.StopRecording(recording.recordingId)) }) {
            Text("Stop recording")
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RecordingTimer.entries.forEach { option ->
                FilterChip(selected = timer == option, enabled = enabled, onClick = { timer = option },
                    label = { Text(option.label) })
            }
        }
        val start = timer.start(custom)
        if (timer == RecordingTimer.CUSTOM) {
            OutlinedTextField(value = custom, onValueChange = { custom = it }, enabled = enabled,
                label = { Text("Minutes") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true, isError = custom.isNotEmpty() && start == null,
                supportingText = { Text("Enter a positive whole number of minutes.") })
        }
        Button(enabled = enabled && start != null && safety != null && safety.blocked == null,
            onClick = { start?.let(submit) }) { Text("Start recording on Station") }
    }
}
