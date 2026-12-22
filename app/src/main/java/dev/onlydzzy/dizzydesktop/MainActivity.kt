package dev.onlydzzy.dizzydesktop

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import dev.onlydzzy.dizzydesktop.ui.DizzyTheme
import dev.onlydzzy.dizzydesktop.ui.DizzyWorkspace
import dev.onlydzzy.dizzydesktop.update.GitHubUpdates
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    internal var switchWindow: ((Boolean) -> Unit)? = null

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
        setContent { DizzyTheme { DizzyWorkspace(this@MainActivity) } }
        lifecycleScope.launch { GitHubUpdates.clearObsolete(applicationContext) }
    }
}
