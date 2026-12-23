package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import kotlinx.coroutines.*

@Composable
internal fun RestoredApps(manager: DebianRuntimeManager, changed: () -> Unit, initial: String, exit: () -> Unit) {
    var packages by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var message by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(true) }
    var pending by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    suspend fun refresh(id: String? = null) {
        busy = true
        try {
            if (id != null) {
                manager.installPackage(id) { step -> withContext(Dispatchers.Main) { message = step } }
                message = "Установлено · $id"
                changed()
            }
            packages = manager.savedApps()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = e.message ?: "Не удалось получить пакеты Debian"
        } finally { busy = false }
    }
    LaunchedEffect(Unit) { refresh() }
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = exit, enabled = !busy) { Text("Назад") }
            Text("Приложения из копии · ${packages.size}")
        }
        if (message.isNotEmpty()) Text(message, maxLines = 2, color = MaterialTheme.colorScheme.secondary)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!busy && packages.isEmpty()) Text("Восстановите копию со списком приложений.")
        if (!manager.installed()) Text("Сначала установите Debian.")
        LazyColumn(Modifier.weight(1f)) {
            items(packages.keys.toList(), key = { it }) { id ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(id, Modifier.weight(1f))
                    if (packages[id] == true) Text("Установлено")
                    else Button(enabled = !busy && manager.installed(), onClick = { pending = id }) {
                        Text("Установить")
                    }
                }
            }
        }
    }
    pending?.let { id ->
        AlertDialog(onDismissRequest = { pending = null },
            title = { Text("Установить $id?") },
            text = { Text("Из репозитория Debian будут загружены доступная версия и её зависимости.") },
            confirmButton = { TextButton(onClick = {
                pending = null
                scope.launch { refresh(id) }
            }) { Text("Продолжить") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Отмена") } })
    }
}
