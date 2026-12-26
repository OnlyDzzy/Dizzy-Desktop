package dev.onlydzzy.dizzydesktop.ui

import dev.onlydzzy.dizzydesktop.runtime.DesktopBackend
import org.junit.Assert.*
import org.junit.Test

class TranslatorBenchmarkTest {
    @Test fun runsIdenticalGuest() {
        assertEquals(DesktopBackend.x86GameArgs.last(), DesktopBackend.boxGameArgs.last())
        assertNotEquals(DesktopBackend.x86GameArgs.first(), DesktopBackend.boxGameArgs.first())
        assertTrue(DesktopBackend.isGame(DesktopBackend.boxGameArgs))
    }

    @Test fun usesElapsedTimeAndFrameDelta() {
        fun point(ms: Long, frames: Long, ticks: Long, mib: Long) =
            BenchPoint(ms, frames, listOf(ProcessReading(5, 1, ticks, mib * 1048576, null)))
        val result = summarizeBench(listOf(point(5000, 100, 12, 20), point(7500, 150, 137, 40)), 100, 2)
        assertEquals(20.0, result.fps, 0.001)
        assertEquals(25.0, result.cpu!!, 0.001)
        assertEquals(30.0, result.ram!!, 0.001)
    }

    @Test fun doesNotInventUnavailableCounters() {
        val result = summarizeBench(listOf(BenchPoint(0, 0, emptyList()), BenchPoint(1000, 5, emptyList())), 100, 1)
        assertNull(result.ram)
        assertNull(result.cpu)
    }
}
