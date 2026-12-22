package dev.onlydzzy.dizzydesktop

import android.os.Bundle
import android.hardware.display.DisplayManager
import android.view.Display
import android.app.Presentation
import android.view.Gravity
import android.widget.TextView
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import dev.onlydzzy.dizzydesktop.ui.DizzyTheme
import dev.onlydzzy.dizzydesktop.ui.DizzyWorkspace
import dev.onlydzzy.dizzydesktop.ui.ExternalInputPanel
import dev.onlydzzy.dizzydesktop.update.GitHubUpdates
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    internal var switchWindow: ((Boolean) -> Unit)? = null
    internal var externalInput: ((String) -> Unit)? = null
    internal var externalConnected by androidx.compose.runtime.mutableStateOf(false)
    private var externalPresentation: Presentation? = null
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = updateExternalDisplay()
        override fun onDisplayRemoved(displayId: Int) = updateExternalDisplay()
        override fun onDisplayChanged(displayId: Int) = Unit
    }

    private fun updateExternalDisplay() {
        val manager = getSystemService(DisplayManager::class.java)
        val display = manager.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
        externalPresentation?.dismiss()
        externalConnected = display != null
        externalPresentation = display?.let { ExternalDesktopPresentation(this, it).also { presentation -> presentation.show() } }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if ((event.isAltPressed || event.isCtrlPressed) && event.keyCode == android.view.KeyEvent.KEYCODE_TAB) {
            val switch = switchWindow ?: return super.dispatchKeyEvent(event)
            if (event.action == android.view.KeyEvent.ACTION_DOWN) switch(event.isShiftPressed)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent { DizzyTheme { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) { DizzyWorkspace(this@MainActivity); if (externalConnected) ExternalInputPanel() } } }
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, null)
        updateExternalDisplay()
        lifecycleScope.launch { GitHubUpdates.clearObsolete(applicationContext) }
    }

    override fun onDestroy() {
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        externalPresentation?.dismiss()
        super.onDestroy()
    }
}

private class ExternalDesktopPresentation(context: android.content.Context, display: Display) : Presentation(context, display) {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val view = TextView(context).apply {
            text = "// Dizzy Desktop\n\nВнешний рабочий стол подключён\nТелефон используется как тачпад и клавиатура"
            textSize = 24f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(22, 15, 36))
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }
        setContentView(view)
    }
}
