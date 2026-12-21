package com.catcam.media

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import java.time.Duration

internal class Limits(
    val now: () -> Long,
    private val available: () -> Long,
    private val hot: () -> Boolean
) {
    constructor(context: Context, directory: File) : this(
        SystemClock::elapsedRealtime,
        { (if (directory.exists()) directory else context.filesDir).usableSpace },
        { context.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE }
    )

    fun deadline(duration: Duration?): Long? = duration?.let {
        val ms = it.toMillis()
        require(ms > 0)
        Math.addExact(now(), ms)
    }

    fun safety(): RecordingSafety {
        val free = available()
        val blocked = when {
            free <= 256L * 1024 * 1024 -> StopReason.STORAGE
            hot() -> StopReason.THERMAL
            else -> null
        }
        return RecordingSafety(free, blocked)
    }

    fun reason(deadline: Long?): StopReason? =
        if (deadline != null && now() >= deadline) StopReason.EXPIRED else safety().blocked
}

data class RecordingSafety(val freeBytes: Long, val blocked: StopReason?)
