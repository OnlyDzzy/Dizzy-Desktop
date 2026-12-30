package dev.onlydzzy.dizzydesktop.runtime

import java.io.*
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileExtrasTest {
    @get:Rule val temp = TemporaryFolder()
    private val phone = ScreenOptions(true, false, false, true, 2, 100, 125)
    private val extras = ProfileExtras(phone, phone.copy(space = 3), listOf("galculator"))
    private val password = "test password".toCharArray()

    @Test fun v2TransfersGameSavesToANewProfileButLeavesExternalGameDataAlone() {
        val source = temp.newFolder("source")
        val target = temp.newFolder("target")
        val home = "files/linux/profile/home/dizzy"
        fun archive(root: File) = ProfileArchive(root.resolve(home), root.resolve("no_backup/firefox"))
        fun File.put(path: String, data: String) = resolve(path).apply {
            parentFile!!.mkdirs()
            writeText(data)
        }
        val included = listOf(
            "$home/.dizzy-profile", "$home/Games/Игра/saves/slot 1.sav", "$home/.local/share/game/save",
            "$home/.local/share/Steam/userdata/1/2/remote/save", "no_backup/firefox/phone/prefs.js",
            "no_backup/firefox/monitor/prefs.js"
        )
        val external = listOf(
            "files/linux/wine-prefix/user.reg", "files/linux/wine-games-v2/drive_c/game/save",
            "files/linux/proton/game/pfx/drive_c/game/save", "no_backup/steam-arm64/save"
        )
        included.forEach { source.put(it, "source $it") }
        external.forEach { source.put(it, "outside") }
        source.put("$home/.cache/game/save", "cache")
        Files.createSymbolicLink(source.resolve("$home/Games/link").toPath(), source.resolve(external[1]).toPath())
        val out = ByteArrayOutputStream()
        assertEquals(included.size, archive(source).write(out, password, extras) {})
        val bytes = out.toByteArray()
        // DebianRuntimeManager prepares a fresh home before opening the archive.
        target.put("$home/.dizzy-profile", "fresh")
        val destination = archive(target)
        assertEquals(included.size, destination.restore(bytes.inputStream(), password) {})
        included.forEach { assertEquals("source $it", target.resolve(it).readText()) }
        external.forEach { assertFalse(target.resolve(it).exists()) }
        assertFalse(target.resolve("$home/.cache").exists())
        assertFalse(Files.isSymbolicLink(target.resolve("$home/Games/link").toPath()))
        assertEquals(extras, destination.pendingSettings())

        external.forEach { target.put(it, "local") }
        val newer = target.put("$home/Games/new.sav", "newer")
        destination.restore(bytes.inputStream(), password) {}
        assertFalse(newer.exists())
        external.forEach { assertEquals("local", target.resolve(it).readText()) }
    }

    @Test fun onlySuccessfulRestoresInvalidateSteamToolsForBothArchiveVersions() {
        val home = temp.newFolder("dizzy")
        home.resolve(".dizzy-profile").writeText("marker")
        val archive = ProfileArchive(home)
        val base = home.resolve(".local/share/Steam/ubuntu12_32")
        val stamp = base.resolve("steam-runtime/.dizzy-tools")
        val tar = base.resolve("steam-runtime.tar.xz")
        val checksum = base.resolve("steam-runtime.tar.xz.checksum")
        stamp.parentFile!!.mkdirs()
        tar.writeText("local archive")
        checksum.writeText("version")
        home.resolve(".dizzy-tools").writeText("unrelated")
        for (metadata in listOf(null, extras)) {
            stamp.writeText("version")
            val out = ByteArrayOutputStream()
            archive.write(out, password, metadata) {}
            val bytes = out.toByteArray()
            assertEquals("version", stamp.readText())
            assertTrue(runCatching {
                archive.restore(bytes.copyOf(bytes.size - 1).inputStream(), password) {}
            }.isFailure)
            assertEquals("version", stamp.readText())
            archive.restore(bytes.inputStream(), password) {}
            assertFalse(stamp.exists())
            assertEquals("version", checksum.readText())
            assertEquals("local archive", tar.readText())
            assertEquals("unrelated", home.resolve(".dizzy-tools").readText())
        }
    }

    @Test fun restoreBothProfilesAndLegacy() {
        val home = temp.newFolder("home")
        File(home, ".dizzy-profile").writeText("marker")
        val firefox = temp.newFolder("firefox")
        val archive = ProfileArchive(home, firefox)
        for (screen in listOf("phone", "monitor")) {
            File(firefox, "$screen/cache2").mkdirs()
            File(firefox, "$screen/prefs.js").writeText(screen)
            File(firefox, "$screen/.parentlock").createNewFile()
        }
        val out = ByteArrayOutputStream()
        archive.write(out, password, extras) {}
        val prefs = File(firefox, "phone/prefs.js")
        prefs.writeText("modified")
        val broken = out.toByteArray().dropLast(1).toByteArray()
        assertTrue(runCatching { archive.restore(broken.inputStream(), password) {} }.isFailure)
        assertEquals("modified", prefs.readText())
        archive.restore(out.toByteArray().inputStream(), password) {}
        assertEquals(extras, archive.pendingSettings())
        archive.settingsApplied()
        assertNull(archive.pendingSettings())
        for (screen in listOf("phone", "monitor")) {
            assertEquals(screen, File(firefox, "$screen/prefs.js").readText())
            assertEquals(listOf("prefs.js"), File(firefox, screen).list()!!.toList())
        }
        out.reset()
        archive.write(out, password) {}
        prefs.writeText("keep")
        archive.restore(out.toByteArray().inputStream(), password) {}
        assertEquals("keep", prefs.readText())
    }

    @Test fun interruptedRestoreRollsBackBothDirectories() {
        val home = temp.newFolder("home")
        val firefox = temp.newFolder("firefox")
        for (index in 0..1) File(temp.newFolder(".dizzy-old-$index"), "old").createNewFile()
        temp.newFile(".dizzy-restoring")
        ProfileArchive(home, firefox).recover()
        assertTrue(File(home, "old").exists() && File(firefox, "old").exists())
    }

    @Test fun rejectsInvalidMetadata() {
        for (id in listOf("--help", "x-", "a/b", "pkg;cmd")) {
            assertTrue(runCatching { ProfileExtras.parse(extras.copy(packages = listOf(id)).encode()) }.isFailure)
        }
        assertTrue(runCatching { ProfileExtras.parse(extras.copy(phone = phone.copy(scale = 0)).encode()) }.isFailure)
    }
}
