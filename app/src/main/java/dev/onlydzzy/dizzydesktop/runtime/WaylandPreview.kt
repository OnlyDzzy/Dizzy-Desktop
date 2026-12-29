package dev.onlydzzy.dizzydesktop.runtime

import android.view.Surface
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.Channel

internal fun steamDownloadLabel(tail: String): String {
    val progress = Regex("""Downloading update \((\d+) of (\d+) KB\)""").findAll(tail).lastOrNull()
    val done = progress?.groupValues?.get(1)?.toLongOrNull()
    val total = progress?.groupValues?.get(2)?.toLongOrNull()
    return when {
        "Extracting package" in tail || "Installing update" in tail -> "Устанавливаем обновление Steam"
        done != null && total != null && total > 0 && done in 0..total ->
            "Steam · ${done / 1024} из ${(total - 1) / 1024 + 1} МиБ"
        else -> "Загружаем Steam с серверов Valve"
    }
}

private fun steamLogTail(directory: File): String {
    val log = File(directory, "app.log")
    if (!log.isFile) return ""
    return java.io.RandomAccessFile(log, "r").use {
        it.seek((it.length() - 4096).coerceAtLeast(0))
        val bytes = ByteArray(4096)
        bytes.decodeToString(endIndex = it.read(bytes).coerceAtLeast(0))
    }
}

private class SteamInstalled : Exception()
private class SteamHelperFailed : IllegalStateException("Steam Linux · не удалось запустить steamwebhelper")

internal data class BrowserInput(val kind: Int, val x: Float = 0f, val y: Float = 0f, val paste: String? = null)

internal object WaylandPreview {
    private val nativeLibrary = lazy { System.loadLibrary("dizzy_wayland") }

    private val clearStaleSessions = lazy { Regex("wl-[0-9]+") }
    private val wineLock = kotlinx.coroutines.sync.Mutex()
    private var cleaned = false

    @Synchronized
    private fun sessionDirectory(cacheDir: File): File {
        cacheDir.mkdirs()
        if (!cleaned) {
            cacheDir.listFiles()?.filter { it.name.matches(clearStaleSessions.value) && !Files.isSymbolicLink(it.toPath()) }
                ?.forEach { deleteTreeNoFollow(it) }
            cleaned = true
        }
        return Files.createTempDirectory(cacheDir.toPath(), "wl-").toFile()
    }

