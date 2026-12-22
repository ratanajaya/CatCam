package com.catcam.shared

import com.catcam.shared.session.Lens
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ManagementTest {
    private val front = CameraSettings(Lens.FRONT, 100, -30, 30, false, false, 10, 0, false, false)
    @Test fun rejectStaleAndUnsupportedChanges() {
        val rear = front.copy(lens = Lens.REAR, flash = true)
        val change = Change(Setting.TORCH, 1, Lens.REAR)
        assertTrue(change.optics(rear).torch)
        assertThrows(IllegalArgumentException::class.java) { change.optics(front) }
        assertThrows(IllegalArgumentException::class.java) { change.copy(lens = Lens.FRONT).optics(front) }
        assertThrows(IllegalArgumentException::class.java) { change.copy(value = 2).optics(rear) }
        assertThrows(IllegalArgumentException::class.java) { change.copy(setting = Setting.ZOOM).optics(rear) }
    }

    @Test fun logsContainOnlyEventAndTime() {
        val log = Diagnostics()
        repeat(14) { log.add(Event.CONNECTED) }
        log.add(Event.LOST)
        assertEquals(12, log.recent().size)
        assertTrue(Json.encodeToString(log.recent().last()).matches(Regex("""\{"event":"LOST","at":[0-9]+}""")))
    }
}
