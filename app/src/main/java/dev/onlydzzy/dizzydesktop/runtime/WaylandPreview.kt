package dev.onlydzzy.dizzydesktop.runtime

import android.view.Surface
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.Channel

internal data class BrowserInput(val kind: Int, val x: Float = 0f, val y: Float = 0f, val paste: String? = null)

internal object WaylandPreview {
    private val nativeLibrary = lazy { System.loadLibrary("dizzy_wayland") }

    private val clearStaleSessions = lazy { Regex("wl-[0-9]+") }
    private var cleaned = false

    @Synchronized
    private fun sessionDirectory(cacheDir: File): File {
        if (!cleaned) {
            cacheDir.listFiles()?.filter { it.name.matches(clearStaleSessions.value) && !Files.isSymbolicLink(it.toPath()) }
                ?.forEach { it.deleteRecursively() }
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
        onPresented: suspend () -> Unit,
    ) =
        withContext(Dispatchers.IO) {
            nativeLibrary.value
            val directory = sessionDirectory(cacheDir)
            try {
                val handle = open(File(directory, "wayland-0").absolutePath)
                check(handle != 0L) { "Wayland unavailable" }
                var client: Process? = null
                var audio: LinuxAudio? = null
                try {
                    if (firefox || desktopArgs != null) audio = manager.startAudio(directory)
                    val size = viewport.get()
                    val running = if (desktopArgs != null) manager.launchDesktop(directory, desktopArgs,
                        size?.x?.toInt() ?: 1024, size?.y?.toInt() ?: 576)
                    else if (firefox) manager.launchFirefox(directory, profileId) else manager.launchWaylandClient(directory)
                    client = running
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
                        if (event == 5) onCopy(takeText(handle).orEmpty()) else if (event > 1) onWindowAction(event)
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
                    suspend fun checkClient() {
                        syncWindow()
                        check(running.isAlive) {
                            val log = File(directory, "client.log").inputStream().use {
                                val bytes = ByteArray(4096)
                                bytes.decodeToString(endIndex = it.read(bytes).coerceAtLeast(0)).trim()
                            }
                            "Debian Wayland client exited (${running.exitValue()}): $log"
                        }
                    }
                    check(withTimeoutOrNull(if (firefox) 180_000 else 8_000) {
                        while (!pump(-1, -1f, -1f)) {
                            checkClient()
                            currentCoroutineContext().ensureActive()
                        }
                        true
                    } == true) { "Wayland frame timed out" }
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
                directory.deleteRecursively()
            }
        }

    @JvmStatic private external fun offerText(handle: Long, text: String): Boolean
    @JvmStatic private external fun takeText(handle: Long): String?
    @JvmStatic private external fun open(path: String): Long
    @JvmStatic private external fun output(handle: Long, surface: Surface?)
    @JvmStatic private external fun dispatch(handle: Long, kind: Int, tapX: Float, tapY: Float): Int
    @JvmStatic private external fun close(handle: Long)
}
