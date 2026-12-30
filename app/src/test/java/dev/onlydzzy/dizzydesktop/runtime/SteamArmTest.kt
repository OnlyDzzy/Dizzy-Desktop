package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamArmTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun onlyFourKiBPagesAllowArmBootstrap() {
        assertNull(steamArmStartupError(4096) { false })
        val incompatible = checkNotNull(steamArmStartupError(16384) { error("Unexpected probe") })
        assertTrue("16384" in incompatible && "Steam Linux" in incompatible)
        assertNotNull(steamArmStartupError(-1) { error("Unexpected probe") })
    }

    @Test fun missingNamespaceSupportBlocksArm() {
        for (entry in listOf("uid_map", "ns/user", "ns/pid")) {
            val reason = checkNotNull(steamArmStartupError(4096) { it == entry })
            assertTrue("CEF" in reason && "Steam Linux" in reason)
        }
    }

    @Test fun armIsIndependentOfFex() {
        assertTrue(DesktopBackend.isSteam(DesktopBackend.steamArm))
        assertTrue(DesktopBackend.shellControls(DesktopBackend.steamArm))
        assertTrue(DesktopBackend.isSteam(DesktopBackend.steamLinux))
        assertFalse(DesktopBackend.isSteam(DesktopBackend.protonRunner))
        assertFalse(DesktopBackend.steamArm.any { "FEX" in it })
    }

    @Test fun pinnedPackagesAreComplete() {
        val manifest = File("src/main/assets/steam-arm64.manifest").readText()
        val files = steamArmArchives(manifest)
        assertEquals(210634567L, files.sumOf { it.size })
        assertTrue(files.any { it.name.startsWith("bins_linuxarm64_") })
        assertTrue(runCatching { steamArmArchives(manifest.replaceFirst(".zip.", "/../")) }.isFailure)
    }

    @Test fun extractPrefixedZipWithValveSeparators() = runBlocking {
        val zip = folder.newFile()
        zip.outputStream().use { out ->
            out.write(ByteArray(20))
            ZipOutputStream(out).use {
                it.putNextEntry(ZipEntry("steamrtarm64\\steam"))
                it.write("example".toByteArray())
                it.closeEntry()
            }
        }
        extractArmArchive(zip, folder.root)
        val client = File(folder.root, "steamrtarm64/steam")
        assertEquals("example", client.readText())
        assertTrue(client.canExecute())
    }

    @Test fun refuseArchiveEscapes() {
        for (entry in listOf("/tmp/steam","..\\test","bin/../../test","bin//file","./client"))
            assertTrue(runCatching { armEntry(entry) }.isFailure)
    }

    @Test fun existingClientIsReusedAndProfileIsPreserved() = runBlocking {
        val root = File(folder.root, ".local/share/Steam")
        val client = root.resolve("steamrtarm64/steam")
        client.parentFile!!.mkdirs()
        client.writeText("client")
        client.setExecutable(true)
        folder.root.resolve("runtime-1/arm-libs").apply { mkdirs() }.resolve("libgtk-x11-2.0.so.0").writeText("lib")
        val userdata = root.resolve("userdata").apply { writeText("keep") }
        installSteamArm(folder.root, "") { fail("Unexpected download") }
        assertEquals("keep", userdata.readText())
    }

    @Test fun onlyHelperOrGpuProcessCountsAsKgsl() {
        val proc = folder.newFolder()
        val marker = folder.newFile().apply { writeText("100\n") }
        val parent = proc.resolve("100").apply { mkdir() }
        parent.resolve("cmdline").writeText("./steamwebhelper\u0000")
        parent.resolve("task/107").apply { mkdirs() }.resolve("children").writeText("200 ")
        val child = proc.resolve("200").apply { mkdir() }
        val cmd = child.resolve("cmdline")
        cmd.writeText("/proc/self/exe\u0000--type=renderer\u0000")
        val fd = child.resolve("fd").apply { mkdir() }.resolve("5")
        java.nio.file.Files.createSymbolicLink(fd.toPath(), java.nio.file.Paths.get("/dev/kgsl-3d0"))
        assertFalse(armHelperHasKgsl(marker, proc))
        cmd.writeText("/proc/self/exe\u0000--type=gpu-process\u0000")
        assertTrue(armHelperHasKgsl(marker, proc))
        cmd.writeText("/home/dizzy/steamwebhelper\u0000--type=zygote\u0000")
        assertFalse(armHelperHasKgsl(marker, proc))
        child.resolve("task/220").apply { mkdirs() }.resolve("comm").writeText("GpuWatchdog\n")
        assertTrue(armHelperHasKgsl(marker, proc))
        parent.resolve("cmdline").writeText("steam\u0000")
        assertFalse(armHelperHasKgsl(marker, proc))
    }
}
