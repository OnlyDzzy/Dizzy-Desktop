package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class WevEventsTest {
    @Test fun countsPressAndPreservesLocationAcrossRelease() {
        val events = WevEvents()
        val prefix = "[13:      wl_pointer] "
        assertTrue(events.accept(prefix + "motion: time: 12; x, y: 811.000000, 339.996094")!!.contains("X 811   Y 339"))
        events.accept(prefix + "button: button: 272 (left), state: 1 (pressed)")
        assertEquals("Нажатий · 1   X 811   Y 339   Левая кнопка",
            events.accept(prefix + "button: button: 272 (left), state: 0 (released)"))
        assertNull(events.accept(prefix + "frame"))
        assertNull(events.accept("[11: wl_keyboard] key: (pressed)"))
    }

    @Test fun wevUsesGuestLoaderAndShellControls() {
        val args = DesktopBackend.wevArgs
        assertTrue(DesktopBackend.shellControls(args))
        assertFalse(DesktopBackend.isGame(args))
        assertEquals("/tmp/usr/bin/FEX", args.first())
        assertTrue(args[1].endsWith("ld-linux-x86-64.so.2"))
        assertTrue("/tmp/guest/usr/bin/wev" in args)
    }
}
