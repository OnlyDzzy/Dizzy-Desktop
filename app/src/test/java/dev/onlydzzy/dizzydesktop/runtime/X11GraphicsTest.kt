package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class X11GraphicsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val reports = mutableListOf<String>()
    private fun session(steam: Boolean = true) = X11Graphics(tmp.root, steam, "Turnip") { reports += it }

    @Test fun failedProbeNeverReportsTurnipOrEchoesLogText() {
        val probe = session()
        tmp.newFile("gpu-window-failed").writeText("secret")
        probe.check(0, false)
        tmp.newFile("gpu-window-ok")
        probe.check(500, false)
        assertEquals(listOf("CPU · ошибка проверки X11"), reports)
        assertFalse(probe.helperUsingGpu())
    }

    @Test fun timeoutAndEglErrorsAreDistinguishable() {
        val status = tmp.newFile("gpu-window-failed")
        for ((code, hint) in listOf(124 to "время", 41 to "EGL", 47 to "кадр", 25 to "устройство")) {
            status.writeText("$code\n")
            session(false).check(0, false)
            assertTrue(reports.last().startsWith("CPU"))
            assertTrue(hint in reports.last())
        }
    }

    @Test fun steamWaitsForHelperAndRecognizesCpuFallbackInSameSession() {
        val probe = session()
        probe.check(0, false)
        assertTrue(reports.isEmpty())
        tmp.newFile("gpu-window-ok")
        probe.check(500, false)
        assertEquals(1, reports.size)
        assertFalse(probe.helperUsingGpu())
        tmp.newFile("gpu-helper").writeText("42")
        probe.check(1000, false)
        assertTrue(probe.helperUsingGpu())
        assertTrue("запрошен" in reports.last())
        tmp.newFile("gpu-helper-cpu")
        assertFalse(probe.helperUsingGpu())
        probe.check(1001, true)
        probe.check(2000, true)
        assertEquals(3, reports.size)
        assertTrue(reports.last().startsWith("CPU"))
    }

    @Test fun arm64OnlyReportsItsOwnWindowTestOnce() {
        val probe = session(false)
        tmp.newFile("gpu-window-ok")
        tmp.newFile("gpu-helper")
        probe.check(0, false)
        probe.check(5000, false)
        assertTrue("Zink" in reports.single())
        assertFalse(probe.helperUsingGpu())
    }

    @Test fun requiresThunksTurnipAndKgslInOneProcessInThisHelperTree() {
        val marker = tmp.newFile("gpu-helper").apply { writeText("42\n") }
        val proc = tmp.newFolder("proc")
        fun process(id: Int, parent: Int) = proc.resolve("$id").apply {
            resolve("fd").mkdirs()
            resolve("status").writeText("PPid:\t$parent\n")
        }
        val thunks = "/fex/libvulkan-host.so\n/fex/libvulkan-guest.so\n"
        val driver = "/gpu/libvulkan_freedreno.so\n"
        val helper = process(42, 10)
        val child = process(43, 42)
        val other = process(44, 10)
        fun kgsl(dir: File) = java.nio.file.Files.createSymbolicLink(dir.resolve("fd/3").toPath(),
            File("/dev/kgsl-3d0").toPath())
        fun loaded() = steamVulkanLoaded(marker, false, proc) { true }
        kgsl(other)
        other.resolve("maps").writeText(thunks + driver)
        child.resolve("maps").writeText(thunks + driver)
        assertFalse(loaded())
        kgsl(helper)
        helper.resolve("maps").writeText(thunks)
        assertFalse(loaded())
        kgsl(child)
        assertFalse(steamVulkanLoaded(marker, false, proc) { it != child })
        assertTrue(loaded())
        child.resolve("maps").writeText(thunks + "/gpu/libvulkan_lvp.so\n")
        assertFalse(loaded())
        assertTrue(steamVulkanLoaded(marker, true, proc) { true })
    }

    @Test fun driverStatusIsInvalidatedWhenHelperRestarts() {
        val probe = X11Graphics(tmp.root, true, "Turnip", { true }) { reports += it }
        tmp.newFile("gpu-window-ok")
        val helper = tmp.newFile("gpu-helper").apply { writeText("42") }
        probe.check(0, false)
        assertTrue("запрошен" in reports.last())
        probe.check(5000, false)
        assertTrue("KGSL" in reports.last())
        helper.writeText("43")
        probe.check(10000, false)
        assertTrue("запрошен" in reports.last())
    }

    @Test fun launchScriptScopesVulkanAndKeepsArgumentsAndFallback() {
        // Use the real dash-compatible scripts with a private /tmp and a fake FEX.
        val assets = File("src/main/assets")
        for (name in listOf("gpu-x11.sh", "steam-x64-helper.sh")) {
            tmp.newFile(name).writeText(assets.resolve(name).readText().replace("/tmp/", "./"))
        }
        tmp.newFolder("usr", "bin")
        val fex = tmp.newFile("usr/bin/FEX")
        fex.writeText("""#!/bin/sh
            |printf '%s\n' "${'$'}{VK_DRIVER_FILES:-cpu}" "${'$'}{FEX_ENV}" "${'$'}@"
        """.trimMargin())
        assertTrue(fex.setExecutable(true))
        fun launch(abi: String): List<String> {
            val process = ProcessBuilder("/bin/sh", "steam-x64-helper.sh", "steamwebhelper",
                "--disable-gpu-compositing", "--use-angle=old", "--profile=a b", "--no-proxy-server")
                .directory(tmp.root).redirectErrorStream(true).apply {
                    environment().remove("VK_DRIVER_FILES")
                    environment()["DIZZY_X11_ABI"] = abi
                    environment()["DIZZY_X11_DRIVER"] = "turnip"
                    environment()["FEX_ENV"] = "LD_PRELOAD=threads.so"
                }.start()
            val result = process.inputStream.bufferedReader().use { it.readLines() }
            assertEquals(result.toString(), 0, process.waitFor())
            assertEquals("LD_PRELOAD=threads.so", result[1])
            assertEquals("steamwebhelper", result[2])
            assertTrue(result.containsAll(listOf("--profile=a b", "--no-proxy-server")))
            return result
        }
        val cpu = launch("x64")
        assertEquals("cpu", cpu.first())
        assertTrue("--disable-gpu" in cpu)
        tmp.newFile("gpu-window-ok")
        assertEquals(cpu, launch(""))
        repeat(2) {
            val gpu = launch("x64")
            assertTrue(gpu.first().endsWith("freedreno_icd.aarch64.json"))
            assertTrue("--use-angle=vulkan" in gpu)
            assertFalse("--use-angle=old" in gpu || "--disable-gpu-compositing" in gpu)
        }
        repeat(2) { assertEquals(cpu, launch("x64")) }
        assertTrue(tmp.root.resolve("gpu-helper-cpu").isFile)
    }
}
