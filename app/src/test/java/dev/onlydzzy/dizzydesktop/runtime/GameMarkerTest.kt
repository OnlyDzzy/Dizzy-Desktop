package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class GameMarkerTest {
    @Test fun gameUsesMountedWaylandExecutable() {
        assertEquals(listOf("/tmp/dizzy-game"), DesktopBackend.gameArgs)
        assertFalse(DesktopBackend.needsX11(DesktopBackend.gameArgs.single()))
    }

    @Test fun x86GameUsesFexAndWayland() {
        val args = DesktopBackend.x86GameArgs
        assertEquals(listOf("/tmp/usr/bin/FEX", "/tmp/dizzy-game-x86"), args)
        assertTrue(DesktopBackend.isGame(args))
        assertTrue(DesktopBackend.isGame(DesktopBackend.gameArgs))
        assertFalse(DesktopBackend.isGame(null))
        assertFalse(DesktopBackend.isGame(listOf("/tmp/usr/bin/FEX")))
        assertFalse(DesktopBackend.needsX11(args.first()))
    }
}
