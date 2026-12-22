package com.catcam.shared

import org.junit.Assert.*
import org.junit.Test

class PairCodeTest {
    @Test fun preserveLeadingZerosAndAcceptGroupedInput() {
        assertEquals("0012 0345", PairCode.display("00120345"))
        assertEquals("00120345", PairCode.input(" 0012 0345 "))
        assertEquals("00120345", PairCode.input("0012-0345"))
        assertEquals("001", PairCode.input("001"))
    }

    @Test fun neverTruncateOrAcceptOtherContent() {
        assertNull(PairCode.input("123456789"))
        assertNull(PairCode.input("123A5678"))
        assertNull(PairCode.input("catcam:1:example"))
        assertThrows(IllegalArgumentException::class.java) { PairCode.display("0000000") }
    }
}
