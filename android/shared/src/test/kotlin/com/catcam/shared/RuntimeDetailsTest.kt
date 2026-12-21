package com.catcam.shared

import org.junit.Assert.assertEquals
import org.junit.Test

class RuntimeDetailsTest {
    @Test fun showsRuntimeValuesInDeviceOrder() {
        val details = runtimeDetails("com.catcam.station", "Test", "15", 35,
            listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals(listOf("com.catcam.station", "Test", "15 (API 35)", "arm64-v8a, armeabi-v7a"),
            details.values.toList())
    }

    @Test fun missingHardwareInformationIsExplicit() {
        val details = runtimeDetails("com.catcam.controller", "", "16", 36, listOf(" "))
        assertEquals("Unknown", details["Model"])
        assertEquals("Unknown", details["Supported ABIs"])
    }
}
