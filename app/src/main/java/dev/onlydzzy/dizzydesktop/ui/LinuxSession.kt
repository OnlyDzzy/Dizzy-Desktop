package dev.onlydzzy.dizzydesktop.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.view.Surface
import dev.onlydzzy.dizzydesktop.LinuxService
import dev.onlydzzy.dizzydesktop.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** One process and compositor per desktop task, independent of Android views. */
internal class LinuxSession(private val profileId: String) {
    var wevEvent by androidx.compose.runtime.mutableStateOf("Коснитесь поля или переместите указатель")
        private set
    var steamStage by androidx.compose.runtime.mutableStateOf(SteamProgress("Подготовка Debian. При первом запуске нужен интернет."))
        private set
    val frames = FrameMeter()
    var attached by androidx.compose.runtime.mutableStateOf(false)
        private set
    val inputs = Channel<BrowserInput>(256)
    val viewport = AtomicReference<BrowserInput>()
    val popupVisible = AtomicBoolean()
    private val target = AtomicReference<Surface?>()
    private var job: Job? = null
    private var presented = false
    private var failure: String? = null
    private var observer: Observer? = null

    class Observer(val copy: (String) -> Unit, val action: (Int) -> Unit,
                   val ready: () -> Unit, val failed: (String?) -> Unit)

    fun attach(surface: Surface, callbacks: Observer, context: Context, manager: DebianRuntimeManager,
               firefox: Boolean, args: List<String>?) {
        synchronized(target) { target.getAndSet(surface)?.release() }
        attached = true
        observer = callbacks
        failure?.let { callbacks.failed(it); return }
        if (presented) callbacks.ready()
        if (job != null) return
        LinuxService.acquire(context)
        job = CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                runtimeAccess.client(args) {
                    WaylandPreview.show(target, firefox, args, java.io.File(context.filesDir, "wayland-sessions"), profileId, manager, inputs, viewport,
                        popupVisible, frames, { text -> withContext(Dispatchers.Main) { observer?.copy?.invoke(text) } },
                        { event -> withContext(Dispatchers.Main) { observer?.action?.invoke(event) } },
                        { event -> wevEvent = event }, { stage -> steamStage = stage }) {
                        withContext(Dispatchers.Main) {
                            presented = true
                            observer?.ready?.invoke()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message)
            } catch (e: UnsatisfiedLinkError) {
                fail(e.message)
            } finally {
                LinuxService.release(context)
            }
        }
    }

    private fun fail(reason: String?) {
        failure = reason ?: "Wayland недоступен"
        observer?.failed?.invoke(failure)
    }

    fun detach(surface: Surface) {
        synchronized(target) {
            if (target.compareAndSet(surface, null)) {
                attached = false
                observer = null
                surface.release()
            }
        }
    }

    suspend fun stopAndWait() {
        close()
        job?.join()
    }

    fun close() {
        attached = false
        observer = null
        job?.cancel()
        synchronized(target) { target.getAndSet(null)?.release() }
    }
}
