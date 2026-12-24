package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class GpuBenchmarkTest {
    @Test fun parsesSuccessfulRun() {
        val result = parseGpuBenchmark(0, "ZINK_OK\nBENCHMARK 120 frames 1.250 seconds 96.0 FPS 10.42 ms/frame\n")
        assertTrue(result.passed)
        assertEquals(96f, result.fps!!, .01f)
        assertEquals(10.42f, result.frameMs!!, .01f)
    }

    @Test fun failureDoesNotExposeNumbersAsValid() {
        val result = parseGpuBenchmark(20, "BENCHMARK 120 frames 1.250 seconds 96.0 FPS 10.42 ms/frame\n")
        assertFalse(result.passed)
        assertEquals(96f, result.fps!!, .01f)
    }
}
