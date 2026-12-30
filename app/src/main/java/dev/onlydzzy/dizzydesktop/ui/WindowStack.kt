package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.runtime.*
import dev.onlydzzy.dizzydesktop.runtime.DesktopBackend
import dev.onlydzzy.dizzydesktop.runtime.ProfileExtras
import dev.onlydzzy.dizzydesktop.runtime.ScreenOptions
import dev.onlydzzy.dizzydesktop.runtime.runtimeAccess

internal class DesktopTask(val name: String, val args: List<String>?, val slot: Int, val profileId: String = "phone") {
    val session by lazy { LinuxSession(profileId) }
    var space by mutableIntStateOf(1)
    // Desktop applications own their title bar and window controls. Firefox
    // already uses this path, and X11 applications need the same behaviour so
    // Telegram, GIMP and the rest are controlled through their own header.
    var clientChrome by mutableStateOf(name == "Firefox ESR" || (args != null && !DesktopBackend.shellControls(args)))
    var bounds by mutableStateOf<WindowBounds?>(null)
    var resizing by mutableStateOf(false)
    var maximized by mutableStateOf(false)
    var minimized by mutableStateOf(false)

    fun frame(w: Float, h: Float): WindowBounds {
        if (maximized) return WindowBounds(0f,0f,w,h)
        val fraction = (slot % 4) * .22f + .12f
        // The Android view below derives the Linux client viewport from its actual
        // measured content size. Keep the saved desktop frame stable while that
        // content is resized.
        val width = minOf(w * .7f, 760f)
        val height = h * .84f
        return (bounds ?: WindowBounds((w-width)*fraction,(h-height)*fraction,width,height)).fit(w,h)
    }
}

internal class WindowStack(
    val profileId: String = "phone",
    private val browserChanged: (Boolean) -> Unit = {}
) {
    // Keep AndroidView composition in creation order. Only the drawing order changes.
    val tasks = mutableStateListOf<DesktopTask>()
    private val order = mutableStateListOf<DesktopTask>()
    var space by mutableIntStateOf(1)
    var showFps by mutableStateOf(false)
    var showMonitor by mutableStateOf(true)
    var showAssistant by mutableStateOf(true)
    var keepAwake by mutableStateOf(false)
    var russian by mutableStateOf(false)
    var scale by mutableIntStateOf(100)
    var resolution by mutableIntStateOf(100)
    var destination by mutableStateOf<WindowStack?>(null)
    var received by mutableIntStateOf(0)
    var onReceive: () -> Unit = {}
    internal var peer: WindowStack? = null
    val disconnectedMonitor get() = peer?.takeIf {
        profileId == "phone" && it.profileId == "monitor" && destination == null && it.tasks.isNotEmpty()
    }

    fun isOnlyWindow(task: DesktopTask) = tasks.singleOrNull() === task && peer?.tasks.isNullOrEmpty()
    val current get() = tasks.filter { it.space == space }
    val active get() = order.lastOrNull { !it.minimized && it.space == space }
    private fun options() = ScreenOptions(showMonitor, showAssistant, keepAwake, russian, space, scale, resolution)

    fun snapshotOptions(): ProfileExtras {
        val other = peer?.options() ?: options()
        return if (profileId == "phone") ProfileExtras(options(), other, emptyList())
            else ProfileExtras(other, options(), emptyList())
    }

    var restoredSettings by mutableStateOf(false)

    fun applyOptions(extras: ProfileExtras) {
        restoredSettings = true
        val options = if (profileId == "phone") extras.phone else extras.monitor
        showMonitor = options.monitorWidget
        showAssistant = options.assistant
        keepAwake = options.keepAwake
        russian = options.russian
        scale = options.scale
        resolution = options.resolution
        space = options.space
        tasks.firstOrNull { it.name == "Debian" }?.space = space
    }

    fun ordered() = order.toList()

    fun move(task: DesktopTask, to: WindowStack): Boolean {
        if (runtimeAccess.busy.value != null) return false
        if (task !in tasks || to.tasks.any { it.name == task.name }) return false
        order.remove(task)
        tasks.remove(task)
        task.space = to.space
        to.tasks.add(task)
        to.raise(task)
        to.received++
        to.onReceive()
        return true
    }

    fun restore(task: DesktopTask) {
        if (task.args == DesktopBackend.steamLinux && (steamLinux != null || peer?.steamLinux != null)) return
        tasks.add(task)
        order.add(task)
    }

    fun depth(task: DesktopTask) = order.indexOf(task).toFloat()

    private val steamLinux get() = tasks.firstOrNull { it.args == DesktopBackend.steamLinux }
    val steamLinuxAction get() = when {
        steamLinux != null -> "Показать Steam Linux"
        peer?.steamLinux != null -> "Перенести Steam Linux сюда"
        else -> "Steam Linux"
    }

    fun open(name: String, args: List<String>?) {
        if (runtimeAccess.busy.value != null) return
        val other = peer
        if (args == DesktopBackend.steamLinux) {
            steamLinux?.let { raise(it); return }
            other?.steamLinux?.let { other.move(it, this); return }
        }
        // A transferred browser keeps its profile. Never open that profile twice.
        val profile = if (name == "Firefox ESR" && other != null &&
            other.tasks.any { it.name == name && it.profileId == profileId }) other.profileId else profileId
        val task = tasks.find { it.name == name && (!DesktopBackend.isWine(args) || it.args == args) } ?: DesktopTask(name,args,tasks.size,profile).also {
            it.space = space
            tasks.add(it)
            if (name == "Firefox ESR") browserChanged(true)
        }
        raise(task)
    }

    fun raise(task: DesktopTask) {
        if (task !in tasks) return
        space = task.space
        if (active === task) return
        task.minimized = false
        order.remove(task)
        order.add(task)
    }

    fun cycle(reverse: Boolean = false) {
        val candidates = current
        if (candidates.isEmpty()) return
        val from = candidates.indexOf(active)
        val index = (from + (if (reverse) -1 else 1) + candidates.size) % candidates.size
        raise(candidates[index])
    }

    fun close(task: DesktopTask) {
        order.remove(task)
        if (tasks.remove(task) && task.name == "Firefox ESR") browserChanged(false)
        task.session.close()
    }
}
