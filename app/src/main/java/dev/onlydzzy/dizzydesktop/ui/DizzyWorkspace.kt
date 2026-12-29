package dev.onlydzzy.dizzydesktop.ui

import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import dev.onlydzzy.dizzydesktop.runtime.DesktopBackend
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.BuildConfig
import dev.onlydzzy.dizzydesktop.R
import dev.onlydzzy.dizzydesktop.device.DeviceSnapshot
import dev.onlydzzy.dizzydesktop.device.readDeviceSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
internal fun DizzyWorkspace(stack: WindowStack = remember { WindowStack() }, remote: Boolean = false, register: (((Boolean) -> Unit)?) -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(
        density.density * stack.scale / 100f, density.fontScale)) {
        WorkspaceContent(stack, remote, register)
    }
}

@Composable
private fun WorkspaceContent(stack: WindowStack, remote: Boolean, register: (((Boolean) -> Unit)?) -> Unit) {
    var overview by remember { mutableStateOf(false) }
    var menu by rememberSaveable { mutableStateOf(stack.tasks.isEmpty()) }
    var search by rememberSaveable { mutableStateOf("") }
    var welcome by rememberSaveable { mutableStateOf(false) }
    var dockX by remember { mutableFloatStateOf(0f) }
    var dockY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(stack.received) {
        if (stack.received > 0) {
            menu = false
            overview = false
        }
    }
    DisposableEffect(stack) {
        register { reverse ->
            menu = false
            overview = false
            stack.cycle(reverse)
        }
        onDispose { register(null) }
    }
    val context = LocalContext.current
    val manager = remember { DebianRuntimeManager(context.applicationContext) }
    var apps by remember { mutableStateOf(emptyMap<String,List<String>>()) }
    val view = androidx.compose.ui.platform.LocalView.current
    // External pointer events may never reset the phone display's idle timer.
    val awake = stack.keepAwake || stack.destination != null
    DisposableEffect(view, awake) {
        view.keepScreenOn = awake
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(menu, stack.tasks.size) { apps = withContext(Dispatchers.IO) { manager.desktopApps() } }
    if (!remote) BackHandler(enabled = stack.active != null) { stack.active?.minimized = true }
    if (!remote) BackHandler(enabled = menu) { menu = false }
    if (!remote) BackHandler(enabled = overview) { overview = false }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Box {
            CircuitWallpaper()
            if (welcome) {
                Surface(Modifier.fillMaxSize(), color = Color(0xB80B1020)) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 46.dp), verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.dizzy_welcome), "Dizzy", Modifier.fillMaxHeight().weight(0.9f), contentScale = ContentScale.Fit)
                        Column(Modifier.weight(1f).padding(28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("Добро пожаловать в Dizzy", style = MaterialTheme.typography.headlineLarge, color = Color.White)
                            Text("Аниме Linux для телефона", style = MaterialTheme.typography.titleLarge, color = Color(0xFFFFA3D5))
                            Text("Dizzy запускает настоящие приложения Debian ARM64 внутри одного APK.", color = Color.White)
                            Button(onClick = { welcome = false }) { Text("Открыть рабочий стол") }
                        }
                    }
                }
            }
            if (!welcome) run {
                Box(Modifier.fillMaxSize()) {
                    fun launchItem(name: String) {
                        val target = if (name != "Устройство" && !manager.installed()) "Debian" else name
                        val args = when (target) {
                            "Steam", "Firefox ESR" -> null
                            DesktopBackend.benchmarkName -> null
                            DesktopBackend.orbitName -> DesktopBackend.orbitArgs
                            DesktopBackend.wineName -> DesktopBackend.wineArgs
                            DesktopBackend.wevName -> DesktopBackend.wevArgs
                            "Dizzy x86-64 · FEX" -> DesktopBackend.x86GameArgs
                            "Dizzy GPU Test Game" -> DesktopBackend.gameArgs
                            else -> apps[target]
                        }
                        stack.open(target, args)
                        menu = false
                        search = ""
                    }
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        if (maxHeight >= 145.dp && maxWidth >= 420.dp) {
                            if (stack.showMonitor) LiveMonitor(Modifier.align(Alignment.BottomStart).widthIn(max = maxWidth * 0.27f).padding(start = 12.dp, bottom = 8.dp), task = stack.active, overlay = stack.showFps)
                            if (stack.showAssistant) AssistantTab({ overview = false; menu = !menu }, Modifier.align(Alignment.CenterEnd))
                        }
                        val w = maxWidth.value
                        val h = maxHeight.value
                        stack.tasks.forEach { task ->
                            key(task) {
                                val active = stack.active === task && !menu && !overview
                                DesktopFrame(task, stack, w, h, active, { menu = false; stack.raise(task) }) {
                                    if (task.name == "Устройство") {
                                        DeviceContent(stack, manager) { overview = true }
                                    } else if (task.name == DesktopBackend.benchmarkName) {
                                        TranslatorBenchmark(manager, task.profileId, active)
                                    } else RuntimeWindow(Modifier.fillMaxSize(), task.name, task.args, stack.russian,
                                        { stack.russian = !stack.russian }, active, manager, ::launchItem,
                                        stack.tasks.size == 1 && stack.peer?.tasks.isNullOrEmpty(), task, stack,
                                        { apps = it })
                                }
                            }
                        }
                        val measured = stack.active
                        if (stack.showFps && measured != null && measured.session.attached) {
                            FrameOverlay(measured, Modifier.align(Alignment.BottomStart)
                                .zIndex(9500f).padding(start = 12.dp, bottom = 8.dp))
                        }
                        if (overview) {
                            WorkspacePanel(stack, remote, Modifier.align(Alignment.Center).zIndex(11000f)) {
                                overview = false
                            }
                        } else if (menu) {
                            CommandPanel(search, { search = it }, apps.keys, ::launchItem,
                                { menu = false }, Modifier.align(Alignment.Center).zIndex(10000f)
                                    .padding(bottom = 64.dp))
                        }
                    }
                    if (WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                        val collapsed = stack.active?.maximized == true
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val width = constraints.maxWidth
                            val height = constraints.maxHeight
                            val floating = if (collapsed) Modifier
                                .offset { androidx.compose.ui.unit.IntOffset(dockX.toInt(), dockY.toInt()) }
                                .pointerInput(width, height) {
                                    val limit = (width - size.width).coerceAtLeast(0) / 2f
                                    detectDragGestures { change, delta ->
                                        change.consume()
                                        dockX = (dockX + delta.x).coerceIn(-limit, limit)
                                        dockY = (dockY + delta.y).coerceIn((size.height - height).coerceAtMost(0).toFloat(), 0f)
                                    }
                                } else Modifier
                            NeonDock(
                                if (menu) "Команды" else stack.active?.name.orEmpty(),
                                stack.current.map { it.name }, stack.space, overview, collapsed,
                                manage = { menu = false; overview = !overview },
                                restore = { stack.active?.maximized = false },
                                modifier = Modifier.align(Alignment.BottomCenter).then(floating).padding(bottom = DockMargin.dp),
                                close = { name -> stack.current.find { it.name == name }?.let(stack::close) },
                                launch = { name ->
                                    overview = false
                                    if (name == "Команды") {
                                        menu = !menu
                                        search = ""
                                    } else launchItem(name)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceContent(stack: WindowStack, manager: DebianRuntimeManager, displaySettings: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var snapshot by remember { mutableStateOf<DeviceSnapshot?>(null) }
    var failed by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(true) }
    var request by remember { mutableIntStateOf(0) }
    LaunchedEffect(context, request) {
        try {
            snapshot = withContext(Dispatchers.IO) { readDeviceSnapshot(context) }
        } catch (error: IllegalArgumentException) {
            Log.w("DizzyDevice", "Device snapshot failed", error)
            failed = true
        } catch (error: SecurityException) {
            Log.w("DizzyDevice", "Device snapshot restricted", error)
            failed = true
        } finally {
            refreshing = false
        }
    }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Dizzy Desktop ${BuildConfig.VERSION_NAME}")
        UpdateButton()
        OutlinedButton(onClick = displaySettings) { Text("Рабочие столы и масштаб") }
        @Composable fun option(label: String, checked: Boolean, change: (Boolean) -> Unit) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f))
                Switch(checked = checked, onCheckedChange = change)
            }
        }
        option("Виджет системы", stack.showMonitor) { stack.showMonitor = it }
        option("FPS и время кадра поверх окон", stack.showFps) { stack.showFps = it }
        val graphics = remember { context.getSharedPreferences("graphics", android.content.Context.MODE_PRIVATE) }
        val statusKey = "status-${stack.profileId}"
        var turnip by remember { mutableStateOf(graphics.getBoolean("turnip", BuildConfig.TEST_LVP)) }
        var result by remember(statusKey) { mutableStateOf(graphics.getString(statusKey, "нет данных")) }
        DisposableEffect(graphics, statusKey) {
            val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
                if (key == "turnip") turnip = prefs.getBoolean("turnip", BuildConfig.TEST_LVP)
                if (key == statusKey) result = prefs.getString(statusKey, "нет данных")
            }
            graphics.registerOnSharedPreferenceChangeListener(listener)
            onDispose { graphics.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        option("Firefox · экспериментальный Turnip для Adreno 8xx", turnip) {
            turnip = it
            graphics.edit().putBoolean("turnip", it).apply()
        }
        Text("Последний тест · $result" +
            "\nИзменения вступят в силу при следующем запуске Firefox. Для проверки WebRender откройте about:support.")
        var benchmark by remember { mutableStateOf(graphics.getString("benchmark-${stack.profileId}", "ещё не запускался")) }
        val benchmarkScope = rememberCoroutineScope()
        OutlinedButton(onClick = {
            benchmarkScope.launch { benchmark = manager.runGraphicsBenchmark(stack.profileId) }
        }) { Text("Запустить тест Vulkan") }
        Text("Бенчмарк · $benchmark", color = Color.White)
        var testingFex by remember { mutableStateOf(false) }
        var fexStatus by rememberSaveable { mutableStateOf("Первая проверка скачает FEX (3,4 МБ).") }
        OutlinedButton(enabled = !testingFex, onClick = {
            testingFex = true
            benchmarkScope.launch {
                try {
                    fexStatus = manager.testFex()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    fexStatus = "Ошибка проверки FEX · ${error.message.orEmpty().take(300)}"
                } finally {
                    testingFex = false
                }
            }
        }) { Text("Проверить x86-64 через FEX") }
        Text(if (testingFex) "Подготовка FEX и запуск программы…" else fexStatus)
        option("Помощница Dizzy", stack.showAssistant) { stack.showAssistant = it }
        option("Русская раскладка Firefox", stack.russian) { stack.russian = it }
        option("Не выключать экран при работе", stack.keepAwake) { stack.keepAwake = it }
        val host = androidx.activity.compose.LocalActivity.current
        val settings = listOf("Звук Android" to android.provider.Settings.ACTION_SOUND_SETTINGS,
            "Устройства Bluetooth" to android.provider.Settings.ACTION_BLUETOOTH_SETTINGS,
            "Энергосбережение Android" to android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS)
        for ((label, action) in settings) {
            TextButton(onClick = {
                try {
                    (host ?: context).startActivity(android.content.Intent(action).apply {
                        if (host == null) addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                } catch (_: android.content.ActivityNotFoundException) {
                    android.widget.Toast.makeText(context, "Раздел недоступен", android.widget.Toast.LENGTH_SHORT).show()
                }
            }) { Text(label) }
        }
        HorizontalDivider()
        Text("Диагностика", style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = { failed=false; refreshing=true; request++ }, enabled = !refreshing) {
            Text(stringResource(R.string.refresh))
        }
        if (refreshing) Text(stringResource(R.string.loading))
        if (failed) Text(stringResource(R.string.read_failed), color = colors.error)
        snapshot?.let { DeviceDetails(it) }
    }
}

@Composable
private fun DeviceDetails(snapshot: DeviceSnapshot) {
    Text(snapshot.model, style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.android_version, snapshot.androidRelease, snapshot.sdk))
    val unknown = stringResource(R.string.unreported)
    val hardware = listOf(
        R.string.abi to snapshot.abis.joinToString().ifBlank { unknown },
        R.string.cpu to snapshot.availableProcessors.toString(),
        R.string.ram to "${gib(snapshot.availableMemoryBytes)} / ${gib(snapshot.totalMemoryBytes)}",
        R.string.storage to gib(snapshot.availableStorageBytes),
    )
    val capabilities = listOf(
        R.string.displays to snapshot.displayCount.toString(),
        R.string.inputs to snapshot.externalInputCount.toString(),
        R.string.vulkan to (snapshot.vulkanVersion?.toString() ?: unknown),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 500.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                DeviceFields(hardware, Modifier.weight(1f))
                DeviceFields(capabilities, Modifier.weight(1f))
            }
        } else {
            DeviceFields(hardware + capabilities)
        }
    }
}

@Composable
private fun DeviceFields(fields: List<Pair<Int, String>>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((label, value) in fields) {
            Column {
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
                Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun gib(bytes: Long): String = stringResource(R.string.gib, bytes / 1_073_741_824.0)
