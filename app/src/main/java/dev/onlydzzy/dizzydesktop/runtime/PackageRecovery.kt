package dev.onlydzzy.dizzydesktop.runtime

import java.io.Reader

internal data class PackageHealth(val pending: List<String>, val audit: String) {
    val healthy get() = pending.isEmpty() && audit.isBlank()
}

internal object PackageRecovery {
    private val unfinished = setOf("unpacked", "half-configured", "triggers-awaited", "triggers-pending")

    fun pending(status: Reader): List<String> {
        val packages = mutableListOf<String>()
        var name = ""
        var count = 0
        status.forEachLine { line ->
            when {
                line.isBlank() -> name = ""
                line.startsWith("Package: ") -> name = line.substringAfter(": ").trim()
                line.startsWith("Status: ") -> {
                    check(DebianIndex.valid(name)) { "Не удалось прочитать базу пакетов Debian" }
                    count++
                    if (line.substringAfterLast(' ') in unfinished) packages.add(name)
                }
            }
        }
        check(count > 0) { "База пакетов Debian пуста" }
        return packages.sorted()
    }
}
