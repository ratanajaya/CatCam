package com.catcam.media

import org.junit.Assert.assertThrows
import org.junit.Test

class OpticsTest {
    @Test fun validateAgainstActiveLens() {
        val front = Optics(100, -30, 30, flash = false, adjustableFocus = false)
        front.copy(zoom = 100, exposure = -30)
        assertThrows(IllegalArgumentException::class.java) { front.copy(torch = true) }
        assertThrows(IllegalArgumentException::class.java) { front.copy(infinity = true) }
        assertThrows(IllegalArgumentException::class.java) { front.copy(zoom = 9) }
        assertThrows(IllegalArgumentException::class.java) { front.copy(zoom = 101) }
        assertThrows(IllegalArgumentException::class.java) { front.copy(exposure = 31) }
        front.copy(flash = true, adjustableFocus = true, infinity = true, torch = true)
    }
}
