package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class PackageRecoveryTest {
    @Test fun onlyConfigurableStatesAreOffered() {
        val states = listOf("installed", "unpacked", "half-configured", "triggers-awaited",
            "triggers-pending", "half-installed", "config-files")
        val status = states.joinToString("\n\n") { "Package: pkg-$it\nStatus: install ok $it" }
        assertEquals(listOf("pkg-half-configured", "pkg-triggers-awaited", "pkg-triggers-pending",
            "pkg-unpacked"), PackageRecovery.pending(status.reader()))
    }

    @Test fun auditWarningsPreventSuccess() {
        assertFalse(PackageHealth(emptyList(), "missing files").healthy)
        assertFalse(PackageHealth(listOf("sqv"), "").healthy)
        assertTrue(PackageHealth(emptyList(), "").healthy)
    }

    @Test(expected = IllegalStateException::class)
    fun emptyDatabaseFails() { PackageRecovery.pending("".reader()) }

    @Test(expected = IllegalStateException::class)
    fun orphanStatusFails() {
        PackageRecovery.pending("Package: sqv\nStatus: install ok installed\n\nStatus: install ok unpacked".reader())
    }
}
