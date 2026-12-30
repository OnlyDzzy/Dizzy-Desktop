package dev.onlydzzy.dizzydesktop.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import kotlinx.coroutines.*

private const val profileExclusions =
    "Диск C и реестр Wine, данные совместимости Proton и профиль Steam ARM64 не входят в копию. Сохранения из этих папок не переносятся."

@Composable
internal fun ProfileBackupPanel(manager: DebianRuntimeManager, exclusive: Boolean, stack: WindowStack, changed: () -> Unit, exit: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var restoring by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    fun transfer(uri: Uri, restore: Boolean) {
        if (!exclusive || busy || password.length < 10) {
            message = "Закройте остальные окна и повторите выбор файла"
            return
        }
        val secret = password.toCharArray()
        password = ""
        repeat = ""
        busy = true
        message = if (restore) "Проверяем и восстанавливаем профиль…" else "Шифруем профиль…"
        scope.launch {
            try {
                val (count, extras) = manager.transferProfile(uri, secret, restore, stack.snapshotOptions())
                if (restore && extras != null) {
                    stack.applyOptions(extras)
                    stack.peer?.applyOptions(extras)
                    apps = extras.packages.isNotEmpty()
                }
                message = when {
                    !restore -> "Копия сохранена · файлов $count · приложений в списке ${extras?.packages?.size}"
                    extras == null -> "Старая копия · восстановлен только домашний каталог"
                    else -> "Профиль восстановлен · файлов $count"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = if (restore) "Восстановление не удалось. Проверьте пароль, файл и свободное место."
                    else "Копия не создана. Проверьте доступ и свободное место. Удалите неполный файл."
            } finally {
                secret.fill(0.toChar())
                busy = false
            }
        }
    }
    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) {
        if (it != null) transfer(it, false)
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { source = it }
    if (apps) {
        RestoredApps(manager, changed, message) { apps = false }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = !busy, onClick = exit) { Text("Назад") }
            for (mode in listOf(false, true)) {
                FilterChip(restoring == mode, enabled = !busy, onClick = {
                    restoring = mode
                    password = ""
                    repeat = ""
                    message = ""
                }, label = { Text(if (mode) "Восстановить" else "Создать копию") })
            }
            TextButton(enabled = !busy, onClick = { apps = true; message = "" }) { Text("Приложения") }
        }
        if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.secondary)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            Text(
                if (restoring) "V2 заменит домашнюю папку с Games, Firefox и настройки экранов. V1 — только домашнюю папку."
                else "В копии V2 — домашняя папка с Games, оба профиля Firefox, настройки и список приложений.",
                style = MaterialTheme.typography.bodySmall
            )
            Text(profileExclusions, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        if (!busy && !exclusive) {
            Text("Закройте остальные окна на телефоне и мониторе, включая свёрнутые.")
            DisconnectedWindows(stack)
        } else if (!busy) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(password, { password = it }, Modifier.weight(1f), singleLine = true,
                    label = { Text("Пароль · от 10 знаков") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (!restoring) OutlinedTextField(repeat, { repeat = it }, Modifier.weight(1f), singleLine = true,
                    label = { Text("Повторите пароль") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
            Button(enabled = password.length >= 10 && (restoring || password == repeat), onClick = {
                focus.clearFocus()
                message = ""
                if (restoring) open.launch(arrayOf("*/*"))
                else save.launch("Dizzy-${java.time.LocalDate.now()}.dizzy")
            }) { Text(if (restoring) "Выбрать копию" else "Сохранить в Android") }
            if (!restoring && repeat.isNotEmpty() && password != repeat) Text("Пароли не совпадают")
            Text(
                if (restoring) "Используйте только свою копию. Приложения Debian устанавливаются отдельно."
                else "В копии могут остаться история Firefox и данные входа. Храните пароль отдельно.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
    source?.let { uri ->
        AlertDialog(onDismissRequest = { source = null },
            title = { Text("Заменить профиль Debian?") },
            text = {
                Text(
                    "Текущая домашняя папка, включая Games, будет заменена. Более новые файлы и сохранения в ней пропадут. Копия V2 также заменит профили Firefox и настройки экранов.\n\n$profileExclusions",
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = { TextButton(enabled = exclusive, onClick = {
                source = null
                transfer(uri, true)
            }) { Text("Заменить профиль") } },
            dismissButton = { TextButton(onClick = { source = null }) { Text("Отмена") } })
    }
}
