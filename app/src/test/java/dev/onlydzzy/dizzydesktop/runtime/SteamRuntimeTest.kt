package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamRuntimeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun speedModePreservesSmallWindowsAndCanBeDisabled() {
        assertEquals(1491 to 839, steamViewport(1920, 1080, true))
        assertEquals(1920 to 1080, steamViewport(1920, 1080, false))
        assertEquals(800 to 480, steamViewport(800, 480, true))
        assertEquals(1509 to 540, steamViewport(1674, 599, true))
    }

    @Test fun fastSteamLimitsWideAndHighDpiWindowsOnly() {
        assertEquals(1728 to 723, clientViewport(3440, 1440, true))
        assertEquals(3440 to 1440, clientViewport(3440, 1440, false))
        assertEquals(1491 to 839, clientViewport(3840, 2160, true))
        assertEquals(960 to 540, clientViewport(960, 540, true))
        assertEquals(1509 to 540, clientViewport(1674, 599, true))
    }

    @Test fun pageKeysAccumulateFractionsAndReverseImmediately() {
        val pages = SteamPageScroll()
        val keys = mutableListOf<Int>()
        repeat(4) { pages.send(0.25f, it * 40L, keys::add) }
        pages.send(0.8f, 160, keys::add)
        pages.send(-1f, 170, keys::add)
        pages.send(-0.75f, 180, keys::add)
        pages.send(-0.25f, 900, keys::add)
        assertEquals(listOf(109, 104), keys)
    }

    @Test fun pageKeysBoundBurstsAndDiscardFailedOrInvalidInput() {
        val pages = SteamPageScroll()
        val keys = mutableListOf<Int>()
        pages.send(Float.NaN, 1, keys::add)
        pages.send(Float.POSITIVE_INFINITY, 2, keys::add)
        pages.send(-2.5f, 3) { false }
        pages.send(-0.5f, 4, keys::add)
        pages.reset()
        pages.send(12f, 5, keys::add)
        assertEquals(listOf(109, 109, 109), keys)
    }

    @Test fun onlyReuseCompleteMatchingLibraries() {
        val root = File(tmp.root, "libraries")
        val cache = SteamLibraries(root, "first")
        val stage = tmp.newFolder("guest")
        assertEquals("Нет сохранённых библиотек", cache.rebuildReason())
        val files = listOf("usr/lib/i386-linux-gnu/ld-linux.so.2", "usr/lib/x86_64-linux-gnu/libc.so.6",
            "usr/lib/x86_64-linux-gnu/libX11.so.6", "usr/share/X11/xkb/rules/evdev")
        for (path in files) File(stage, path).apply { parentFile!!.mkdirs(); writeText("ok") }
        cache.publish(stage)
        assertNull(SteamLibraries(root, "first").rebuildReason())
        assertEquals("Версия пакетов не совпадает", SteamLibraries(root, "second").rebuildReason())
        assertTrue(runCatching { cache.publish(tmp.newFolder("partial")) }.isFailure)
        assertNull(SteamLibraries(root, "first").rebuildReason())
        File(root, files.first()).writeText("")
        assertEquals("Файл отсутствует или пуст · ld-linux.so.2", cache.rebuildReason())
        assertTrue(File(root, ".dizzy-packages").delete())
        assertEquals("Нет метки версии библиотек", cache.rebuildReason())
    }
}
