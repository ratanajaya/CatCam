package com.catcam.shared

import com.catcam.shared.session.StopReason
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class RecordingSafety(val freeBytes: Long, val blocked: StopReason? = null) {
    init {
        require(freeBytes >= 0)
        require(blocked == null || blocked == StopReason.STORAGE || blocked == StopReason.THERMAL)
    }
}

/** Advisory only. The Station always rechecks before opening a file and during capture. */
internal class SafetyReports {
    @Volatile private var sample: Pair<Long, RecordingSafety>? = null

    fun receive(text: String, elapsedMs: Long) {
        sample = runCatching { elapsedMs to Json.decodeFromString<RecordingSafety>(text) }.getOrNull()
    }

    fun latest(elapsedMs: Long): RecordingSafety? =
        sample?.takeIf { elapsedMs - it.first in 0..10_000 }?.second
}
