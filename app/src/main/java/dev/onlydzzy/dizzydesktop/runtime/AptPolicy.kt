package dev.onlydzzy.dizzydesktop.runtime

// packageCommand runs with LC_ALL=C. Resolve priorities through APT itself,
// including local pinning and backports already installed on the device.
internal object AptPolicy {
    private val header = Regex("""([a-z0-9][a-z0-9+.-]+)(?::(?:arm64|all))?:""")
    private val version = Regex("""[0-9][a-zA-Z0-9.+:~-]*""")

    fun candidates(output: String): Map<String, String?> = buildMap {
        var id: String? = null
        for (line in output.lineSequence()) {
            if (line.isEmpty()) continue
            if (!line.first().isWhitespace()) {
                id = header.matchEntire(line.trimEnd())?.groupValues?.get(1)
            } else if (line.trimStart().startsWith("Candidate:")) {
                val name = id ?: continue
                val value = line.substringAfter("Candidate:").trim()
                if (value == "(none)") put(name, null)
                else if (version.matches(value)) put(name, value)
                id = null
            }
        }
    }

    fun checkSelection(name: String, expected: String, candidate: String?, installed: String?) {
        check(candidate != null) { "APT не нашёл доступную версию $name. Обновите каталог." }
        check(candidate == expected) { "APT теперь предлагает $name $candidate. Обновите каталог и проверьте версию." }
        check(installed == null || DebianIndex.compare(candidate, installed) >= 0) {
            "Установлена более новая версия $name. Понижение отменено."
        }
    }

    private const val amount = """[0-9][0-9,]*(?:\.[0-9]+)?\s*[kMGTPE]?B"""
    private val download = Regex("""(?:Need to get |Download size:\s*)($amount)(?:/$amount)?(?: of archives\.?)?""")
    private val space = Regex("""(?:After this operation, |Space needed:\s*)(-?$amount)(?: of .*| / .*)?""")

    fun summary(plan: String): String {
        fun quantity(pattern: Regex) = plan.lineSequence().firstNotNullOfOrNull {
            pattern.matchEntire(it.trim())?.groupValues?.get(1)
        }
        val bytes = quantity(download)?.let { "Загрузка $it" } ?: "Загрузка — объём неизвестен"
        val disk = quantity(space)?.let { "На диске $it" } ?: "Место на диске — объём неизвестен"
        return "$bytes · $disk"
    }
}
