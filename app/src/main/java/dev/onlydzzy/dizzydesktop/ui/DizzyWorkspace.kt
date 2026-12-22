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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

@Composable
internal fun DizzyWorkspace(stack: WindowStack = remember { WindowStack() }, remote: Boolean = false, register: (((Boolean) -> Unit)?) -> Unit) {
    var menu by rememberSaveable { mutableStateOf(stack.tasks.isEmpty()) }
    var search by rememberSaveable { mutableStateOf("") }
    var welcome by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(stack) {
        register { reverse ->
            menu = false
            stack.cycle(reverse)
        }
        onDispose { register(null) }
    }
    val context = LocalContext.current
    val manager = remember { DebianRuntimeManager(context.applicationContext) }
    var apps by remember { mutableStateOf(emptyMap<String,List<String>>()) }
    var russian by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(menu, stack.tasks.size) { apps = withContext(Dispatchers.IO) { manager.desktopApps() } }
    if (!remote) BackHandler(enabled = stack.active != null) { stack.active?.minimized = true }
    if (!remote) BackHandler(enabled = menu) { menu = false }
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
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    fun launchItem(name: String) {
                        val target = if (name != "Устройство" && !manager.installed()) "Debian" else name
                        stack.open(target, if (target == "Firefox ESR") null else apps[target])
                        menu = false
                        search = ""
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        if (maxHeight >= 145.dp && maxWidth >= 420.dp) {
                            LiveMonitor(Modifier.align(Alignment.BottomStart).widthIn(max = maxWidth * 0.27f).padding(start = 12.dp, bottom = 8.dp))
                            AssistantTab({ menu = !menu }, Modifier.align(Alignment.CenterEnd))
                        }
                        val w = maxWidth.value
                        val h = maxHeight.value
                        stack.tasks.forEach { task ->
                            key(task) {
                                val active = stack.active === task && !menu
                                DesktopFrame(task, stack, w, h, active, { menu = false; stack.raise(task) }) {
                                    if (task.name == "Устройство") {
                                        DeviceContent()
                                    } else RuntimeWindow(Modifier.fillMaxSize(), task.name, task.args, russian,
                                        { russian = !russian }, active, manager, ::launchItem, stack.tasks.size == 1, task, stack)
                                }
                            }
                        }
                        if (menu) {
                            CommandPanel(search, { search = it }, apps.keys, ::launchItem,
                                { menu = false }, Modifier.align(Alignment.Center).zIndex(10000f))
                        }
                    }
                    if (WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                        NeonDock(if (menu) "Команды" else stack.active?.name.orEmpty(), stack.tasks.map { it.name },
                            Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp)) {
                            if (it == "Команды") {
                                menu = !menu
                                search = ""
                            } else launchItem(it)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceContent() {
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
