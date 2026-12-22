package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.runtime.*

internal class DesktopTask(val name: String, val args: List<String>?, val slot: Int) {
    val session by lazy { LinuxSession() }
    var clientChrome by mutableStateOf(name == "Firefox ESR")
    var bounds by mutableStateOf<WindowBounds?>(null)
    var maximized by mutableStateOf(false)
    var minimized by mutableStateOf(false)

    fun frame(w: Float, h: Float): WindowBounds {
        if (maximized) return WindowBounds(0f,0f,w,h)
        val fraction = (slot % 4) * .22f + .12f
        val width = minOf(w * .7f, 760f)
        val height = h * .84f
        return (bounds ?: WindowBounds((w-width)*fraction,(h-height)*fraction,width,height)).fit(w,h)
    }
}

internal class WindowStack {
    // Keep AndroidView composition in creation order. Only the drawing order changes.
    val tasks = mutableStateListOf<DesktopTask>()
    private val order = mutableStateListOf<DesktopTask>()
    val active get() = order.lastOrNull { !it.minimized }
    fun depth(task: DesktopTask) = order.indexOf(task).toFloat()

    fun open(name: String, args: List<String>?) {
        val task = tasks.find { it.name == name } ?: DesktopTask(name,args,tasks.size).also { tasks.add(it) }
        raise(task)
    }

    fun raise(task: DesktopTask) {
        if (active === task || task !in tasks) return
        task.minimized = false
        order.remove(task)
        order.add(task)
    }

    fun cycle(reverse: Boolean = false) {
        if (tasks.isEmpty()) return
        val from = tasks.indexOf(active)
        val index = (from + (if (reverse) -1 else 1) + tasks.size) % tasks.size
        raise(tasks[index])
    }

    fun close(task: DesktopTask) {
        order.remove(task)
        tasks.remove(task)
        task.session.close()
    }
}

internal class DesktopState : androidx.lifecycle.ViewModel() {
    val local = WindowStack()
    val remote = WindowStack()

    override fun onCleared() {
        (local.tasks + remote.tasks).forEach { it.session.close() }
    }
}
