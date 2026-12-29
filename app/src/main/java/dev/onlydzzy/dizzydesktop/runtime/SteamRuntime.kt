package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Limit software raster work in the Steam client, never in Proton games.
// Retain enough logical space for login and dialogs, including wide phones.
internal fun steamViewport(width: Int, height: Int, fast: Boolean): Pair<Int, Int> {
    if (!fast) return width to height
    // Bound the software render cost even on ultrawide monitors. Preserve the
    // aspect ratio, the minimum login area and small windows.
    val budgetScale = sqrt(1_250_000.0 / (width.toDouble() * height))
    val scale = maxOf(minOf(0.8, budgetScale), 960.0 / width, 540.0 / height).coerceAtMost(1.0)
    return (width * scale).roundToInt() to (height * scale).roundToInt()
}

internal class SteamLibraries(private val root: File, private val version: String) {
    private val marker = ".dizzy-packages"
    private fun missingFile(dir: File) = listOf(
        "usr/lib/i386-linux-gnu/ld-linux.so.2",
        "usr/lib/x86_64-linux-gnu/libc.so.6",
        "usr/lib/x86_64-linux-gnu/libX11.so.6",
        "usr/share/X11/xkb/rules/evdev",
    ).firstOrNull { File(dir, it).length() == 0L }

    fun rebuildReason(): String? {
        if (!root.isDirectory) return "Нет сохранённых библиотек"
        val stamp = File(root, marker)
        if (!stamp.isFile) return "Нет метки версии библиотек"
        if (stamp.length() != version.length.toLong() || stamp.readText() != version)
            return "Версия пакетов не совпадает"
        return missingFile(root)?.let { "Файл отсутствует или пуст · ${it.substringAfterLast('/')}" }
    }

    // Staging and destination are on the same filesystem. Only publish after extraction.
    fun publish(stage: File) {
        check(missingFile(stage) == null) { "Не все библиотеки Steam распакованы" }
        File(stage, marker).writeText(version)
        deleteTreeNoFollow(root)
        check(stage.renameTo(root)) { "Не удалось сохранить библиотеки Steam" }
    }
}
