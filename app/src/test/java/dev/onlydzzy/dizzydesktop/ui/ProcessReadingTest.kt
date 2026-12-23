package dev.onlydzzy.dizzydesktop.ui

import org.junit.Assert.*
import org.junit.Test

class ProcessReadingTest {
    @Test fun parsesBothTimesAndPageSize() {
        val stat = "5 (name ) with spaces) S " + (4..24).joinToString(" ")
        assertEquals(ProcessReading(5,22,29,393216,null), processReading(5,stat,16384,null))
        assertNull(processReading(5,"5 (gone)",4096,null))
    }

    @Test fun exitedAndReusedProcessesDoNotCorruptLiveDeltas() {
        val a = ProcessReading(5,22,100,0,null)
        val b = a.copy(pid=6)
        val c = a.copy(pid=7)
        val old = listOf(a,b,c,a.copy(pid=8,ticks=9999))
        val now = listOf(a.copy(ticks=200),b.copy(ticks=250),c.copy(start=55,ticks=999))
        assertEquals(0.25f,processUsage(old,now,2000,250,2))
        assertNull(processUsage(emptyList(),now,2000,250,2))
    }
}
