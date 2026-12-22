package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.R
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import dev.onlydzzy.dizzydesktop.runtime.DebianApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun StepRow(number: Int, active: Int, label: String) {
    val color = when {
        number < active -> MaterialTheme.colorScheme.primary
        number == active -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text("$number  $label", color = color, style = MaterialTheme.typography.labelLarge)
}

@Composable
internal fun RuntimeWindow(modifier: Modifier, initial: String, desktopArgs: List<String>?, russian: Boolean, toggleLayout: () -> Unit, onExpand: (Boolean) -> Unit, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val manager = remember { DebianRuntimeManager(context) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(manager.status()) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var commandOutput by remember { mutableStateOf<String?>(null) }
    var waylandOpen by remember { mutableStateOf(manager.installed() && initial !in listOf("Debian", "Files", "Terminal")) }
    var firefox by remember { mutableStateOf(initial != "Links") }
    DisposableEffect(waylandOpen, firefox) {
        onExpand(waylandOpen && firefox)
        onDispose { onExpand(false) }
    }
    var packageName by remember { mutableStateOf("") }
    var installStep by remember { mutableIntStateOf(if (manager.installed()) 3 else 1) }
    var installMessage by remember { mutableStateOf<String?>(null) }
    var apps by remember { mutableStateOf(emptyList<DebianApp>()) }
    var appCategory by remember { mutableStateOf("Все") }
    var showApps by remember { mutableStateOf(false) }
    var showFiles by remember { mutableStateOf(initial == "Files") }
    LaunchedEffect(status.installed, showApps) { if (status.installed) apps = withContext(kotlinx.coroutines.Dispatchers.IO) { manager.desktopApplications() } }
    var framePresented by remember { mutableStateOf(false) }
    var keyboard by remember { mutableStateOf<(Boolean) -> Unit>({}) }
    Surface(modifier, shape = CutCornerShape(topEnd = 16.dp, bottomStart = 16.dp), border = BorderStroke(1.dp, Color(0xFFFF43D0)), color = Color(0xEE160B28)) {
        Column(Modifier.fillMaxSize()) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (waylandOpen) {
                        TextButton(onClick = { if (initial == "Debian") waylandOpen = false else onClose() }) { Text(stringResource(R.string.wayland_stop)) }
                        TextButton(enabled = framePresented, onClick = { keyboard(true) }) { Text("URL") }
                        if (firefox) TextButton(onClick = toggleLayout) { Text(if (russian) "RU" else "EN") }
                        TextButton(enabled = framePresented, onClick = { keyboard(false) }) { Text("Клавиши") }
                    } else Text(stringResource(R.string.linux_runtime), color = MaterialTheme.colorScheme.secondary)
                    TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
                }
            }
            if (waylandOpen) {
                Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    val defaultError = stringResource(R.string.wayland_failed)
                    WaylandPreviewView(
                        if (firefox) Modifier.aspectRatio(16f / 9f) else Modifier.fillMaxSize(),
                        firefox = firefox, russian = russian, desktopArgs = desktopArgs,
                        onReady = { keyboard = it },
                        manager = manager,
                        onPresented = { framePresented = true },
                        onFailure = { message ->
                            waylandOpen = false
                            error = message ?: defaultError
                        },
                    )
                    if (!framePresented) {
                        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
                            Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                CircularProgressIndicator()
                                Text(if (desktopArgs != null) "Запуск $initial…" else if (firefox) "Запуск Firefox ESR…" else "Запуск Links…", Modifier.padding(12.dp))
                            }
                        }
                    }
                }
            } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.debian_runtime_title), style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(showApps, { showApps = true; showFiles = false }, label = { Text("Приложения") })
                    FilterChip(showFiles, { showFiles = true; showApps = false }, label = { Text("Файлы") })
                }
                if (showApps && status.installed) {
                    val categories = listOf("Все") + apps.map { it.category }.distinct().sorted()
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.forEach { category -> FilterChip(appCategory == category, { appCategory = category }, label = { Text(category) }) }
                    }
                    apps.filter { appCategory == "Все" || it.category == appCategory }.forEach { app ->
                        ListItem(headlineContent = { Text(app.name) }, supportingContent = { Text(app.category) },
                            trailingContent = { TextButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch { try { manager.removePackage(app.id) { installMessage = it }; apps = manager.desktopApplications() } catch (e: Exception) { error = e.message } finally { busy = false } }
                            }) { Text("Удалить") } })
                    }
                }
                if (showFiles && status.installed) {
                    Text("/home/dizzy", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
                    manager.profileFiles().forEach { file -> ListItem(headlineContent = { Text(if (file.directory) "▣ ${file.name}" else file.name) }, supportingContent = { if (!file.directory) Text("${file.size} байт") }) }
                }
                if (!status.installed) {
                    Text("Dizzy Desktop Shell", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
                    StepRow(1, installStep, "Подготовить Debian ARM64")
                    StepRow(2, installStep, "Распаковать системную среду")
                    StepRow(3, installStep, "Создать профиль пользователя")
                    Text(stringResource(R.string.debian_runtime_description))
                }
                if (status.installed) StepRow(3, 3, "Профиль Dizzy готов · /home/dizzy")
                installMessage?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
                Text(if (status.installed) stringResource(R.string.debian_installed, status.sizeBytes / 1_048_576) else stringResource(R.string.debian_not_installed))
                if (status.installed) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        OutlinedTextField(packageName, { packageName = it }, Modifier.weight(1f), singleLine = true,
                            label = { Text("Пакет Debian") }, placeholder = { Text("Например, galculator") })
                        TextButton(enabled = !busy && packageName.isNotBlank(), onClick = {
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    manager.installPackage(packageName.trim()) { installMessage = it }
                                    commandOutput = "Пакет установлен"
                                    packageName = ""
                                } catch (e: Exception) { error = e.message }
                                finally { busy = false }
                            }
                        }) { Text("Установить") }
                    }
                }
                if (busy) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy, onClick = {
                        busy = true; progress = 0; error = null
                        scope.launch {
                            try { installStep = 2; status = manager.install { progress = it }; manager.ensureProfile(); installStep = 3; installMessage = "Профиль Dizzy создан" }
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
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: Exception) { error = failure.message ?: "Linux command failed" }
                            finally { busy = false }
                        }
                    }) { Text(stringResource(R.string.debian_check)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(enabled = !busy && status.installed, onClick = {
                        error = null
                        firefox = true
                        framePresented = false
                        waylandOpen = true
                    }) { Text("Firefox ESR") }
                    OutlinedButton(enabled = !busy && status.installed, onClick = {
                        firefox = false
                        error = null
                        framePresented = false
                        waylandOpen = true
                    }) { Text(stringResource(R.string.wayland_start)) }
                }
                commandOutput?.let {
                    Text(stringResource(R.string.debian_command_result), style = MaterialTheme.typography.labelLarge)
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
