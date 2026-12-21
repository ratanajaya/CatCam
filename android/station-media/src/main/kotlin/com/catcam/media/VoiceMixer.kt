package com.catcam.media

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque

// WebRTC supplies 10 ms of mono PCM16 at 48 kHz per callback. Consume each
// playout block at most once, with mic capture as the recording clock.
internal class VoiceMixer {
    private val caller = ArrayDeque<ByteArray>()
    fun offer(block: ByteArray) {
        if (caller.size == 5) caller.removeFirst()
        caller.addLast(block)
    }

    fun clear() = caller.clear()

    fun mix(room: ByteArray): ByteArray {
        val remote = caller.pollFirst() ?: return room
        require(room.size == remote.size && room.size % 2 == 0)
        val input = ByteBuffer.wrap(remote).order(ByteOrder.LITTLE_ENDIAN)
        val result = ByteBuffer.wrap(room.copyOf()).order(ByteOrder.LITTLE_ENDIAN)
        for (offset in room.indices step 2) {
            val sum = result.getShort(offset).toInt() + input.getShort(offset)
            result.putShort(offset, sum.coerceIn(-32768, 32767).toShort())
        }
        return result.array()
    }
}
