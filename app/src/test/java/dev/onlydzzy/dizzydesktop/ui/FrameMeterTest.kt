package dev.onlydzzy.dizzydesktop.ui

import dev.onlydzzy.dizzydesktop.runtime.FrameMeter
import org.junit.Assert.*
import org.junit.Test

class FrameMeterTest {
    @Test fun rollingWindowWrapAndIdle() {
        val meter = FrameMeter()
        for (i in 0..1500) meter.record(i * 20_000_000L)
        val stats = meter.sample(30_000_000_000L)
        assertEquals(50f, stats.fps, .01f)
        assertEquals(20f, stats.meanMs!!)
        assertEquals(20f, stats.p95Ms!!)
        assertNull(meter.sample(32_000_000_000L).meanMs)
        meter.reset()
        assertEquals(0f, meter.sample(30_000_000_000L).fps, .01f)
    }

    @Test fun slowFramesAndSingleUpdate() {
        val meter = FrameMeter()
        meter.record(0)
        assertNull(meter.sample(1).p95Ms)
        meter.record(10_000_000)
        meter.record(100_000_000)
        val stats = meter.sample(100_000_001)
        assertEquals(50f, stats.meanMs!!)
        assertEquals(90f, stats.p95Ms!!)
    }
}
