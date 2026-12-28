package dev.onlydzzy.dizzydesktop.runtime

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class WineSessionTest {
    @Test fun cleanupNeverFollowsWineDrives() {
        val root = Files.createTempDirectory("wine-test")
        try {
            val doc = Files.createFile(root.resolve("document.txt"))
            val session = Files.createDirectory(root.resolve("session"))
            val drives = Files.createDirectories(session.resolve("prefix/dosdevices"))
            Files.createSymbolicLink(drives.resolve("z:"), root)
            Files.createSymbolicLink(drives.resolve("c:"), session.resolve("missing"))
            deleteTreeNoFollow(session.toFile())
            assertFalse(Files.exists(session))
            assertTrue(Files.exists(doc))
        } finally {
            deleteTreeNoFollow(root.toFile())
        }
    }

    @Test fun onlyBundledGameMayRunFromWineSessionDirectory() {
        val args = DesktopBackend.orbitArgs
        assertEquals(DesktopBackend.wineArgs.take(2), args.take(2))
        assertTrue(DesktopBackend.isWine(args))
        assertFalse(DesktopBackend.isWine(args.take(2) + "/tmp/untrusted.exe"))
        assertFalse(DesktopBackend.isWine(args + "--extra"))
        assertFalse(DesktopBackend.isGame(args))
        assertFalse(DesktopBackend.needsX11(args.first()))
    }

    @Test fun notepadRunsThroughFexWithoutX11() {
        val args = DesktopBackend.wineArgs
        assertEquals(DesktopBackend.x86GameArgs.first(), args.first())
        assertEquals(listOf("/usr/lib/wine/wine64", "notepad.exe"), args.drop(1))
        assertFalse(DesktopBackend.needsX11(args.first()))
        assertFalse(DesktopBackend.isGame(args))
    }
}
