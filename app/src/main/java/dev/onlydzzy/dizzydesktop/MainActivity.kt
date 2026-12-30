package dev.onlydzzy.dizzydesktop

import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.*
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.onlydzzy.dizzydesktop.ui.*
import dev.onlydzzy.dizzydesktop.update.GitHubUpdates
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity(), DisplayManager.DisplayListener {
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private var monitor by mutableStateOf<MonitorDesktop?>(null)
    private var localSwitch: ((Boolean) -> Unit)? = null
    private val desktops by lazy { androidx.lifecycle.ViewModelProvider(this)[DesktopState::class.java] }
    private var disabled by mutableStateOf(false)
    private var phone by mutableStateOf(PhoneMode.PAD)
    private var mouseRemote by mutableStateOf(true)
    private val mouseTarget get() = monitor?.takeIf { mouseRemote }
    private lateinit var container: FrameLayout
    private var listening = false

    private fun connectWorkspaces(connected: Boolean) {
        desktops.local.destination = if (connected) desktops.remote else null
        desktops.remote.destination = if (connected) desktops.local else null
        desktops.local.onReceive = if (connected) ({ phone = PhoneMode.DESKTOP }) else ({})
    }

    override fun onDisplayAdded(displayId: Int) = updateDisplay()
    override fun onDisplayRemoved(displayId: Int) = updateDisplay()
    override fun onDisplayChanged(displayId: Int) = updateDisplay()

    private fun updateDisplay() {
        if (!listening) return
        val display = displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.isValid && it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }
        if (display == null && monitor?.display?.isValid == true && monitor?.display?.state == Display.STATE_OFF) return
        if (display == null) disabled = false
        if (disabled || monitor?.display?.displayId == display?.displayId) return
        disconnect()
        if (display == null) return
        val session = MonitorDesktop(this, display, desktops.remote)
        session.setOnDismissListener { if (monitor === session) disconnect() }
        try {
            session.show()
            phone = PhoneMode.PAD
            mouseRemote = true
            monitor = session
            connectWorkspaces(true)
        } catch (e: WindowManager.InvalidDisplayException) {
            session.dismiss()
        }
    }

    private fun disconnect() {
        val old = monitor
        monitor = null
        if (old != null) connectWorkspaces(false)
        old?.dismiss()
    }

    private fun handleDesktopKey(event: KeyEvent): Boolean {
        val remote = mouseTarget
        if ((event.isAltPressed || event.isCtrlPressed) && event.keyCode == KeyEvent.KEYCODE_TAB) {
            if (event.action == KeyEvent.ACTION_DOWN) (if (remote == null) localSwitch else remote.switch)?.invoke(event.isShiftPressed)
            return true
        }
        return remote != null && !remote.editing && !event.isSystem && remote.sendKey(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        container = object : FrameLayout(this) {
            // Handle desktop shortcuts before the focused Compose or Linux view consumes Tab.
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                handleDesktopKey(event) || super.dispatchKeyEvent(event)

            override fun dispatchCapturedPointerEvent(event: MotionEvent): Boolean =
                mouseTarget?.mouse(event, captured = true) ?: super.dispatchCapturedPointerEvent(event)
        }
        container.isFocusableInTouchMode = true
        container.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        val content = ComposeView(this)
        container.addView(content)
        setContentView(container)
        content.setContent {
            DizzyTheme {
                val focus = LocalFocusManager.current
                val keyboard = LocalSoftwareKeyboardController.current
                LaunchedEffect(monitor, phone) {
                    focus.clearFocus(force = true)
                    keyboard?.hide()
                    if (monitor != null) container.requestFocus()
                }
                LaunchedEffect(monitor, mouseRemote) { syncMouse() }
                Box(Modifier.fillMaxSize()) {
                    val session = monitor
                    Column(Modifier.fillMaxSize()) {
                        if (session != null) {
                            PhoneControls(phone, mouseRemote, { phone = it }, {
                                session.release(cancel = true)
                                mouseRemote = !mouseRemote
                            }) {
                                disabled = true
                                disconnect()
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            DizzyWorkspace(desktops.local) { localSwitch = it }
                            if (session != null) key(session) {
                                when (phone) {
                                    PhoneMode.PAD -> ExternalInputPanel(session) { phone = PhoneMode.DESKTOP }
                                    PhoneMode.STATS -> PhoneStats(session) { phone = PhoneMode.PAD }
                                    PhoneMode.DESKTOP -> Unit
                                }
                            }
                        }
                    }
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
            }
        }
        lifecycleScope.launch { GitHubUpdates.clearObsolete(applicationContext) }
    }

    private fun syncMouse() {
        if (mouseTarget != null && hasWindowFocus()) {
            if (!container.hasFocus()) container.requestFocus()
            container.requestPointerCapture()
        } else container.releasePointerCapture()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) monitor?.release(cancel = true)
        if (::container.isInitialized) syncMouse()
    }

    // Some devices still deliver absolute mouse events when capture is unavailable.
    private fun forwardMouse(event: MotionEvent): Boolean {
        val target = mouseTarget ?: return false
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE) ||
            event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE) return false
        val view = window.decorView
        if (view.width <= 0 || view.height <= 0) return false
        return target.mouse(event, false, event.x / view.width, event.y / view.height)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent) =
        forwardMouse(event) || super.dispatchGenericMotionEvent(event)

    override fun dispatchTouchEvent(event: MotionEvent) =
        forwardMouse(event) || super.dispatchTouchEvent(event)

    override fun onStart() {
        super.onStart()
        if (!listening) {
            listening = true
            displays.registerDisplayListener(this, null)
        }
        updateDisplay()
    }

    override fun onDestroy() {
        listening = false
        displays.unregisterDisplayListener(this)
        disconnect()
        super.onDestroy()
    }
}
