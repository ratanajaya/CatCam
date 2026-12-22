package com.catcam.shared

import org.junit.Assert.*
import org.junit.Test

class AdministratorTest {
    @Test fun recoveryAndPinAreDistinct() {
        val recovery = AdminCode.recovery()
        assertTrue(recovery.matches(Regex("[0-9]{20}")))
        assertFalse(AdminCode.validPin(recovery))
        assertFalse(AdminCode.validPin("1234"))
        assertFalse(AdminCode.validPin("abcdef"))
        assertFalse(AdminCode.validPin("000000"))
        assertTrue(AdminCode.validPin("031489"))
        val verifier = AdminCode.encode(recovery)
        assertTrue(AdminCode.matches(recovery, verifier))
        assertFalse(AdminCode.matches("031489", verifier))
        assertNotEquals(verifier, AdminCode.encode(recovery))
    }
    @Test fun retriesAreBounded() {
        assertEquals(0L, AdminCode.delayMs(2))
        assertEquals(30_000L, AdminCode.delayMs(3))
        assertEquals(300_000L, AdminCode.delayMs(6))
    }
}
