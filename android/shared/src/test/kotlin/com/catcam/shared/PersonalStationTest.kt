package com.catcam.shared

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class PersonalStationTest {
    @Test fun installerOnlySetsTheExpectedPhoneAndNeverOverwritesAnotherStation() {
        assertTrue(canConfigure("phone", "phone", null, "station"))
        assertTrue(canConfigure("phone", "phone", "station", "station"))
        assertFalse(canConfigure("phone", "other", null, "station"))
        assertFalse(canConfigure("phone", "phone", "existing", "station"))
        assertFalse(canConfigure("phone", "phone", null, "phone"))
        assertFalse(canConfigure("phone", "phone", null, ""))
        assertFalse(canConfigure("phone", "phone", null, "other/station"))
    }

    @Test fun refreshOnlyOnUnauthenticatedAndOnlyOnce() {
        var cached = "old"
        val sent = mutableListOf<String>()
        val response = authenticated({ cached }, { assertEquals("old", it); cached = "new" }) {
            sent.add(it)
            if (it == "old") throw ApiError(401)
            "ok"
        }
        assertEquals("ok", response)
        assertEquals(listOf("old", "new"), sent)
        var attempts = 0
        assertThrows(ApiError::class.java) {
            authenticated({ cached }, {}) { attempts++; throw ApiError(401) }
        }
        assertEquals(2, attempts)
    }

    @Test fun denialOrUncertainWriteNeverResetsIdentityOrReplays() {
        for (failure in listOf(ApiError(403), ApiError(503), IOException())) {
            var attempts = 0
            val error = assertThrows(IOException::class.java) {
                authenticated({ "same" }, { fail() }) { attempts++; throw failure }
            }
            assertSame(failure, error)
            assertEquals(1, attempts)
        }
    }
}
