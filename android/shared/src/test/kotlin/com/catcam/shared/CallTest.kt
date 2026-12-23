package com.catcam.shared

import com.catcam.shared.session.Clip
import com.catcam.shared.session.Lens
import com.catcam.shared.session.Recording
import com.catcam.shared.session.Status
import com.catcam.shared.session.StopReason
import org.junit.Assert.*
import org.junit.Test

class CallTest {
    @Test fun modesDistinguishWatchingSavingAndCalling() {
        val modes = ViewerPanel.entries.filter { it.description != null }
        assertEquals(listOf("CCTV", "Record Video", "Video Call"), modes.map { it.title })
        val watching = Status(Lens.FRONT, liveView = true, intercom = false)
        val clip = Clip("clip", Lens.FRONT)
        val recording = Recording("recording", clip, emptyList())
        val call = watching.copy(intercom = true)
        assertEquals("CCTV · Live only", watching.sessionLabel(video = true))
        assertEquals("Voice call active", call.sessionLabel(video = false))
        assertEquals("Video call active · Recording on Station",
            call.copy(recording = recording).sessionLabel(video = true))
        assertEquals("CCTV · Recording on Station",
            watching.copy(recording = recording).sessionLabel(video = false))
        val stopped = recording.copy(current = null, completed = listOf(clip), reason = StopReason.MANUAL)
        assertEquals("Video call active", call.copy(recording = stopped).sessionLabel(video = true))
    }

    @Test fun audioStartsOnceWhenReadyAndRetriesOnlyAfterStopping() {
        val changes = mutableListOf<Boolean>()
        startCallAudio(changes::add) { true }
        assertEquals(listOf(true), changes)
        changes.clear()
        var attempts = 0
        startCallAudio(changes::add) { ++attempts == 2 }
        assertEquals(listOf(true, false, true), changes)
    }

    @Test fun unavailableAudioIsStoppedAndFailsTheCall() {
        val changes = mutableListOf<Boolean>()
        assertThrows(IllegalStateException::class.java) {
            startCallAudio(changes::add) { false }
        }
        assertEquals(listOf(true, false, true, false), changes)
    }
}
