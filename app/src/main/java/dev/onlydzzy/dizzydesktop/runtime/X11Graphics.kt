package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.delay

/** All markers belong to one temporary X display. Never reuse a previous probe. */
internal class X11Graphics(
    private val directory: File,
    private val steam: Boolean,
    private val driver: String,
    private val driverLoaded: (File) -> Boolean = { false },
    private val report: (String) -> Unit,
) {
    private var nextCheck = 0L
    private var checked = false
    private var helperPid: Int? = null
    private var driverChecks = 0
    private val helper = directory.resolve("gpu-helper")
    private val fallback = directory.resolve("gpu-helper-cpu")

    fun helperUsingGpu() = steam && directory.resolve("gpu-window-ok").isFile && helper.isFile && !fallback.isFile

    // Keep /proc sampling off the presentation and input loop.
    suspend fun monitor(client: Process) {
        while (nextCheck != Long.MAX_VALUE) {
            val exited = !client.isAlive
            check(android.os.SystemClock.elapsedRealtime(), exited)
            if (exited || nextCheck == Long.MAX_VALUE) return
            delay(if (helperPid == null) 500L else 5_000L)
        }
    }

    fun check(now: Long, exited: Boolean) {
        if (nextCheck == Long.MAX_VALUE || (!exited && now < nextCheck)) return
        nextCheck = now + if (helperPid != null) 5_000 else 500
        if (!checked) {
            val failure = directory.resolve("gpu-window-failed")
            if (failure.isFile) {
                val code = failure.readMarker()
                val reason = when (code) {
                    124, 137 -> "истекло время проверки"
                    25 -> "несовместимое устройство Vulkan"
                    30, 47 -> "не удалось вывести кадр"
                    in 40..46 -> "ошибка EGL или Zink"
                    else -> "ошибка проверки X11"
                }
                finish("CPU · $reason" + (code?.let { " ($it)" } ?: ""))
                return
            }
            if (!directory.resolve("gpu-window-ok").isFile) {
                if (exited) finish("Проверка X11 прервана")
                return
            }
            checked = true
            if (!steam) {
                finish("$driver · тест Vulkan и Zink в X11 пройден")
                return
            }
            report("$driver · тест Vulkan через FEX пройден")
        }
        if (fallback.isFile) {
            finish("CPU · повторные запуски WebHelper")
        } else if (helper.isFile) {
            val pid = helper.readMarker() ?: return
            if (helperPid != pid) {
                helperPid = pid
                driverChecks = 10
                report("$driver · тест X11 пройден. Для WebHelper запрошен Vulkan")
            } else if (driverChecks > 0) {
                driverChecks--
                if (driverLoaded(helper) && helper.readMarker() == pid && !fallback.isFile) {
                    driverChecks = 0
                    report(if (driver == "Turnip") "WebHelper загрузил Turnip и открыл KGSL"
                        else "WebHelper загрузил Lavapipe · CPU")
                } else if (driverChecks == 0) {
                    report("Тест X11 пройден. Загрузку драйвера WebHelper подтвердить не удалось")
                }
            }
        }
    }

    private fun finish(message: String) {
        nextCheck = Long.MAX_VALUE
        report(message)
    }
}

private fun File.readMarker() = runCatching {
    inputStream().use { input ->
        val data = ByteArray(12)
        data.decodeToString(endIndex = input.read(data).coerceAtLeast(0)).trim().toIntOrNull()
    }
}.getOrNull()

// Some Android kernels lack /proc/.../task/.../children. Walk only our UID's
// parent IDs, then inspect mappings exclusively in the selected helper tree.
// A loaded driver does not prove that CEF accelerated every paint operation.
internal fun steamVulkanLoaded(marker: File, software: Boolean, proc: File = File("/proc"),
    owned: (File) -> Boolean = { android.system.Os.stat(it.path).st_uid == android.os.Process.myUid() }
): Boolean = runCatching {
    val root = marker.readMarker()?.takeIf { it > 1 } ?: return false
    val parents = proc.listFiles().orEmpty().mapNotNull { dir ->
        val id = dir.name.toIntOrNull() ?: return@mapNotNull null
        runCatching {
            if (!owned(dir)) null else id to dir.resolve("status").useLines { lines ->
                lines.first { it.startsWith("PPid:") }.substringAfter(':').trim().toInt()
            }
        }.getOrNull()
    }.toMap()
    if (root !in parents) return false
    val family = mutableSetOf(root)
    repeat(4) {
        val children = parents.filterValues { it in family }.keys
        family.addAll(children)
    }
    family.take(24).any { id ->
        val dir = proc.resolve(id.toString())
        runCatching {
            val device = software || dir.resolve("fd").listFiles().orEmpty().any { fd ->
                runCatching { Files.readSymbolicLink(fd.toPath()).toString() }.getOrNull() == "/dev/kgsl-3d0"
            }
            device && dir.resolve("maps").useLines { lines ->
                val required = mutableSetOf("libvulkan-guest.so", "libvulkan-host.so",
                    if (software) "libvulkan_lvp.so" else "libvulkan_freedreno.so")
                lines.take(32_768).any { line ->
                    if ("libvulkan" in line) required.remove(line.substringAfterLast('/'))
                    required.isEmpty()
                }
            }
        }.getOrDefault(false)
    }
}.getOrDefault(false)
