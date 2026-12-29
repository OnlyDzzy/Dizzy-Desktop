package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamRuntimeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun speedModePreservesSmallWindowsAndCanBeDisabled() {
        assertEquals(1536 to 864, steamViewport(1920, 1080, true))
        assertEquals(1920 to 1080, steamViewport(1920, 1080, false))
        assertEquals(800 to 480, steamViewport(800, 480, true))
        assertEquals(1509 to 540, steamViewport(1674, 599, true))
    }

    @Test fun onlyReuseCompleteMatchingLibraries() {
        val root = File(tmp.root, "libraries")
        val cache = SteamLibraries(root, "first")
        val stage = tmp.newFolder("guest")
        assertFalse(cache.ready())
        val files = listOf("usr/lib/i386-linux-gnu/ld-linux.so.2", "usr/lib/x86_64-linux-gnu/libc.so.6",
            "usr/lib/x86_64-linux-gnu/libX11.so.6", "usr/share/X11/xkb/rules/evdev")
        for (path in files) File(stage, path).apply { parentFile!!.mkdirs(); writeText("ok") }
        cache.publish(stage)
        assertTrue(cache.ready())
        assertFalse(SteamLibraries(root, "second").ready())
        assertTrue(runCatching { cache.publish(tmp.newFolder("partial")) }.isFailure)
        assertTrue(cache.ready())
        File(root, files.first()).writeText("")
        assertFalse(cache.ready())
    }
}
