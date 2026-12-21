package com.catcam.media

import org.junit.Assert.*
import org.junit.Test

class VoiceMixerTest {
    @Test fun oneCopyWithSaturationAndNoLoopback() {
        val mixer = VoiceMixer()
        val room = byteArrayOf(1, 0, -1, 127, 0, -128)
        mixer.offer(byteArrayOf(4, 0, 1, 0, -1, -1))
        assertArrayEquals(byteArrayOf(5, 0, -1, 127, 0, -128), mixer.mix(room))
        assertEquals(1, room.first().toInt())
        assertSame(room, mixer.mix(room))
    }

    @Test fun hangupDiscardsQueuedVoice() {
        val mixer = VoiceMixer()
        mixer.offer(byteArrayOf(50, 0))
        mixer.clear()
        assertArrayEquals(ByteArray(2), mixer.mix(ByteArray(2)))
    }
}
