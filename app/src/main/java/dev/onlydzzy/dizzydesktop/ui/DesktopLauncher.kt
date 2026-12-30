package dev.onlydzzy.dizzydesktop.ui

import dev.onlydzzy.dizzydesktop.runtime.DesktopBackend

internal data class Shortcut(val label: String, val target: String = label, val icon: Int = 5)
internal data class DiagnosticApp(val name: String, val args: List<String>?)

internal object DesktopLauncher {
    val dock = listOf(
        Shortcut("Файлы", "Files", 1),
        Shortcut("Firefox ESR", icon = 2),
        Shortcut("Debian", icon = 3),
        Shortcut("Настройки системы", "Устройство", 4),
        Shortcut("Steam", icon = 11),
        Shortcut("Команды")
    )
    val catalog = Shortcut("Запустить приложение")
    private val commands = listOf(
        catalog,
        Shortcut("Открыть файлы", "Files", 1),
        Shortcut("Настройки системы", "Устройство", 4)
    )
    private val builtIns = listOf("Steam", "Firefox ESR", "Links", "Debian")
    val diagnostics = listOf(
        DiagnosticApp("Dizzy GPU Test Game", DesktopBackend.gameArgs),
        DiagnosticApp("Dizzy x86-64 · FEX", DesktopBackend.x86GameArgs),
        DiagnosticApp(DesktopBackend.wevName, DesktopBackend.wevArgs),
        DiagnosticApp(DesktopBackend.benchmarkName, null),
        DiagnosticApp(DesktopBackend.wineName, DesktopBackend.wineArgs),
        DiagnosticApp(DesktopBackend.orbitName, DesktopBackend.orbitArgs)
    )
    // ARM64 requires a separate compatibility check and confirmation.
    const val steamArmName = "Steam ARM64"
    private val reserved = diagnostics.map { it.name }.toSet() +
        setOf(steamArmName, "Terminal", "Терминал", "Команды", "Files", "Устройство")

    fun choices(apps: Set<String>, inCatalog: Boolean, query: String): List<Shortcut> {
        val filter = query.trim()
        if (!inCatalog && filter.isEmpty()) return commands
        val names = (builtIns + apps.filterNot { it in reserved }.sorted()).distinct()
        val entries = names.map { Shortcut(it) }
        return (if (inCatalog) entries else commands + entries)
            .filter { it.label.contains(filter, ignoreCase = true) }
    }

    fun restoredName(name: String): String? = when (name) {
        "Terminal" -> "Debian" // Saved by older builds for the same Debian panel.
        "Files", "Устройство" -> name
        in reserved -> null
        else -> name
    }
}
