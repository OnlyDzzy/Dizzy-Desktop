package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import dev.onlydzzy.dizzydesktop.runtime.DesktopBackend
import dev.onlydzzy.dizzydesktop.runtime.SteamProgress
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.R
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import dev.onlydzzy.dizzydesktop.runtime.DebianApp
import dev.onlydzzy.dizzydesktop.runtime.runtimeAccess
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
internal fun RuntimeWindow(modifier: Modifier, initial: String, desktopArgs: List<String>?, russian: Boolean, toggleLayout: () -> Unit, active: Boolean, manager: DebianRuntimeManager, launchApp: (String) -> Unit, exclusive: Boolean, task: DesktopTask, stack: WindowStack, updateApps: (Map<String,List<String>>) -> Unit) {
    if (initial == "Files" || initial == "Steam") {
        ProfileBrowser(manager, initial == "Steam", active) { args -> stack.open(if (args == DesktopBackend.steamArm) "Steam ARM64" else if (args == DesktopBackend.steamLinux) "Steam Linux" else if (DesktopBackend.isProton(args)) args.last().substringAfterLast('/') + " · Proton" else args.last().substringAfterLast('/') + " · Wine", args) }
        return
    }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val operation by runtimeAccess.busy.collectAsState()
    var status by remember { mutableStateOf(manager.quickStatus()) }
    var confirmRemove by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var commandOutput by remember { mutableStateOf<String?>(null) }
    var waylandOpen by remember { mutableStateOf(manager.installed() && initial !in listOf("Debian", "Files", "Terminal")) }
    val firefox = initial != "Links"
    var installStep by remember { mutableIntStateOf(if (manager.installed()) 3 else 1) }
    var installMessage by remember { mutableStateOf<String?>(null) }
    var apps by remember { mutableStateOf(emptyList<DebianApp>()) }
    var appCategory by remember { mutableStateOf("Все") }
    var showApps by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf(false) }
    var showCatalog by remember { mutableStateOf(false) }
    var refreshApps by remember { mutableIntStateOf(0) }
    LaunchedEffect(operation, refreshApps, showCatalog) {
        if (initial in listOf("Debian", "Terminal") && operation == null && !showCatalog) {
            status = withContext(kotlinx.coroutines.Dispatchers.IO) { manager.status() }
        }
    }
    LaunchedEffect(status.installed, showApps, refreshApps) {
        if (status.installed && showApps) {
            apps = withContext(kotlinx.coroutines.Dispatchers.IO) { manager.desktopApplications() }
            updateApps(apps.associate { it.name to it.exec })
        }
    }
    var framePresented by remember { mutableStateOf(false) }
    var hasUpdaterFrame by remember { mutableStateOf(false) }
    var keyboard by remember { mutableStateOf<(Boolean) -> Unit>({}) }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text(if (status.cleanupPending) "Завершить удаление Debian?" else "Удалить среду Debian?") },
        text = {
            Text("Будут удалены система Debian, установленные пакеты, изменения системных файлов и распакованные компоненты Firefox и графики.\n\nДомашняя папка, игры и профили Firefox сохранятся. Для запуска Linux потребуется заново установить Debian.")
        },
        confirmButton = {
            TextButton(enabled = exclusive && !busy && operation == null, onClick = {
                confirmRemove = false
                if (!stack.isOnlyWindow(task) || busy || runtimeAccess.busy.value != null) return@TextButton
                busy = true
                error = null
                installMessage = null
                scope.launch {
                    try {
                        manager.remove()
                        commandOutput = null
                        showApps = false
                        apps = emptyList()
                        updateApps(emptyMap())
                        installStep = 1
                        installMessage = "Среда Debian удалена. Профиль сохранён."
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = "Не удалось завершить удаление Debian. ${e.message.orEmpty().take(180)}"
                    } finally {
                        status = manager.quickStatus()
                        busy = false
                    }
                }
            }) { Text("Удалить Debian") }
        },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Отмена") } },
    )
    Surface(modifier, color = Color(0xff160f24)) {
        Column(Modifier.fillMaxSize()) {
            if (waylandOpen && initial != "Firefox ESR" && !DesktopBackend.shellControls(desktopArgs)) {
                Row(Modifier.fillMaxWidth().height(32.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    if (desktopArgs == null) TextButton(enabled = framePresented, onClick = { keyboard(true) }, contentPadding = PaddingValues(0.dp)) { Text("URL") }
                    if (firefox) TextButton(onClick = toggleLayout, contentPadding = PaddingValues(0.dp)) { Text(if (russian) "RU" else "EN") }
                    TextButton(enabled = framePresented, onClick = { keyboard(false) }, contentPadding = PaddingValues(0.dp)) { Text("Клавиши") }
                }
            }
            if (waylandOpen && desktopArgs == DesktopBackend.wevArgs) {
                Text(task.session.wevEvent, Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    color = Color(0xff62f5d4), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            }
            if (DesktopBackend.isSteam(desktopArgs) && error != null) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Text("Steam не запустился", style = MaterialTheme.typography.titleLarge)
                    Text(error.orEmpty(), Modifier.padding(vertical = 8.dp))
                    Button(onClick = {
                        stack.close(task)
                        stack.open(initial, desktopArgs)
                    }) { Text("Повторить запуск") }
                }
            } else if (waylandOpen) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) {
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
                        onUpdaterFrame = { hasUpdaterFrame = it },
                        onFailure = { message ->
                            val reason = message ?: defaultError
                            android.util.Log.w("DizzyWindow", "$initial: $reason")
                            if (DesktopBackend.isSteam(desktopArgs)) {
                                error = reason.takeLast(500)
                            } else {
                                android.widget.Toast.makeText(appContext, reason, android.widget.Toast.LENGTH_LONG).show()
                                stack.close(task)
                            }
                        },
                    )
                    if (!framePresented && DesktopBackend.isSteam(desktopArgs)) {
                        val progress = task.session.steamStage
                        if (desktopArgs == DesktopBackend.steamArm || !progress.nativeWindow || !hasUpdaterFrame) SteamLoading(progress)
                    } else if (!framePresented) {
                        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
                            Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                if (!DesktopBackend.isWine(desktopArgs)) CircularProgressIndicator()
                                Text(if (desktopArgs == DesktopBackend.orbitArgs) "Star Catch · Wine + DXVK и программный Vulkan. Первая загрузка до 200 МБ, подготовка займёт несколько минут." else if (desktopArgs?.lastOrNull()?.startsWith("/home/dizzy/Games/") == true) "Запуск Wine и FEX · первый запуск требует интернета, Steam скачает клиент. Устанавливайте игры на диск G:" else if (DesktopBackend.isWine(desktopArgs)) "Запуск Wine и FEX… При первой подготовке потребуется около 125 МБ трафика и несколько минут. Диск C и настройки сохраняются." else if (desktopArgs == DesktopBackend.wevArgs) "Подготовка wev и FEX… При первом запуске потребуется интернет (10,2 МБ)." else if (desktopArgs != null) "Запуск $initial…" else if (firefox) "Запуск Firefox ESR…" else "Запуск Links…", Modifier.padding(12.dp))
                            }
                        }
                    }
                }
            } else if (!profile && operation != null) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(operation.orEmpty())
                    if (busy && installStep == 2 && progress < 100) {
                        LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth())
                    } else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            } else if (profile) {
                ProfileBackupPanel(manager, exclusive, stack, { refreshApps++ }) { profile = false }
            } else if (recovery && status.installed) {
                PackageRecoveryPanel(manager, { recovery = false }, { refreshApps++ })
            } else if (showCatalog && status.installed) {
                PackageCatalog(manager, { showCatalog = false }, { refreshApps++ })
            } else Column(
                Modifier
                    .fillMaxSize()
                    .then(if (showCatalog) Modifier else Modifier.verticalScroll(rememberScrollState()))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.debian_runtime_title), style = MaterialTheme.typography.titleLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(showApps && !showCatalog, { showApps = true; showCatalog = false }, label = { Text("Установленные") })
                    FilterChip(showCatalog,enabled = !busy && status.installed,onClick = { showApps = true; showCatalog = true }, label = { Text("Каталог") })
                    FilterChip(false, { profile = true }, enabled = !busy, label = { Text("Профиль") })
                    if (status.installed) FilterChip(false, { recovery = true }, enabled = !busy,
                        label = { Text("Восстановление") })
                    FilterChip(false, { launchApp("Files") }, label = { Text("Файлы") })
                }
                if (showApps && !showCatalog && status.installed) {
                    val categories = listOf("Все") + apps.map { it.category }.distinct().sorted()
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.forEach { category -> FilterChip(appCategory == category, { appCategory = category }, label = { Text(category) }) }
                    }
                    apps.filter { appCategory == "Все" || it.category == appCategory }.forEach { app ->
                        ListItem(headlineContent = { Text(app.name) }, supportingContent = { Text(app.category) },
                            trailingContent = { TextButton(onClick = { launchApp(app.name) }) { Text("Открыть") } })
                    }
                }
                if (status.cleanupPending) {
                    Text("Удаление Debian прервано. Завершите очистку перед новой установкой.")
                } else if (!status.installed) {
                    Text("Dizzy Desktop Shell", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
                    StepRow(1, installStep, "Подготовить Debian ARM64")
                    StepRow(2, installStep, "Распаковать системную среду")
                    StepRow(3, installStep, "Создать профиль пользователя")
                    Text(stringResource(R.string.debian_runtime_description))
                }
                if (status.installed) StepRow(3, 3, "Профиль Dizzy готов · /home/dizzy")
                installMessage?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
                if (!status.installed || status.sizeBytes > 0) Text(if (status.installed) stringResource(R.string.debian_installed, status.sizeBytes / 1_048_576) else stringResource(R.string.debian_not_installed))
                if (busy) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!exclusive) DisconnectedWindows(stack)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = exclusive && !status.installed && !status.cleanupPending && !busy, onClick = {
                        busy = true; progress = 0; error = null
                        scope.launch {
                            try { installStep = 2; status = manager.install { progress = it }; installStep = 3; installMessage = "Профиль Dizzy готов" }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: Exception) { error = failure.message ?: "Debian installation failed" }
                            finally { busy = false }
                        }
                    }) { Text(stringResource(R.string.debian_install)) }
                    TextButton(enabled = exclusive && !busy && (status.installed || status.cleanupPending),
                        onClick = { confirmRemove = true }) {
                        Text(if (status.cleanupPending) "Завершить удаление" else stringResource(R.string.debian_remove))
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

@Composable
private fun SteamLoading(progress: SteamProgress) {
    Surface(Modifier.fillMaxSize(), color = Color(0xff171d25)) {
        Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(progress.label, color = Color(0xffdce6f0), style = MaterialTheme.typography.bodyMedium)
                val bar = Modifier.fillMaxWidth().height(6.dp)
                val blue = Color(0xff1a9fff)
                val track = Color(0xff384553)
                if (progress.percent == null) {
                    LinearProgressIndicator(modifier = bar, color = blue, trackColor = track)
                } else {
                    LinearProgressIndicator(progress = { progress.percent / 100f }, modifier = bar, color = blue, trackColor = track)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(progress.amount.orEmpty(), color = Color(0xffb8c6d4), style = MaterialTheme.typography.labelMedium)
                        Text("${progress.percent} %", color = Color(0xff66c0f4), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
