package dev.onlydzzy.dizzydesktop.ui

import dev.onlydzzy.dizzydesktop.runtime.DesktopBackend
import org.junit.Assert.*
import org.junit.Test

class DesktopLauncherTest {
    @Test fun dockAndCommandsKeepOrdinaryActions() {
        assertEquals(listOf("Files", "Firefox ESR", "Debian", "Устройство", "Steam", "Команды"),
            DesktopLauncher.dock.map { it.target })
        val commands = DesktopLauncher.choices(emptySet(), false, "")
        assertEquals(listOf("Запустить приложение", "Открыть файлы", "Настройки системы"), commands.map { it.label })
        assertEquals("Files", commands[1].target)
        assertEquals("Устройство", commands[2].target)
    }

    @Test fun diagnosticNamesCannotLeakThroughSearchOrDesktopEntries() {
        val reserved = DesktopLauncher.diagnostics.map { it.name }.toSet() +
            setOf("Steam ARM64", "Terminal", "Терминал")
        val apps = reserved + setOf("Firefox ESR", "Редактор", "VLC")
        val catalog = DesktopLauncher.choices(apps, true, "")
        assertEquals(listOf("Steam", "Firefox ESR", "Links", "Debian", "VLC", "Редактор"), catalog.map { it.label })
        for (inCatalog in listOf(false, true)) {
            for (query in listOf("wev", "терминал", "FEX", "Box64", "GPU test", "Wine", "Steam ARM64", "Star Catch")) {
                assertTrue(query, DesktopLauncher.choices(apps, inCatalog, query).isEmpty())
            }
            assertEquals("Редактор", DesktopLauncher.choices(apps, inCatalog, "  РеД  ").single().target)
        }
    }

    @Test fun diagnosticsUseTheExpectedClientsAndNeverRestoreAutomatically() {
        val clients = DesktopLauncher.diagnostics
        assertEquals(listOf(DesktopBackend.gameArgs, DesktopBackend.x86GameArgs, DesktopBackend.wevArgs,
            null, DesktopBackend.wineArgs, DesktopBackend.orbitArgs), clients.map { it.args })
        assertEquals(DesktopBackend.benchmarkName, clients.single { it.args == null }.name)
        assertFalse(clients.any { it.args == DesktopBackend.steamArm })
        for (app in clients) assertNull(DesktopLauncher.restoredName(app.name))
        assertNull(DesktopLauncher.restoredName("Steam ARM64"))
        assertEquals("Debian", DesktopLauncher.restoredName("Terminal"))
        assertEquals("Files", DesktopLauncher.restoredName("Files"))
        assertEquals("VLC", DesktopLauncher.restoredName("VLC"))
    }
}
