package dev.onlydzzy.dizzydesktop.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dev.onlydzzy.dizzydesktop.BuildConfig
import dev.onlydzzy.dizzydesktop.R
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import dev.onlydzzy.dizzydesktop.runtime.DesktopBackend
import dev.onlydzzy.dizzydesktop.runtime.runtimeAccess
import dev.onlydzzy.dizzydesktop.runtime.steamArmStartupError
import kotlinx.coroutines.*

@Composable
internal fun DiagnosticPanel(stack: WindowStack, manager: DebianRuntimeManager, exit: () -> Unit) {
    val operation by runtimeAccess.busy.collectAsState()
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = exit) { Text("Назад") }
            Text("Диагностика", style = MaterialTheme.typography.titleMedium)
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) checks@{
            if (!manager.installed()) {
                Text(operation ?: "Для проверок установите Debian через док.")
                return@checks
            }
            val enabled = operation == null
            operation?.let { Text(it) }
            Text("Тестовые приложения", style = MaterialTheme.typography.titleSmall)
            Text("При первом запуске x86-64 и Wine потребуется интернет.", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (app in DesktopLauncher.diagnostics) {
                    OutlinedButton(enabled = enabled, onClick = { stack.open(app.name, app.args) }) {
                        Text(app.name)
                    }
                }
            }
            HorizontalDivider()
            Text("Linux и графика", style = MaterialTheme.typography.titleSmall)
            val unameLabel = stringResource(R.string.debian_command_result)
            DiagnosticCheck(stringResource(R.string.debian_check), enabled) {
                unameLabel + "\n" + manager.runCommand(listOf("uname", "-a"))
            }
            val context = LocalContext.current.applicationContext
            val graphics = remember { context.getSharedPreferences("graphics", Context.MODE_PRIVATE) }
            DiagnosticCheck("Запустить тест Vulkan", enabled, graphics.getString("benchmark-${stack.profileId}", null)) {
                manager.runGraphicsBenchmark(stack.profileId)
            }
            DiagnosticCheck("Проверить x86-64 через FEX", enabled, "Первая проверка скачает FEX (3,4 МБ).") {
                manager.testFex()
            }
            HorizontalDivider()
            Text("Turnip для Adreno 8xx · эксперимент", style = MaterialTheme.typography.titleSmall)
            Text("Закройте и снова запустите приложение. Если проверка вывода не пройдёт, оно запустится на CPU.",
                style = MaterialTheme.typography.bodySmall)
            X11GpuSwitch(graphics, "x64", "Steam Linux · Vulkan через FEX", enabled)
            X11GpuSwitch(graphics, "arm64", "Приложения X11 · Vulkan и Zink", enabled)
            Text("У Firefox отдельная настройка. Прохождение теста не гарантирует, что приложение использует GPU.",
                style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            SteamArmCheck(graphics, enabled) {
                stack.open(DesktopLauncher.steamArmName, DesktopBackend.steamArm)
            }
        }
    }
}

@Composable
private fun X11GpuSwitch(graphics: SharedPreferences, abi: String, label: String, enabled: Boolean) {
    val key = "x11Gpu-$abi"
    val statusKey = "x11Status-$abi"
    var checked by remember(key) { mutableStateOf(graphics.getBoolean(key, BuildConfig.TEST_LVP)) }
    var status by remember(key) { mutableStateOf(graphics.getString(statusKey, null)) }
    DisposableEffect(graphics, key) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, changed ->
            if (changed == key) checked = prefs.getBoolean(key, BuildConfig.TEST_LVP)
            if (changed == statusKey) status = prefs.getString(statusKey, null)
        }
        graphics.registerOnSharedPreferenceChangeListener(listener)
        onDispose { graphics.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Row(Modifier.toggleable(checked, enabled = enabled, role = Role.Switch) { value ->
        graphics.edit {
            putBoolean(key, value)
            remove(statusKey)
        }
    }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
    if (checked) Text(status ?: "Проверка при следующем запуске", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun DiagnosticCheck(label: String, enabled: Boolean, initial: String? = null, check: suspend () -> String) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf(initial) }
    OutlinedButton(enabled = enabled && !running, onClick = {
        running = true
        scope.launch {
            try {
                result = check()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                result = "Ошибка проверки · ${failure.message.orEmpty().take(300)}"
            } finally {
                running = false
            }
        }
    }) { Text(label) }
    if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
    else result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun SteamArmCheck(graphics: SharedPreferences, enabled: Boolean, launch: () -> Unit) {
    Text("Steam ARM64", style = MaterialTheme.typography.titleSmall)
    val error by produceState<String?>("Проверяем совместимость Steam ARM64…") {
        value = withContext(Dispatchers.IO) { steamArmStartupError() }
    }
    if (error != null) {
        Text(error.orEmpty(), style = MaterialTheme.typography.bodySmall)
        return
    }
    var gpu by remember { mutableStateOf(graphics.getBoolean("armUseGpu", true)) }
    var status by remember { mutableStateOf(graphics.getString("steamArmStatus", null)) }
    var confirm by remember { mutableStateOf(false) }
    DisposableEffect(graphics) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == "armUseGpu") gpu = prefs.getBoolean(key, true)
            if (key == "steamArmStatus") status = prefs.getString(key, null)
        }
        graphics.registerOnSharedPreferenceChangeListener(listener)
        onDispose { graphics.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Text("Песочница CEF не подтверждена. Не вводите данные аккаунта.",
        color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = enabled, onClick = { confirm = true }) { Text("Steam ARM64 · тест") }
        TextButton(onClick = { graphics.edit().putBoolean("armUseGpu", !gpu).apply() }) {
            Text(if (gpu) "GPU · Авто" else "Только CPU")
        }
    }
    Text("Выбор графики действует со следующего запуска.", style = MaterialTheme.typography.bodySmall)
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Проверить Steam ARM64 без входа?") },
        text = {
            Text("Защита встроенного браузера Steam (песочница CEF) не подтверждена. Не вводите логин, пароль или код и не сканируйте QR-код.\n\nТест использует отдельный профиль. Первая загрузка займёт около 550 МиБ.",
                Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            TextButton(enabled = enabled, onClick = {
                confirm = false
                launch()
            }) { Text("Запустить тест") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } }
    )
}