    suspend fun show(
        target: AtomicReference<Surface?>, firefox: Boolean, desktopArgs: List<String>?,
        cacheDir: File, profileId: String,
        manager: DebianRuntimeManager,
        inputs: Channel<BrowserInput>,
        viewport: java.util.concurrent.atomic.AtomicReference<BrowserInput>,
        popupVisible: java.util.concurrent.atomic.AtomicBoolean,
        frames: FrameMeter,
        onCopy: suspend (String) -> Unit,
        onWindowAction: suspend (Int) -> Unit,
        onWev: suspend (String) -> Unit,
        onStage: (String) -> Unit,
        onPresented: suspend () -> Unit,
    ) =
        withContext(Dispatchers.IO) {
            nativeLibrary.value
            val wine = DesktopBackend.isWine(desktopArgs)
            val steam = desktopArgs == DesktopBackend.steamLinux
            val browser = firefox && desktopArgs == null
            suspend fun runSession(allowGpu: Boolean) {
                val directory = sessionDirectory(cacheDir)
                try {
                    if (wine) File(directory, "wine-session").createNewFile()
                    val handle = open(File(directory, "wayland-0").absolutePath)
                    check(handle != 0L) { "Wayland unavailable" }
                    var client: Process? = null
                    var audio: LinuxAudio? = null
                    try {
                        if (!wine && (firefox || desktopArgs != null) && !DesktopBackend.shellControls(desktopArgs)) audio = manager.startAudio(directory)
                        val size = viewport.get()
                        val running = if (desktopArgs != null) manager.launchDesktop(directory, desktopArgs,
                            size?.x?.toInt() ?: 1024, size?.y?.toInt() ?: 576, onStage)
                        else if (firefox) manager.launchFirefox(directory, profileId, allowGpu) else manager.launchWaylandClient(directory)
                        client = running
                        val wevError = AtomicReference("")
                        if (desktopArgs == DesktopBackend.wevArgs) launch {
                            val events = WevEvents()
                            running.inputStream.bufferedReader().useLines { lines ->
                                for (line in lines) {
                                    if (line.startsWith("[") && "] " in line) {
                                        events.accept(line)?.let { onWev(it) }
                                    } else if (line.isNotBlank()) wevError.set(line.take(300))
                                }
                            }
                        }
                        var attached: Surface? = null
                        var sent: BrowserInput? = null
                        suspend fun pump(kind: Int, x: Float, y: Float): Boolean {
                            synchronized(target) {
                                val current = target.get()
                                if (attached !== current) {
                                    output(handle, current)
                                    attached = current
                                }
                            }
                            val result = dispatch(handle, kind, x, y)
                            val event = result and 255
                            if (event <= 1) {
                                popupVisible.set(result and 256 != 0)
                                frames.gles = result and 512 != 0
                            }
                            if (event == 5) onCopy(takeText(handle).orEmpty()) else if (event > 1) {
                                // wineboot destroys its progress dialog before the application maps.
                                // Follow the Wine process for termination, not individual surfaces.
                                if (event != 4 || (!wine && !steam)) onWindowAction(event)
                            }
                            return event == 1
                        }
                        suspend fun syncWindow() {
                            val target = viewport.get() ?: return
                            if (target != sent) {
                                pump(target.kind, target.x, target.y)
                                sent = target
                            }
                        }
                        syncWindow()
                        val steamStart = android.os.SystemClock.elapsedRealtime()
                        var steamReady = false
                        var browserStartedAt: Long? = null
                        var nextReport = 0L
                        var lastSize = 0L
                        suspend fun checkClient() {
                            if (steam && !steamReady && android.os.SystemClock.elapsedRealtime() >= nextReport) {
                                val now = android.os.SystemClock.elapsedRealtime()
                                nextReport = now + 1000
                                val stage = File(directory, "steam-stage").takeIf { it.isFile }?.readText()?.trim()
                                val label = when (stage) {
                                    "download" -> steamDownloadLabel(steamLogTail(directory))
                                    "unpack" -> "Распаковываем Steam Runtime"
                                    "client" -> "Проверяем файлы Steam"
                                    "browser" -> "Открываем интерфейс Steam"
                                    else -> "Запускаем XWayland"
                                }
                                onStage("$label · ${(now - steamStart) / 1000} с")
                                // The helper can abort several times immediately after installation.
                                if (stage == "browser") {
                                    val started = browserStartedAt ?: now.also { browserStartedAt = it }
                                    steamReady = now - started >= 10_000
                                }
                            }
                            if (desktopArgs == DesktopBackend.orbitArgs && android.os.SystemClock.elapsedRealtime() >= nextReport) {
                                nextReport = android.os.SystemClock.elapsedRealtime() + 3000
                                val log = File(directory, "star_d3d9.log")
                                if (log.length() > lastSize && log.length() < 65536) {
                                    lastSize = log.length()
                                    android.util.Log.i("DizzyDXVK", log.readLines().filter { it.contains("llvmpipe") || it.contains("DXVK: v") || it.contains("Presenter:") || it.contains("VK_FORMAT_") || it.startsWith("err:") }.joinToString(" · ").take(512))
                                }
                            }
                            syncWindow()
                            if (steam && !running.isAlive) {
                                if (File(directory, "steam-installed").isFile) throw SteamInstalled()
                                val failures = File(directory, "webhelper-failures")
                                if (failures.isFile && failures.readLines().size >= 3) throw SteamHelperFailed()
                            }
                            if ((wine || (steam && steamReady)) && !running.isAlive && running.exitValue() == 0) {
                                onWindowAction(4)
                                throw kotlinx.coroutines.CancellationException("Client closed")
                            }
                            check(running.isAlive) {
                                val logFile = File(directory, "client.log")
                                val log = if (desktopArgs == DesktopBackend.wevArgs) wevError.get() else if (logFile.isFile) logFile.inputStream().use {
                                    val bytes = ByteArray(4096)
                                    bytes.decodeToString(endIndex = it.read(bytes).coerceAtLeast(0)).trim()
                                } else "клиент не создал журнал запуска"
                                "Debian Wayland client exited (${running.exitValue()}): $log"
                            }
                        }
                        val deadline = when {
                            steam -> 1_200_000L
                            wine || DesktopBackend.isProton(desktopArgs) -> 420_000L
                            desktopArgs == DesktopBackend.wevArgs -> 30_000L
                            browser && manager.startingGpu(profileId) -> 90_000L
                            firefox -> 180_000L
                            else -> 8_000L
                        }
                        check(withTimeoutOrNull(deadline) {
                            // XWayland maps a black root window before the updater even starts.
                            while (!pump(-1, -1f, -1f) || (steam && !steamReady)) {
                                checkClient()
                                currentCoroutineContext().ensureActive()
                            }
                            true
                        } == true) { "Wayland frame timed out" }
                        if (browser) manager.firefoxPresented(profileId)
                        onPresented()
                        var deferred: BrowserInput? = null
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            checkClient()
                            var input = deferred ?: inputs.tryReceive().getOrNull()
                            deferred = null
                            // Combine queued touch deltas and hover moves without
                            // crossing a click, key or change of scroll target.
                            if (input != null && (input.kind == -5 || input.kind == 0)) {
                                var latest: BrowserInput = input
                                for (i in 1..16) {
                                    val next = inputs.tryReceive().getOrNull() ?: break
                                    if (next.kind != input.kind) {
                                        deferred = next
                                        break
                                    }
                                    latest = if (next.kind == -5) next.copy(y = latest.y + next.y) else next
                                }
                                input = latest
                            }
                            if (input?.paste != null && !offerText(handle, input.paste)) {
                                onCopy("")
                                continue
                            }
                            pump(input?.kind ?: -1, input?.x ?: 0f, input?.y ?: 0f)
                        }
                    } finally {
                        // Closing the display disconnects the Linux client.
                        close(handle)
                        audio?.close()
                        if (firefox) client?.destroy()
                        if (client != null && !client.waitFor(1, TimeUnit.SECONDS)) {
                            client.destroyForcibly()
                            client.waitFor(1, TimeUnit.SECONDS)
                        }
                    }
                } finally {
                    deleteTreeNoFollow(directory)
                }
            }
            try {
                if (wine) check(wineLock.tryLock()) { "Сначала закройте другое приложение Wine" }
                try {
                    try {
                        runSession(true)
                    } catch (_: SteamInstalled) {
                        currentCoroutineContext().ensureActive()
                        onStage("Обновление установлено · запускаем Steam")
                        runSession(true)
                    }
                } catch (_: SteamHelperFailed) {
                    onStage("Перезапускаем интерфейс Steam")
                    kotlinx.coroutines.delay(3000)
                    runSession(true)
                } finally {
                    if (wine) wineLock.unlock()
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (!browser || !manager.startingGpu(profileId)) throw e
                manager.disableFailedGpu(profileId)
                runSession(false)
            }
        }

    @JvmStatic private external fun offerText(handle: Long, text: String): Boolean
    @JvmStatic private external fun takeText(handle: Long): String?
    @JvmStatic private external fun open(path: String): Long
    @JvmStatic private external fun output(handle: Long, surface: Surface?)
    @JvmStatic private external fun dispatch(handle: Long, kind: Int, tapX: Float, tapY: Float): Int
    @JvmStatic private external fun close(handle: Long)
}
