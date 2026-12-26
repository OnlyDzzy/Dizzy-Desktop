package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class FexProbeTest {
    @Test fun requiresStandaloneGuestOutput() {
        assertTrue(fexPassed(0, "FEX log\nDIZZY_X86_64_OK\n"))
        assertFalse(fexPassed(0, ""))
        assertFalse(fexPassed(0, "missing DIZZY_X86_64_OK"))
    }

    @Test fun rejectsFailedProcessEvenAfterGuestOutput() {
        assertFalse(fexPassed(124, "DIZZY_X86_64_OK"))
    }
}
