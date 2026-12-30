package dev.onlydzzy.dizzydesktop.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.conflate
import org.json.JSONArray
import org.json.JSONObject

internal class DesktopState(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("desktops", Context.MODE_PRIVATE)
    val local = WindowStack("phone")
    val remote = WindowStack("monitor")
    private val screens = listOf(local, remote)

    init {
        local.peer = remote
        remote.peer = local
        viewModelScope.launch {
            val manager = DebianRuntimeManager(app)
            val layout = runCatching { JSONObject(prefs.getString("layout", "{}")!!) }.getOrDefault(JSONObject())
            val installed = manager.installed()
            val apps = if (installed) withContext(Dispatchers.IO) { manager.desktopApps() } else emptyMap()
            for (stack in screens) {
                val saved = layout.optJSONObject(stack.profileId)
                if (saved != null) stack.load(saved, installed, apps)
                else if (installed && prefs.getBoolean(stack.profileId, false)) stack.open("Firefox ESR", null)
            }
            val restored = withContext(Dispatchers.IO) { manager.pendingSettings() }
            if (restored != null) screens.forEach { it.applyOptions(restored) }
            // Write both displays together so a transfer cannot duplicate a process after restart.
            var pending = restored != null
            snapshotFlow {
                JSONObject().apply { screens.forEach { put(it.profileId, it.save()) } }.toString() to screens.any { it.restoredSettings }
            }.conflate().collect {
                val edit = prefs.edit().putString("layout", it.first)
                if (pending || it.second) {
                    if (withContext(Dispatchers.IO) { edit.commit() }) {
                        manager.settingsApplied()
                        pending = false
                        screens.forEach { it.restoredSettings = false }
                    }
                } else edit.apply()
                delay(120) // Coalesce continuous resizing and dragging.
            }
        }
    }

    private fun WindowStack.save() = JSONObject().apply {
        put("monitorWidget", showMonitor)
        put("assistant", showAssistant)
        put("keepAwake", keepAwake)
        put("russian", russian)
        put("space", space)
        put("scale", scale)
        put("resolution", resolution)
        put("windows", JSONArray().apply {
            for (task in ordered()) put(JSONObject().apply {
                put("name", task.name)
                put("profile", task.profileId)
                put("space", task.space)
                put("slot", task.slot)
                put("max", task.maximized)
                put("min", task.minimized)
                task.bounds?.let { put("bounds", JSONArray(listOf(it.x,it.y,it.width,it.height))) }
            })
        })
    }

    private fun WindowStack.load(saved: JSONObject, installed: Boolean, apps: Map<String,List<String>>) {
        showMonitor = saved.optBoolean("monitorWidget", true)
        showAssistant = saved.optBoolean("assistant", true)
        keepAwake = saved.optBoolean("keepAwake")
        russian = saved.optBoolean("russian")
        space = saved.optInt("space", 1).coerceIn(1,3)
        scale = saved.optInt("scale", 100).coerceIn(75,125)
        resolution = saved.optInt("resolution", 100).coerceIn(75,125)
        val windows = saved.optJSONArray("windows") ?: return
        for (i in 0 until windows.length()) {
            val item = windows.optJSONObject(i) ?: continue
            val name = DesktopLauncher.restoredName(item.optString("name")) ?: continue
            if (!installed && name != "Устройство" || tasks.any { it.name == name }) continue
            // Resolve executable arguments again from installed desktop entries.
            val args = when (name) {
                "Steam","Firefox ESR","Files","Links","Debian","Устройство" -> null
                else -> apps[name] ?: continue
            }
            val profile = item.optString("profile").takeIf { it == "phone" || it == "monitor" } ?: profileId
            val task = DesktopTask(name,args,item.optInt("slot",i),profile)
            task.space = item.optInt("space",1).coerceIn(1,3)
            task.maximized = item.optBoolean("max")
            task.minimized = item.optBoolean("min")
            item.optJSONArray("bounds")?.let { a ->
                val values = List(4) { a.optDouble(it).toFloat() }
                if (values.all { it.isFinite() }) task.bounds = WindowBounds(values[0],values[1],values[2],values[3])
            }
            restore(task)
        }
        if (tasks.isNotEmpty()) received++
    }

    override fun onCleared() {
        screens.forEach { stack -> stack.tasks.forEach { it.session.close() } }
    }
}
