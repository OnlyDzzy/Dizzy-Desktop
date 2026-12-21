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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent { DizzyTheme { DizzyWorkspace() } }
        lifecycleScope.launch { GitHubUpdates.clearObsolete(applicationContext) }
    }
}
