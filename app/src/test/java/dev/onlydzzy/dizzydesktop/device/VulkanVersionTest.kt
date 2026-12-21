package dev.onlydzzy.dizzydesktop.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VulkanVersionTest {
    @Test fun decodesReportedVersion() {
        assertEquals(VulkanVersion(1, 3, 250), decodeVulkanVersion((1 shl 22) or (3 shl 12) or 250))
    }

    @Test fun rejectsMissingOrInvalidVersion() {
        assertNull(decodeVulkanVersion(0))
        assertNull(decodeVulkanVersion(-1))
        assertNull(decodeVulkanVersion(250))
    }
}
