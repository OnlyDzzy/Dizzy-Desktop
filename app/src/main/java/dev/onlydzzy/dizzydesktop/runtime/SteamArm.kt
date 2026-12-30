package dev.onlydzzy.dizzydesktop.runtime

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.zip.ZipInputStream

private fun missingProcEntry(entry: String): Boolean = try {
    Os.lstat("/proc/self/$entry")
    false
} catch (e: ErrnoException) {
    // Android may deny listing ns/ even for the current process. Only ENOENT
    // is evidence of an absent kernel feature, never EACCES or EPERM.
    e.errno == OsConstants.ENOENT
} catch (_: SecurityException) {
    false
}

internal fun steamArmStartupError(
    bytes: Long = Os.sysconf(OsConstants._SC_PAGESIZE),
    missing: (String) -> Boolean = ::missingProcEntry,
): String? {
    if (bytes != 4096L) {
        val size = if (bytes > 0) "Размер страницы памяти — $bytes байт." else "Размер страницы памяти неизвестен."
        return "$size Steam ARM64 требует 4096 байт даже в режиме CPU. Выберите Steam Linux (x86)."
    }
    // PRoot has no privileged setuid helper. uid_map is also conditional on
    // CONFIG_USER_NS and lives outside ns/. Never read its contents.
    if (missing("uid_map") || missing("ns/user") || missing("ns/pid")) {
        return "Steam ARM64 недоступен. Для песочницы CEF нужны пространства имён пользователей и процессов. Выберите Steam Linux (x86)."
    }
    return null
}

internal data class ArmArchive(val name: String, val size: Long, val sha: String)

