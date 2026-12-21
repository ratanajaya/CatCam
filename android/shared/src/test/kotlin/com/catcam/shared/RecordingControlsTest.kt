package com.catcam.shared

import com.catcam.shared.session.Command
import com.catcam.shared.session.StopReason
import org.junit.Assert.*
import org.junit.Test

class RecordingControlsTest {
    @Test fun timersRejectInvalidCustomInputWithoutFallingBackToManual() {
        assertEquals(Command.StartRecording(), RecordingTimer.MANUAL.start("3"))
        assertEquals(listOf(5L, 15L, 30L, 60L, 7L),
            RecordingTimer.entries.mapNotNull { it.start("7")?.durationMs?.div(60_000) })
        for (value in listOf("", "0", "-1", "1.5", "9999999999999")) {
            assertNull(RecordingTimer.CUSTOM.start(value))
        }
        assertEquals(180_000_000_000L, RecordingTimer.CUSTOM.start("3000000")?.durationMs)
    }

    @Test fun safetyFeedbackExpiresAndRejectsMalformedSamples() {
        val reports = SafetyReports()
        assertNull(reports.latest(0))
        reports.receive("""{"freeBytes":100,"blocked":"STORAGE"}""", 100)
        assertEquals(RecordingSafety(100, StopReason.STORAGE), reports.latest(10100))
        assertNull(reports.latest(10101))
        assertNull(reports.latest(99))
        reports.receive("""{"freeBytes":1234567890}""", 200)
        assertEquals(RecordingSafety(1234567890), reports.latest(201))
        for (text in listOf("bad", """{"freeBytes":-1}""", """{"freeBytes":1,"blocked":"MANUAL"}""")) {
            reports.receive(text, 300)
            assertNull(reports.latest(300))
        }
    }
}
