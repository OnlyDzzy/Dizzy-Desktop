package dev.onlydzzy.dizzydesktop.runtime

import android.view.Surface
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.Channel

private class SteamGraphicsFailed : Exception()
private class SteamInstalled : Exception()
private class SteamHelperFailed : IllegalStateException("Steam Linux · не удалось запустить steamwebhelper")

internal data class BrowserInput(val kind: Int, val x: Float = 0f, val y: Float = 0f, val paste: String? = null)

// The dispatcher can sleep in poll() while Android queues an event. Serialize
// signal delivery with detach so a closed descriptor can never be reused here.
internal class ClientInputs {
    private val queue = Channel<BrowserInput>(256)
    private var signal: (() -> Unit)? = null

    @Synchronized fun wakeWith(callback: (() -> Unit)?) {
        signal = callback
    }

    @Synchronized fun trySend(input: BrowserInput) = queue.trySend(input).also {
        if (it.isSuccess) signal?.invoke()
    }

    fun tryReceive() = queue.tryReceive()
}

internal object WaylandPreview {
    private val nativeLibrary = lazy { System.loadLibrary("dizzy_wayland") }

    private val clearStaleSessions = lazy { Regex("wl-[0-9]+") }
    private val armLock = kotlinx.coroutines.sync.Mutex()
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
        inputs: ClientInputs,
        viewport: java.util.concurrent.atomic.AtomicReference<BrowserInput>,
        popupVisible: java.util.concurrent.atomic.AtomicBoolean,
        frames: FrameMeter,
        onCopy: suspend (String) -> Unit,
        onWindowAction: suspend (Int) -> Unit,
        onWev: suspend (String) -> Unit,
        onStage: (SteamProgress) -> Unit,
        onPresented: suspend () -> Unit,
    ) =
        withContext(Dispatchers.IO) {
            nativeLibrary.value
            val wine = DesktopBackend.isWine(desktopArgs)
            val steam = DesktopBackend.isSteam(desktopArgs)
            val arm = desktopArgs == DesktopBackend.steamArm
            val browser = firefox && desktopArgs == null
            suspend fun runSession(allowGpu: Boolean) {
                val directory = sessionDirectory(cacheDir)
                try {
                    if (steam) File(directory, "steam-session").createNewFile()
                    if (wine) File(directory, "wine-session").createNewFile()
                    val handle = open(File(directory, "wayland-0").absolutePath)
                    check(handle != 0L) { "Wayland unavailable" }
                    var client: Process? = null
                    var x11Observer: Job? = null
                    var audio: LinuxAudio? = null
                    try {
                        if (!wine && (firefox || desktopArgs != null) && !DesktopBackend.shellControls(desktopArgs)) audio = manager.startAudio(directory)
                        val size = viewport.get()
                        val running = if (desktopArgs != null) manager.launchDesktop(directory, desktopArgs,
                            size?.x?.toInt() ?: 1024, size?.y?.toInt() ?: 576, onStage, allowGpu)
                        else if (firefox) manager.launchFirefox(directory, profileId, allowGpu) else manager.launchWaylandClient(directory)
                        client = running
                        val x11 = manager.x11Graphics(directory, steam)
                        if (x11 != null) x11Observer = launch { x11.monitor(running) }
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
                        val resize = ClientResize(steam)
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
                                val mapped = result ushr 10
                                if (mapped > 0) frames.recordClient(System.nanoTime(), mapped)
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
                            val next = resize.update(target, android.os.SystemClock.elapsedRealtime()) ?: return
                            pump(next.kind, next.x, next.y)
                        }
                        syncWindow()
                        val steamStart = android.os.SystemClock.elapsedRealtime()
                        val updater = if (steam) SteamUpdater() else null
                        var steamReady = false
                        val startup = if (steam) SteamWindowStartup(arm) else null
                        var nextReport = 0L
                        var lastSize = 0L
                        var checkArmMode = arm && directory.resolve("arm-gpu").isFile
                        var gpuChecks = if (checkArmMode && directory.resolve("arm-turnip").isFile) 12 else 0
                        var nextGpuCheck = 0L
                        val sandbox = if (arm) ArmSandboxGuard(directory) else null
                        suspend fun checkClient() {
                            val sandboxReady = sandbox?.checkSession(android.os.SystemClock.elapsedRealtime(),
                                exited = !running.isAlive) ?: true
                            if (steam && !steamReady && android.os.SystemClock.elapsedRealtime() >= nextReport) {
                                val now = android.os.SystemClock.elapsedRealtime()
                                nextReport = now + 1000
                                val stage = File(directory, "steam-stage").takeIf { it.isFile }?.readText()?.trim()
                                val progress = checkNotNull(updater).read(directory, stage)
                                val label = if (stage == "browser" && !sandboxReady) "Проверяем песочницу CEF" else progress.label
                                onStage(progress.copy(label = "$label · ${(now - steamStart) / 1000} с"))
                                if (stage == "browser" && running.isAlive) {
                                    val usingGpu = (checkArmMode && !directory.resolve("arm-helper-cpu").isFile) ||
                                        x11?.helperUsingGpu() == true
                                    when (checkNotNull(startup).observe(now, sandboxReady,
                                        sandboxReady && hasContent(handle), usingGpu)) {
                                        SteamWindowStartup.State.WAITING -> Unit
                                        SteamWindowStartup.State.READY ->
                                            steamReady = sandbox?.checkSession(now, beforeReveal = true) ?: true
                                        SteamWindowStartup.State.RETRY_CPU -> throw SteamGraphicsFailed()
                                        SteamWindowStartup.State.TIMED_OUT ->
                                            error("WebHelper запустился, но интерфейс Steam не появился. Повторите запуск.")
                                    }
                                }
                            }
                            if (checkArmMode && android.os.SystemClock.elapsedRealtime() >= nextGpuCheck) {
                                nextGpuCheck = android.os.SystemClock.elapsedRealtime() + 5000
                                if (directory.resolve("arm-helper-cpu").isFile) {
                                    manager.reportArmHelperFallback()
                                    checkArmMode = false
                                } else if (gpuChecks > 0 && directory.resolve("arm-helper").isFile) {
                                    gpuChecks--
                                    if (armHelperHasKgsl(directory.resolve("arm-helper"))) {
                                        manager.reportArmGpu()
                                        gpuChecks = 0
                                    }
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
                            val exited = !running.isAlive
                            if (steam && exited) {
                                if (File(directory, "steam-installed").isFile) throw SteamInstalled()
                                // PRoot can exit cleanly even if its guest reported an error.
                                if (arm && !steamReady && (running.exitValue() != 0 || directory.resolve("arm-error").isFile) &&
                                    directory.resolve("arm-gpu").isFile && directory.resolve("arm-helper").isFile) {
                                    throw SteamGraphicsFailed()
                                }
                                val failures = File(directory, "webhelper-failures")
                                if (!steamReady && x11?.helperUsingGpu() == true &&
                                    (running.exitValue() != 0 || failures.isFile || directory.resolve("steam-client-failed").isFile)) {
                                    throw SteamGraphicsFailed()
                                }
                                if (failures.isFile && failures.readLines().size >= 3) throw SteamHelperFailed()
                            }
                            if ((wine || (steam && steamReady)) && exited && running.exitValue() == 0) {
                                onWindowAction(4)
                                throw kotlinx.coroutines.CancellationException("Client closed")
                            }
                            check(!exited) {
                                if (arm) error(File(directory, "arm-error").takeIf { it.isFile }?.readText()?.take(300)
                                    ?: "Steam ARM64 завершился (код ${running.exitValue()})")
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
                            x11 != null -> 40_000L
                            else -> 8_000L
                        }
                        check(withTimeoutOrNull(deadline) {
                            // XWayland maps a black root window before the updater even starts.
                            while (true) {
                                val presented = pump(-1, -1f, -1f)
                                if (presented && !steam) break
                                checkClient()
                                currentCoroutineContext().ensureActive()
                                if (presented && steamReady) break
                            }
                            true
                        } == true) { "Wayland frame timed out" }
                        if (browser) manager.firefoxPresented(profileId)
                        val fd = inputFd(handle)
                        if (fd >= 0) inputs.wakeWith { wakeInput(fd) }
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
                        x11Observer?.let { withContext(kotlinx.coroutines.NonCancellable) { it.cancelAndJoin() } }
                        // Closing the display disconnects the Linux client.
                        inputs.wakeWith(null)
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
                if (arm) check(armLock.tryLock()) { "Закройте другое окно Steam ARM64" }
                if (wine) check(wineLock.tryLock()) { "Сначала закройте другое приложение Wine" }
                try {
                    try {
                        runSession(true)
                    } catch (_: SteamInstalled) {
                        currentCoroutineContext().ensureActive()
                        onStage(SteamProgress("Обновление установлено · запускаем Steam"))
                        runSession(true)
                    }
                } catch (_: SteamGraphicsFailed) {
                    currentCoroutineContext().ensureActive()
                    if (!arm) manager.reportSteamGpuFailure()
                    onStage(SteamProgress("Сбой запуска с GPU · повторяем на CPU"))
                    runSession(false)
                } catch (_: SteamHelperFailed) {
                    onStage(SteamProgress("Перезапускаем интерфейс Steam"))
                    kotlinx.coroutines.delay(3000)
                    runSession(false)
                } finally {
                    if (arm) armLock.unlock()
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
    @JvmStatic private external fun hasContent(handle: Long): Boolean
    @JvmStatic private external fun dispatch(handle: Long, kind: Int, tapX: Float, tapY: Float): Int
    @JvmStatic private external fun inputFd(handle: Long): Int
    @JvmStatic private external fun wakeInput(fd: Int)
    @JvmStatic private external fun close(handle: Long)
}
