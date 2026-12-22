package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.R
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import dev.onlydzzy.dizzydesktop.runtime.DebianApp
import dev.onlydzzy.dizzydesktop.runtime.DebianPackage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.style.TextOverflow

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
internal fun RuntimeWindow(modifier: Modifier, initial: String, desktopArgs: List<String>?, russian: Boolean, toggleLayout: () -> Unit, active: Boolean, manager: DebianRuntimeManager, launchApp: (String) -> Unit, exclusive: Boolean, task: DesktopTask, stack: WindowStack) {
    if (initial == "Files") {
        ProfileBrowser(manager)
        return
    }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(manager.status()) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var commandOutput by remember { mutableStateOf<String?>(null) }
    var waylandOpen by remember { mutableStateOf(manager.installed() && initial !in listOf("Debian", "Files", "Terminal")) }
    val firefox = initial != "Links"
    var packageName by remember { mutableStateOf("") }
    var installStep by remember { mutableIntStateOf(if (manager.installed()) 3 else 1) }
    var installMessage by remember { mutableStateOf<String?>(null) }
    var apps by remember { mutableStateOf(emptyList<DebianApp>()) }
    var appCategory by remember { mutableStateOf("Все") }
    var showApps by remember { mutableStateOf(false) }
    var showCatalog by remember { mutableStateOf(false) }
    var catalogQuery by remember { mutableStateOf("") }
    var catalogCategory by remember { mutableStateOf("Все") }
    var catalogPackages by remember { mutableStateOf(emptyList<DebianPackage>()) }
    var catalogLoading by remember { mutableStateOf(false) }

    LaunchedEffect(status.installed, showApps, showCatalog) {
        if (status.installed) {
            apps = withContext(kotlinx.coroutines.Dispatchers.IO) { manager.desktopApplications() }
            if (showCatalog && catalogPackages.isEmpty()) {
                catalogPackages = listOf(
                    DebianPackage("firefox-esr", "Firefox ESR", "Интернет", "Графический браузер Firefox ESR"),
                    DebianPackage("gnome-system-monitor", "Системный монитор", "Система", "Мониторинг CPU, памяти и процессов")
                )
            }
        }
    }
    var framePresented by remember { mutableStateOf(false) }
    var keyboard by remember { mutableStateOf<(Boolean) -> Unit>({}) }
    Surface(modifier, color = Color(0xff160f24)) {
        Column(Modifier.fillMaxSize()) {
            if (waylandOpen && initial != "Firefox ESR") {
                Row(Modifier.fillMaxWidth().height(32.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    if (desktopArgs == null) TextButton(enabled = framePresented, onClick = { keyboard(true) }, contentPadding = PaddingValues(0.dp)) { Text("URL") }
                    if (firefox) TextButton(onClick = toggleLayout, contentPadding = PaddingValues(0.dp)) { Text(if (russian) "RU" else "EN") }
                    TextButton(enabled = framePresented, onClick = { keyboard(false) }, contentPadding = PaddingValues(0.dp)) { Text("Клавиши") }
                }
            }
            if (waylandOpen) {
                Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    val defaultError = stringResource(R.string.wayland_failed)
                    WaylandPreviewView(
                        Modifier.fillMaxSize(), session = task.session, resolution = stack.resolution, active = active,
                        firefox = firefox, russian = russian, desktopArgs = desktopArgs,
                        onWindowAction = { event ->
                            when (event) {
                                2 -> task.minimized = true
                                3 -> task.maximized = !task.maximized
                                4 -> stack.close(task)
                            }
                        },
                        onReady = { keyboard = it },
                        manager = manager,
                        onPresented = { framePresented = true },
                        onFailure = { message ->
                            task.clientChrome = false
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
            } else Column(
                Modifier
                    .fillMaxSize()
                    .then(if (showCatalog) Modifier else Modifier.verticalScroll(rememberScrollState()))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.debian_runtime_title), style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(showApps && !showCatalog, { showApps = true; showCatalog = false }, label = { Text("Установленные") })
                    FilterChip(showCatalog, { showApps = true; showCatalog = true }, label = { Text("Каталог") })
                    FilterChip(false, { launchApp("Files") }, label = { Text("Файлы") })
                }
                if (showCatalog && status.installed) {
                    PackageCatalog(catalogPackages, catalogLoading, catalogQuery, { catalogQuery = it }, catalogCategory, { catalogCategory = it },
                        apps.map { it.id }.toSet(), busy,
                        { packageId ->
                            busy = true; error = null
                            scope.launch {
                                try { manager.installPackage(packageId) { installMessage = it }; apps = manager.desktopApplications(); installMessage = "Установлен пакет $packageId" }
                                catch (e: Exception) { error = e.message ?: "Не удалось установить пакет" }
                                finally { busy = false }
                            }
                        },
                        { packageId ->
                            busy = true; error = null
                            scope.launch {
                                try { manager.removePackage(packageId) { installMessage = it }; apps = manager.desktopApplications(); installMessage = "Удалён пакет $packageId" }
                                catch (e: Exception) { error = e.message ?: "Не удалось удалить пакет" }
                                finally { busy = false }
                            }
                        },
                        {
                            catalogLoading = true
                            scope.launch {
                                try { catalogPackages = manager.packageCatalog() }
                                catch (e: Exception) { error = e.message ?: "Не удалось обновить список" }
                                finally { catalogLoading = false }
                            }
                        })
                }
                if (showApps && !showCatalog && status.installed) {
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
                    Button(enabled = exclusive && !status.installed && !busy, onClick = {
                        busy = true; progress = 0; error = null
                        scope.launch {
                            try { installStep = 2; status = manager.install { progress = it }; manager.ensureProfile(); installStep = 3; installMessage = "Профиль Dizzy создан" }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: Exception) { error = failure.message ?: "Debian installation failed" }
                            finally { busy = false }
                        }
                    }) { Text(stringResource(R.string.debian_install)) }
                    TextButton(enabled = exclusive && !busy && status.installed, onClick = { scope.launch { manager.remove(); status = manager.status() } }) {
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
                        launchApp("Firefox ESR")
                    }) { Text("Firefox ESR") }
                    OutlinedButton(enabled = !busy && status.installed, onClick = {
                        launchApp("Links")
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
