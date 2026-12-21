package com.catcam.media

import org.junit.Assert.*
import org.junit.Test

class CaptureOwnersTest {
    private val events = mutableListOf<String>()
    private var fail = ""
    private val sources = object : Sources {
        fun event(name: String) {
            events.add(name)
            check(fail != name)
        }
        override fun openCamera(lens: Lens) = event(lens.name)
        override fun closeCamera() = event("closed")
        override fun startMic() = event("mic")
        override fun stopMic() = event("silent")
    }
    private val owners = CaptureOwners(sources, Lens.FRONT)

    @Test fun lastConsumerClosesEachSource() {
        assertFalse(owners.camera || owners.mic)
        owners.acquire(Consumer.PREVIEW)
        assertFalse(owners.mic)
        owners.acquire(Consumer.LIVE)
        owners.acquire(Consumer.RECORD)
        owners.release(Consumer.LIVE)
        assertTrue(owners.mic)
        owners.release(Consumer.RECORD)
        assertTrue(owners.camera)
        assertFalse(owners.mic)
        owners.close()
        assertEquals(listOf("FRONT", "mic", "silent", "closed"), events)
    }

    @Test fun liveSurvivesRecorderStopAndViceVersa() {
        owners.acquire(Consumer.RECORD)
        owners.acquire(Consumer.LIVE)
        owners.release(Consumer.RECORD)
        owners.acquire(Consumer.RECORD)
        owners.release(Consumer.LIVE)
        owners.release(Consumer.RECORD)
        assertEquals(listOf("FRONT", "mic", "silent", "closed"), events)
    }

    @Test fun micFailureRollsBackOnlyNewCamera() {
        fail = "mic"
        assertThrows(IllegalStateException::class.java) { owners.acquire(Consumer.RECORD) }
        assertFalse(owners.camera)
        owners.acquire(Consumer.PREVIEW)
        assertThrows(IllegalStateException::class.java) { owners.acquire(Consumer.LIVE) }
        assertTrue(owners.camera)
        assertFalse(owners.mic)
        assertEquals(listOf("FRONT", "mic", "closed", "FRONT", "mic"), events)
    }

    @Test fun failedCameraLeavesIdleAndAllowsRetry() {
        fail = "FRONT"
        assertThrows(IllegalStateException::class.java) { owners.acquire(Consumer.LIVE) }
        assertFalse(owners.camera || owners.mic)
        fail = ""
        owners.acquire(Consumer.LIVE)
        owners.close()
        assertEquals(listOf("FRONT", "FRONT", "mic", "silent", "closed"), events)
    }

    @Test fun failedSwitchRestoresLiveWithoutRestartingMic() {
        owners.acquire(Consumer.LIVE)
        fail = "REAR"
        assertThrows(IllegalStateException::class.java) { owners.select(Lens.REAR) }
        assertEquals(Lens.FRONT, owners.lens)
        assertEquals(listOf("FRONT", "mic", "closed", "REAR", "FRONT"), events)
        owners.close()
    }
}
