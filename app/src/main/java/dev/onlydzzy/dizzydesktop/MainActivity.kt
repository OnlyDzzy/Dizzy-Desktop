package dev.onlydzzy.dizzydesktop

import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.*
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.onlydzzy.dizzydesktop.ui.*
import dev.onlydzzy.dizzydesktop.update.GitHubUpdates
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity(), DisplayManager.DisplayListener {
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private var monitor by mutableStateOf<MonitorDesktop?>(null)
    private var localSwitch: ((Boolean) -> Unit)? = null
    private val remoteWindows = WindowStack()
    private var disabled by mutableStateOf(false)
    private var listening = false

    override fun onDisplayAdded(displayId: Int) = updateDisplay()
    override fun onDisplayRemoved(displayId: Int) = updateDisplay()
    override fun onDisplayChanged(displayId: Int) = updateDisplay()

    private fun updateDisplay() {
        if (!listening) return
        val display = displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.isValid && it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }
        if (display == null) disabled = false
        if (disabled || monitor?.display?.displayId == display?.displayId) return
        disconnect()
        if (display == null) return
        val session = MonitorDesktop(this, display, remoteWindows)
        session.setOnDismissListener { if (monitor === session) monitor = null }
        try {
            session.show()
            monitor = session
        } catch (e: WindowManager.InvalidDisplayException) {
            session.dismiss()
        }
    }

    private fun disconnect() {
        val old = monitor
        monitor = null
        old?.dismiss()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val remote = monitor
        if ((event.isAltPressed || event.isCtrlPressed) && event.keyCode == KeyEvent.KEYCODE_TAB) {
            if (event.action == KeyEvent.ACTION_DOWN) (if (remote == null) localSwitch else remote.switch)?.invoke(event.isShiftPressed)
            return true
        }
        if (remote != null && !remote.editing && !event.isSystem && remote.sendKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            DizzyTheme {
                val focus = LocalFocusManager.current
                LaunchedEffect(monitor) { focus.clearFocus(force = true) }
                Box(Modifier.fillMaxSize()) {
                    DizzyWorkspace { localSwitch = it }
                    if (disabled) {
                        Button(
                            modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(8.dp),
                            onClick = {
                                disabled = false
                                updateDisplay()
                            }
                        ) { Text("На монитор") }
                    }
                }
                monitor?.let { session ->
                    key(session) { ExternalInputPanel(session) {
                        disabled = true
                        disconnect()
                    } }
                }
            }
        }
        lifecycleScope.launch { GitHubUpdates.clearObsolete(applicationContext) }
    }

    override fun onStart() {
        super.onStart()
        listening = true
        displays.registerDisplayListener(this, null)
        updateDisplay()
    }

    override fun onStop() {
        listening = false
        displays.unregisterDisplayListener(this)
        disconnect()
        super.onStop()
    }
}
