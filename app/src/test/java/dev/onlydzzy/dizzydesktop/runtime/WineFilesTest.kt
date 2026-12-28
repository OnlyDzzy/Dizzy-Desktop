package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class WineFilesTest {
    private fun temp(block: (File) -> Unit) {
        val root = Files.createTempDirectory("winefiles").toFile()
        try { block(root) } finally { deleteTreeNoFollow(root) }
    }

    private fun exe(machine: Int = 0x8664, flags: Int = 2) =
        ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0, 0x5a4d)
            putInt(60, 128)
            putInt(128, 0x4550)
            putShort(132, machine.toShort())
            putShort(148, 112)
            putShort(150, flags.toShort())
            putShort(152, 0x20b)
        }.array()

    @Test fun supportsWindowsInstallersAndGameDrive() = temp { root ->
        val storage = ProfileStorage(root)
        storage.games()
        val parts = listOf("Games", "Installers")
        val bytes = exe(0x14c)
        bytes[153] = 1
        storage.save(parts, "setup.exe", bytes.inputStream()) {}
        storage.games()
        assertTrue(storage.windows32(parts, "setup.exe"))
        assertEquals("/home/dizzy/Games/Installers/setup.exe", storage.wineCommand(parts, "setup.exe").last())
        val prefix = File(root, "prefix").apply { mkdir() }
        repeat(2) { linkGames(prefix) }
        val link = File(prefix, "dosdevices/g:").toPath()
        assertEquals("/home/dizzy/Games", Files.readSymbolicLink(link).toString())
        Files.delete(link)
        Files.createSymbolicLink(link, root.toPath())
        assertThrows(IllegalStateException::class.java) { linkGames(prefix) }
    }

    @Test fun protonIsSeparateFromInstallers() = temp { root ->
        val parts = listOf("Games", "Game 1")
        val dir = File(root, parts.joinToString("/")).apply { mkdirs() }
        File(dir, "Start & Play.exe").writeBytes(exe())
        assertThrows(IllegalStateException::class.java) { protonCommand(root, parts, "Start & Play.exe") }
        val tool = File(root, ".local/share/Steam/steamapps/common/Proton 10")
        File(tool, "files/bin").mkdirs()
        File(tool, "proton").writeText("test")
        val argv = protonCommand(root, parts, "Start & Play.exe")
        assertTrue(DesktopBackend.isProton(argv))
        assertFalse(DesktopBackend.isWine(argv))
        assertEquals("/home/dizzy/Games/Game 1/Start & Play.exe", argv.last())
        assertThrows(IllegalArgumentException::class.java) { protonCommand(root, listOf("Games", "Installers"), "setup.exe") }
        assertFalse(DesktopBackend.isProton(DesktopBackend.steamLinux))
    }

    @Test fun executableUsesOneArgument() = temp { root ->
        val dir = File(root, "Мои программы").apply { mkdir() }
        val name = "Test & calc.ExE"
        File(dir, name).writeBytes(exe())
        val args = ProfileStorage(root).wineCommand(listOf(dir.name), name)
        assertTrue(DesktopBackend.isWine(args))
        assertEquals(3, args.size)
        assertEquals("/home/dizzy/Мои программы/Test & calc.ExE", args.last())
    }

    @Test fun rejectInvalidExecutables() = temp { root ->
        val storage = ProfileStorage(root)
        for (bytes in listOf(exe(0x14c), exe(0xaa64), exe(flags = 0x2002), ByteArray(12), exe().copyOf(150))) {
            File(root, "test.exe").writeBytes(bytes)
            assertThrows(IllegalArgumentException::class.java) { storage.wineCommand(emptyList(), "test.exe") }
        }
        assertThrows(IllegalArgumentException::class.java) { storage.wineCommand(listOf(".."), "test.exe") }
    }

    @Test fun repeatedSetupPreservesRegistryAndDrive() = temp { root ->
        val prefix = File(root, "prefix")
        val dll = File(root, "zlib1.dll").apply { writeText("original") }
        prepareWinePrefix(prefix, dll)
        val reg = File(prefix, "user.reg").apply { writeText("settings") }
        val doc = File(prefix, "drive_c/doc.txt").apply { writeText("document") }
        dll.writeText("replacement")
        prepareWinePrefix(prefix, dll)
        assertEquals("settings", reg.readText())
        assertEquals("document", doc.readText())
        assertEquals("original", File(prefix, "drive_c/windows/system32/zlib1.dll").readText())
    }
}
