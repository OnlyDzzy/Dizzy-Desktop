package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

internal data class SteamProgress(
    val label: String,
    val percent: Int? = null,
    val amount: String? = null,
    val nativeWindow: Boolean = false,
)

/** Starts with WebHelper, independently of downloads and Valve's file check. */
internal class SteamWindowStartup(private val arm: Boolean) {
    enum class State { WAITING, READY, RETRY_CPU, TIMED_OUT }

    private var startedAt: Long? = null
    private var contentSince: Long? = null

    fun observe(now: Long, sandboxReady: Boolean, hasContent: Boolean, usingGpu: Boolean): State {
        val elapsed = now - (startedAt ?: now.also { startedAt = it })
        if (!sandboxReady) {
            // ArmSandboxGuard owns its own timeout. Never retry a sandbox failure as a GPU failure.
            contentSince = null
            return State.WAITING
        }
        // A short-lived dialog can precede a blank root while the helper restarts.
        contentSince = if (hasContent) contentSince ?: now else null
        if (elapsed >= 10_000 && contentSince?.let { now - it >= 1_000 } == true) return State.READY
        if (elapsed < (if (arm) 90_000 else 180_000)) return State.WAITING
        return if (arm && usingGpu) State.RETRY_CPU else State.TIMED_OUT
    }
}

internal class SteamPackageProgress(private val total: Int, private val reason: String, private val report: (SteamProgress) -> Unit) {
    private var verified = 0

    // Downloads finish concurrently. Keep the counter and delivery in the same order.
    @Synchronized fun verifiedPackage() {
        report(stage("Проверяем пакеты Steam", ++verified))
    }

    fun extractedPackages(count: Int) {
        report(stage("Распаковываем библиотеки Steam", count))
    }

    private fun stage(label: String, count: Int) =
        SteamProgress("$label\n$reason", count * 100 / total, "Пакеты · $count из $total")
}

/** One reader per PRoot session. Both the installer and the installed client use app.log. */
internal class SteamUpdater {
    private val sample = Regex("""Downloading update \(([\d,]+) of ([\d,]+) KB\)""", RegexOption.IGNORE_CASE)
    private val percent = Regex("""Set percent complete:\s*(-?\d+)""")
    private var offset = 0L
    private var remainder = ""
    private var graphical = false
    private var shown = false
    private var progress = SteamProgress("Загружаем Steam с серверов Valve")

    fun read(directory: File, stage: String?): SteamProgress {
        if (stage != "download" && stage != "client") return SteamProgress(when (stage) {
            "unpack" -> "Распаковываем Steam Runtime"
            "browser" -> "Открываем интерфейс Steam"
            else -> "Запускаем XWayland"
        })
        if (stage == "client" && offset == 0L) progress = SteamProgress("Проверяем файлы Steam")
        val log = File(directory, "app.log")
        if (log.isFile) RandomAccessFile(log, "r").use { file ->
            val length = file.length()
            if (length < offset) {
                offset = 0
                remainder = ""
                shown = false
                graphical = false
                progress = SteamProgress("Проверяем файлы Steam")
            }
            if (length > offset) {
                file.seek(offset)
                val bytes = ByteArray(minOf(65536L, length - offset).toInt())
                val count = file.read(bytes)
                if (count > 0) {
                    offset += count
                    val lines = (remainder + bytes.decodeToString(endIndex = count)).lines()
                    remainder = lines.last().takeLast(512)
                    lines.dropLast(1).forEach(::accept)
                }
            }
        }
        return progress.copy(nativeWindow = graphical && shown)
    }

    private fun accept(line: String) {
        when {
            "Using update UI:" in line -> graphical = listOf("xwin", "glx", "sdl").any { "Using update UI: $it" in line }
            "Show window" in line -> shown = true
            "Destroy window" in line || "Hide window" in line -> shown = false
            "Update complete" in line -> {
                shown = false
                progress = SteamProgress("Запускаем Steam")
            }
            "Extracting package" in line -> phase("Распаковываем обновление Steam")
            "Installing update" in line -> phase("Устанавливаем обновление Steam")
            "Verifying installation" in line -> phase("Проверяем файлы Steam")
            "Checking for available updates" in line -> phase("Проверяем обновления Steam")
            "Downloading update" in line -> {
                phase("Загружаем обновление Steam")
                val match = sample.find(line) ?: return
                val done = match.groupValues[1].replace(",", "").toLongOrNull() ?: return
                val total = match.groupValues[2].replace(",", "").toLongOrNull() ?: return
                if (done !in 0..total || total == 0L) return
                progress = progress.copy(
                    percent = (100.0 * done / total).toInt(),
                    amount = String.format(Locale.forLanguageTag("ru"), "%.1f из %.1f МиБ", done / 1024.0, total / 1024.0),
                )
            }
            "Set percent complete:" in line -> {
                val value = percent.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return
                if (progress.amount == null) progress = progress.copy(percent = value.takeIf { it in 0..100 })
            }
        }
    }

    private fun phase(label: String) {
        if (progress.label != label) progress = SteamProgress(label)
    }
}
