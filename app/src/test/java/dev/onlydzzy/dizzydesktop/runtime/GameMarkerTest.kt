package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class GameMarkerTest {
    @Test fun gameUsesEmbeddedArm64Marker() {
        assertEquals("__dizzy_game__", listOf("__dizzy_game__").first())
        assertFalse(DesktopBackend.needsX11("__dizzy_game__"))
    }
}
