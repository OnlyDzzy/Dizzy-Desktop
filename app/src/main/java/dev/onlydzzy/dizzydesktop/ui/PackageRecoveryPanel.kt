package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import dev.onlydzzy.dizzydesktop.runtime.PackageHealth
import kotlinx.coroutines.*

@Composable
internal fun PackageRecoveryPanel(manager: DebianRuntimeManager, exit: () -> Unit, changed: () -> Unit) {
    var health by remember { mutableStateOf<PackageHealth?>(null) }
    var message by remember { mutableStateOf("Проверяем пакеты Debian…") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var confirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun checkPackages(expected: List<String>? = null) {
        busy = true
        error = null
        health = null
        message = if (expected == null) "Проверяем пакеты Debian…" else "Завершаем настройку…"
        try {
            val result = if (expected == null) manager.packageHealth()
                else manager.configurePending(expected)
            health = result
            message = when {
                result.pending.isNotEmpty() -> "Ожидают настройки · ${result.pending.size}"
                !result.healthy -> "dpkg обнаружил проблемы. Автоматическая настройка недоступна."
                expected != null -> "Настройка завершена. Проверка dpkg пройдена."
                else -> "Проверка dpkg пройдена. Настройка не требуется."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Не удалось проверить пакеты"
            message = "Повторите проверку пакетов Debian"
        } finally {
            busy = false
            if (expected != null) changed()
        }
    }

    LaunchedEffect(Unit) { checkPackages() }
    val pending = health?.pending.orEmpty()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Восстановление пакетов", style = MaterialTheme.typography.titleMedium)
        Text(message, color = MaterialTheme.colorScheme.secondary)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!busy) {
            Row {
                TextButton(onClick = exit) { Text("Назад") }
                if (pending.isNotEmpty()) Button(onClick = { confirm = true }) { Text("Завершить настройку") }
                else OutlinedButton(onClick = { scope.launch { checkPackages() } }) { Text("Проверить снова") }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (pending.isNotEmpty()) Text(pending.joinToString())
        health?.audit?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Завершить настройку?") },
        text = { Text("Debian выполнит сценарии настройки всех ожидающих пакетов. Переустановка системы не требуется.") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            scope.launch { checkPackages(pending) }
        }) { Text("Продолжить") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } }
    )
}