internal fun steamArmArchives(manifest: String): List<ArmArchive> {
    val pattern = Regex(""""file"\s+"([a-z0-9_]+\.zip\.[a-f0-9]{40})"\s*"size"\s*"(\d+)"\s*"sha2"\s*"([a-f0-9]{64})"""")
    val archives = pattern.findAll(manifest).map {
        ArmArchive(it.groupValues[1], it.groupValues[2].toLong(), it.groupValues[3])
    }.toList()
    require(manifest.startsWith("\"linuxarm64\"") && archives.size == 22 && archives.distinctBy { it.name }.size == archives.size)
    // Valve's ARM64 updater installs all other components itself. Keep only the
    // bootstrap and the libraries needed to run it without pressure-vessel.
    return archives.filter { it.name.startsWith("bins_linuxarm64_linuxarm64.zip.") ||
        it.name.startsWith("runtime_steamrtarm64_linuxarm64.zip.") }.also { require(it.size == 2) }
}

internal fun armEntry(raw: String): String {
    val path = raw.replace('\\', '/').removeSuffix("/")
    require(path.split('/').none { it.isBlank() || it == "." || it == ".." })
    return path
}

// Only extract signed-in-APK manifest entries into a private, empty staging directory.
// Copies entry bytes, never creates symlinks from untrusted ZIP metadata.
internal suspend fun extractArmArchive(zip: File, stage: File) {
    // Valve prefixes each ZIP with 20 bytes included in the manifest SHA-256.
    ZipInputStream(zip.inputStream().buffered(65536).apply { java.io.DataInputStream(this).readFully(ByteArray(20)) }).use { archive ->
        var count = 0
        while (true) {
            val entry = archive.nextEntry ?: break
            count++
            currentCoroutineContext().ensureActive()
            if (entry.isDirectory) continue
            val source = armEntry(entry.name)
            val path = when {
                source == "steamrtarm64/steam" -> source
                source.endsWith("/usr-mtree.txt.gz") -> "arm-runtime/mtree.txt.gz"
                source.startsWith("steamrtarm64/pv-runtime/steam-runtime-steamrt/steamrt3c_platform_") &&
                    "/files/lib/aarch64-linux-gnu/" in source -> "arm-runtime/lib/" + source.substringAfter("/files/lib/aarch64-linux-gnu/")
                else -> continue
            }
            val file = File(stage, path)
            file.parentFile!!.mkdirs()
            file.outputStream().use { archive.copyTo(it, 65536) }
            if (path.endsWith(".sh") || path.startsWith("steamrtarm64/") && !path.substringAfterLast('/').contains('.'))
                check(file.setExecutable(true, true))
        }
        check(count > 0) { "Архив Valve не распознан" }
    }
}

internal suspend fun installSteamArm(home: File, manifest: String, report: (SteamProgress) -> Unit) {
    val root = File(home, ".local/share/Steam")
    val client = root.resolve("steamrtarm64/steam")
    val runtimeRoot = home.resolve("runtime-1")
    val runtimeReady = runtimeRoot.resolve("arm-libs/libgtk-x11-2.0.so.0").isFile
    if (client.canExecute() && runtimeReady) return
    val archives = steamArmArchives(manifest).filter {
        if (it.name.startsWith("bins_")) !client.canExecute() else !runtimeReady
    }
    val stage = File(home, ".install")
    val downloads = File(home, ".downloads")
    deleteTreeNoFollow(stage)
    check(stage.mkdirs() && (downloads.isDirectory || downloads.mkdirs()))
    val total = archives.sumOf { it.size }
    var done = 0L
    for ((i, pkg) in archives.withIndex()) {
        val zip = File(downloads, pkg.name)
        fun progress(bytes: Long) {
            val value = done + bytes
            report(SteamProgress("Steam ARM64 · пакет ${i+1} из ${archives.size}",
                (value * 100 / total).toInt(), "${value / 1048576} из ${total / 1048576} МиБ"))
        }
        progress(0)
        fetchSteamArm(pkg, zip, ::progress)
        extractArmArchive(zip, stage)
        done += pkg.size
    }
    if (!client.canExecute()) {
        val binary = stage.resolve("steamrtarm64/steam")
        check(binary.canExecute() && !client.exists()) { "Проверьте установку ARM64. Профиль сохранён." }
        client.parentFile!!.mkdirs()
        check(binary.renameTo(client))
    }
    if (!runtimeReady) {
        createArmAliases(stage)
        // Replace only generated files, after the new runtime has passed validation.
        deleteTreeNoFollow(runtimeRoot)
        check(stage.renameTo(runtimeRoot)) { "Не удалось сохранить Steam Runtime ARM64" }
    }
    deleteTreeNoFollow(downloads)
}

internal fun createArmAliases(stage: File) {
    val runtime = File(stage, "arm-runtime")
    val libs = runtime.resolve("lib")
    val aliases = File(stage, "arm-libs").apply { mkdir() }
    val link = Regex("""\./lib/aarch64-linux-gnu/([a-zA-Z0-9._+-]+) type=link link=([a-zA-Z0-9._+-]+)""")
    java.util.zip.GZIPInputStream(runtime.resolve("mtree.txt.gz").inputStream()).bufferedReader().useLines { lines ->
        for (line in lines) {
            val (name, target) = link.matchEntire(line)?.destructured ?: continue
            if (target.endsWith("-2.31.so") || name == "." || name == "..") continue
            val file = libs.resolve(target)
            if (file.isFile) java.nio.file.Files.createSymbolicLink(aliases.resolve(name).toPath(), file.relativeTo(aliases).toPath())
        }
    }
    for (file in libs.listFiles().orEmpty()) {
        if (file.isFile && (file.name.endsWith(".so") || ".so." in file.name) && !file.name.endsWith("-2.31.so") &&
            !java.nio.file.Files.exists(aliases.resolve(file.name).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            java.nio.file.Files.createSymbolicLink(aliases.resolve(file.name).toPath(), file.relativeTo(aliases).toPath())
    }
    check(aliases.resolve("libgtk-x11-2.0.so.0").isFile) { "Не удалось подготовить Steam Runtime ARM64" }
}

// Inspect only this session's helper tree. Never persist command lines.
private fun visitArmHelpers(marker: File, procRoot: File, visit: (File, List<String>, Int) -> Boolean): Boolean = runCatching {
    val pid = marker.readText().trim().toInt()
    val queue = ArrayDeque<Pair<Int, Int>>()
    queue.add(pid to 0)
    val seen = mutableSetOf<Int>()
    while (queue.isNotEmpty() && seen.size < 24) {
        val (id, depth) = queue.removeFirst()
        if (!seen.add(id)) continue
        val proc = procRoot.resolve(id.toString())
        val cmd = runCatching { proc.resolve("cmdline").readText() }.getOrNull() ?: continue
        val argv = cmd.split('\u0000')
        val executable = argv.first().substringAfterLast('/')
        if (executable != "steamwebhelper" && (depth == 0 || argv.first() != "/proc/self/exe")) continue
        val tasks = proc.resolve("task").listFiles().orEmpty().take(128)
        if (depth < 3) {
            // Chromium can spawn its GPU process from a thread other than the main one.
            for (thread in tasks) {
                val children = runCatching { thread.resolve("children").readText() }.getOrNull() ?: continue
                children.trim().split(' ').mapNotNull { it.toIntOrNull() }.forEach { queue.add(it to depth + 1) }
            }
        }
        if (visit(proc, argv, depth)) return true
    }
    false
}.getOrDefault(false)

// An open device handle alone does not establish hardware rasterization.
internal fun armHelperHasKgsl(marker: File, procRoot: File = File("/proc")): Boolean =
    visitArmHelpers(marker, procRoot) { proc, argv, depth ->
        val gpuChild = "--type=gpu-process" in argv || ("--type=zygote" in argv &&
            proc.resolve("task").listFiles().orEmpty().take(128).any {
                runCatching { it.resolve("comm").readText().trim() }.getOrNull() == "GpuWatchdog"
            })
        (depth == 0 || gpuChild) && proc.resolve("fd").listFiles()?.any {
            runCatching { java.nio.file.Files.readSymbolicLink(it.toPath()).toString() }.getOrNull() == "/dev/kgsl-3d0"
        } == true
    }

internal enum class ArmSandbox { UNKNOWN, DISABLED, FILTERED }

private val disabledSandboxFlags = setOf("--no-sandbox", "-no-sandbox", "-no-cef-sandbox",
    "-cef-disable-sandbox", "--disable-seccomp-filter-sandbox")

// Android's own seccomp filter is inherited by every process. Require additional
// filtering in a renderer. Absence of --no-sandbox alone proves nothing.
internal fun armSandbox(marker: File, procRoot: File = File("/proc")): ArmSandbox {
    var baseline: Int? = null
    var filtered = false
    val disabled = visitArmHelpers(marker, procRoot) { proc, argv, depth ->
        if (argv.any { it.substringBefore('=') in disabledSandboxFlags })
            return@visitArmHelpers true
        // Valve's ARM client can keep the zygote command line after forking.
        val renderer = "--type=renderer" in argv || (depth >= 2 && "--type=zygote" in argv &&
            proc.resolve("task").listFiles().orEmpty().take(128).any {
                runCatching { it.resolve("comm").readText().trim() }.getOrNull() == "CrRendererMain"
            })
        if (depth == 0 || renderer) {
            val status = runCatching { proc.resolve("status").readLines() }.getOrNull().orEmpty()
            fun value(name: String) = status.firstOrNull { it.startsWith("$name:") }
                ?.substringAfter(':')?.trim()?.toIntOrNull()
            val filters = value("Seccomp_filters")
            if (depth == 0) baseline = filters
            else if (value("NoNewPrivs") == 1 && value("Seccomp") == 2 &&
                filters != null && filters > (baseline ?: Int.MAX_VALUE)) filtered = true
        }
        false
    }
    return when {
        disabled -> ArmSandbox.DISABLED
        filtered -> ArmSandbox.FILTERED
        else -> ArmSandbox.UNKNOWN
    }
}

internal class ArmSandboxGuard(
    private val directory: File,
    private val inspect: (File) -> ArmSandbox = { armSandbox(it) },
) {
    private val marker = directory.resolve("arm-helper")
    private var started: Long? = null
    private var next = 0L
    private var verifiedPid: Int? = null

    fun checkSession(now: Long, exited: Boolean = false, beforeReveal: Boolean = false): Boolean {
        // A helper can be replaced during the normal five-second polling interval.
        if (!exited && !beforeReveal && now < next) return verifiedPid != null
        next = now + if (verifiedPid == null) 1000 else 5000
        val unsafe = "Steam ARM64 остановлен. WebHelper отключил песочницу CEF. Не вводите данные аккаунта."
        val unverified = "Steam ARM64 остановлен. Не удалось подтвердить защиту CEF на этом устройстве."
        check(!directory.resolve("arm-unsafe").exists()) { unsafe }
        check(!directory.resolve("arm-restarts-exhausted").exists()) { unverified }
        if (!marker.exists() && started == null) return false // Valve installer
        val first = started ?: now.also { started = it }
        val pid = runCatching { marker.readText().trim().toInt() }.getOrNull()
        val state = if (pid != null) inspect(marker) else ArmSandbox.UNKNOWN
        check(state != ArmSandbox.DISABLED) { unsafe }
        if (verifiedPid != null && !exited) {
            check(verifiedPid == pid && state == ArmSandbox.FILTERED) { unverified }
        }
        if (state == ArmSandbox.FILTERED) verifiedPid = pid
        check(verifiedPid != null || now - first < 90_000) { unverified }
        return verifiedPid != null
    }
}
