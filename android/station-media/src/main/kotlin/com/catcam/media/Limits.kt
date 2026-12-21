package com.catcam.media

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import java.time.Duration

enum class RecordingPreset(minutes: Long) {
    FIVE(5), FIFTEEN(15), THIRTY(30), SIXTY(60);
    val duration: Duration = Duration.ofMinutes(minutes)
}

internal class Limits(
    val now: () -> Long,
    private val available: () -> Long,
    private val hot: () -> Boolean
) {
    constructor(context: Context, directory: File) : this(
        SystemClock::elapsedRealtime,
        { directory.usableSpace },
        { context.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE }
    )

    fun deadline(duration: Duration?): Long? = duration?.let {
        val ms = it.toMillis()
        require(ms > 0)
        Math.addExact(now(), ms)
    }

    fun reason(deadline: Long?): StopReason? = when {
        deadline != null && now() >= deadline -> StopReason.EXPIRED
        available() <= 256L * 1024 * 1024 -> StopReason.STORAGE
        hot() -> StopReason.THERMAL
        else -> null
    }
}
