package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.R
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun RuntimeWindow(modifier: Modifier, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val manager = remember { DebianRuntimeManager(context) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(manager.status()) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var commandOutput by remember { mutableStateOf<String?>(null) }
    var wayland by remember { mutableStateOf(manager.waylandStatus()) }
    Surface(modifier, shape = CutCornerShape(topEnd = 16.dp, bottomStart = 16.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)) {
        Column(Modifier.fillMaxSize()) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.linux_runtime), color = MaterialTheme.colorScheme.secondary)
                    TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
                }
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.debian_runtime_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.debian_runtime_description))
                Text(if (status.installed) stringResource(R.string.debian_installed, status.sizeBytes / 1_048_576) else stringResource(R.string.debian_not_installed))
                Text(stringResource(R.string.wayland_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.wayland_description))
                Text(
                    if (wayland.prepared) stringResource(R.string.wayland_prepared, wayland.socketPath ?: "wayland-0")
                    else stringResource(R.string.wayland_not_prepared),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (busy) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            commandOutput?.let {
                Text(stringResource(R.string.debian_command_result), style = MaterialTheme.typography.labelLarge)
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy, onClick = {
                        busy = true; progress = 0; error = null
                        scope.launch {
                            try { status = manager.install { progress = it } }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: Exception) { error = failure.message ?: "Debian installation failed" }
                            finally { busy = false }
                        }
                    }) { Text(stringResource(R.string.debian_install)) }
                    TextButton(enabled = !busy && status.installed, onClick = { scope.launch { manager.remove(); status = manager.status() } }) {
                        Text(stringResource(R.string.debian_remove))
                    }
                OutlinedButton(enabled = !busy && status.installed, onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try { commandOutput = manager.runCommand(listOf("uname", "-a")) }
                        catch (failure: Exception) { error = failure.message ?: "Linux command failed" }
                        finally { busy = false }
                    }
                }) { Text(stringResource(R.string.debian_check)) }
                OutlinedButton(enabled = !busy && status.installed, onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try { wayland = manager.prepareWayland() }
                        catch (failure: Exception) { error = failure.message ?: "Wayland session preparation failed" }
                        finally { busy = false }
                    }
                }) { Text(stringResource(R.string.wayland_prepare)) }
                }
                Text(stringResource(R.string.debian_not_running_yet), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
