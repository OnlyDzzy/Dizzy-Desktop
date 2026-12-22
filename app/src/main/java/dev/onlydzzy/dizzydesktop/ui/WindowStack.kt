package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.runtime.*

internal class DesktopTask(val name: String, val args: List<String>?, val slot: Int, profileId: String = "phone") {
    val session by lazy { LinuxSession(profileId) }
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

internal class WindowStack(
    private val profileId: String = "phone",
    private val browserChanged: (Boolean) -> Unit = {}
) {
    // Keep AndroidView composition in creation order. Only the drawing order changes.
    val tasks = mutableStateListOf<DesktopTask>()
    private val order = mutableStateListOf<DesktopTask>()
    val active get() = order.lastOrNull { !it.minimized }
    fun depth(task: DesktopTask) = order.indexOf(task).toFloat()

    fun open(name: String, args: List<String>?) {
        val task = tasks.find { it.name == name } ?: DesktopTask(name,args,tasks.size,profileId).also {
            tasks.add(it)
            if (name == "Firefox ESR") browserChanged(true)
        }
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
        if (tasks.remove(task) && task.name == "Firefox ESR") browserChanged(false)
        task.session.close()
    }
}

internal class DesktopState(app: android.app.Application) : androidx.lifecycle.AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("desktops", android.content.Context.MODE_PRIVATE)
    private fun stack(id: String) = WindowStack(id) { open ->
        prefs.edit().putBoolean(id, open).apply()
    }.also {
        if (prefs.getBoolean(id, false) && dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager(getApplication()).installed())
            it.open("Firefox ESR", null)
    }

    val local = stack("phone")
    val remote = stack("monitor")

    override fun onCleared() {
        (local.tasks + remote.tasks).forEach { it.session.close() }
    }
}
