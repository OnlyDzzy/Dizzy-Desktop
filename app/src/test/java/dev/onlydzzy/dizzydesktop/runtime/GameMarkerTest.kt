package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class GameMarkerTest {
    @Test fun gameUsesMountedWaylandExecutable() {
        assertEquals(listOf("/tmp/dizzy-game"), DesktopBackend.gameArgs)
        assertFalse(DesktopBackend.needsX11(DesktopBackend.gameArgs.single()))
    }
}
