package com.catcam.shared

import org.junit.Assert.*
import org.junit.Test

class LiveQualityTest {
    @Test fun presetsAreBoundedAndAcknowledgedOnlyAfterApplication() {
        val applied = mutableListOf<List<Int>>()
        for (request in listOf("LOW", "STANDARD", "HIGH")) {
            assertEquals(request, qualityReply(request) {
                applied.add(listOf(it.width, it.height, it.fps, it.kbps))
            })
        }
        assertEquals(listOf(listOf(320, 180, 10, 350), listOf(640, 360, 24, 1500),
            listOf(1280, 720, 30, 3000)), applied)
    }

    @Test fun unsupportedAndFailedChangesAreRejected() {
        for (request in listOf("", "4K", "low", "HIGH ", "SWITCH", "REJECTED")) {
            assertEquals("REJECTED", qualityReply(request) { error("Should not reach sender") })
        }
        assertEquals("REJECTED", qualityReply("HIGH") { false })
    }
}
