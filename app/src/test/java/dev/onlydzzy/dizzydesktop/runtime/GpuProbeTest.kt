package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class GpuProbeTest {
    private val sample = "Vulkan 1.4 Turnip Adreno (TM) 830\nEGL zink Vulkan 1.4(Turnip Adreno (TM) 830)\nZINK_OK\nprobe=0\n"

    @Test fun requiresCompleteReadbackAndCleanExit() {
        assertTrue(gpuProbePassed(0, sample, false))
        assertFalse(gpuProbePassed(0, sample.substringBefore("ZINK_OK"), false))
        assertFalse(gpuProbePassed(1, sample, false))
        assertFalse(gpuProbePassed(0, "ICD loaded\nprobe=12", false))
    }

    @Test fun softwareNeverQualifiesForHardware() {
        val log = sample.replace("Turnip Adreno (TM) 830", "llvmpipe")
        assertFalse(gpuProbePassed(0, log, false))
        assertTrue(gpuProbePassed(0, log, true))
    }
}
