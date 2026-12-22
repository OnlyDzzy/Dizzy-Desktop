package dev.onlydzzy.dizzydesktop.runtime

import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.Channel

internal data class BrowserInput(val kind: Int, val x: Float = 0f, val y: Float = 0f)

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
        surface: Surface, firefox: Boolean, desktopArgs: List<String>?,
        cacheDir: File,
        manager: DebianRuntimeManager,
        inputs: Channel<BrowserInput>,
        viewport: java.util.concurrent.atomic.AtomicReference<BrowserInput>,
        onPresented: suspend () -> Unit,
    ) =
        withContext(Dispatchers.IO) {
            nativeLibrary.value
            val directory = sessionDirectory(cacheDir)
            try {
                val handle = open(surface, File(directory, "wayland-0").absolutePath)
                check(handle != 0L) { "Android Surface unavailable" }
                var client: Process? = null
                try {
                    val running = if (desktopArgs != null) manager.launchDesktop(directory, desktopArgs) else if (firefox) manager.launchFirefox(directory) else manager.launchWaylandClient(directory)
                    client = running
                    var sent: BrowserInput? = null
                    fun syncWindow() {
                        val target = viewport.get() ?: return
                        if (target != sent) {
                            dispatch(handle, target.kind, target.x, target.y)
                            sent = target
                        }
                    }
                    syncWindow()
                    fun checkClient() {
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
                        while (!dispatch(handle, -1, -1f, -1f)) {
                            checkClient()
                            currentCoroutineContext().ensureActive()
                        }
                        true
                    } == true) { "Wayland frame timed out" }
                    onPresented()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        checkClient()
                        val input = inputs.tryReceive().getOrNull()
                        dispatch(handle, input?.kind ?: -1, input?.x ?: 0f, input?.y ?: 0f)
                    }
                } finally {
                    // Closing the display disconnects the Linux client.
                    close(handle)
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

    @JvmStatic private external fun open(surface: Surface, path: String): Long
    @JvmStatic private external fun dispatch(handle: Long, kind: Int, tapX: Float, tapY: Float): Boolean
    @JvmStatic private external fun close(handle: Long)
}
