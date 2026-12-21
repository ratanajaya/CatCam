package com.catcam.media

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioClockTest {
    @Test fun ignoresCallbackJitterButAccountsForLostTime() {
        val clock = AudioClock()
        assertEquals(0L, clock.advance(10_000, 480))
        assertEquals(10_000L, clock.advance(100_000, 480))
        assertEquals(20_000L, clock.advance(30_000, 480))
        repeat(20) { clock.advance(140_000L + 10_000 * it, 480) }
        assertEquals(330_000L, clock.nextUs)
    }
}
