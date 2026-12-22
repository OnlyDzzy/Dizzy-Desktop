package dev.onlydzzy.dizzydesktop.ui

import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.BuildConfig
import dev.onlydzzy.dizzydesktop.R
import dev.onlydzzy.dizzydesktop.device.DeviceSnapshot
import dev.onlydzzy.dizzydesktop.device.readDeviceSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val windowBoundsSaver = listSaver<WindowBounds?, Float>(
    save = { bounds -> bounds?.let { listOf(it.x, it.y, it.width, it.height) }.orEmpty() },
    restore = { if (it.size == 4) WindowBounds(it[0], it[1], it[2], it[3]) else null },
)

@Composable
fun DizzyWorkspace() {
    var windowOpen by rememberSaveable { mutableStateOf(false) }
    var menu by rememberSaveable { mutableStateOf(true) }
    var search by rememberSaveable { mutableStateOf("") }
    var welcome by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf("Debian") }
    val context = LocalContext.current
    val manager = remember { DebianRuntimeManager(context.applicationContext) }
    var apps by remember { mutableStateOf(emptyMap<String,List<String>>()) }
    var russian by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(menu, selected) { apps = withContext(Dispatchers.IO) { manager.desktopApps() } }
    var runtimeWindow by rememberSaveable { mutableStateOf(true) }
    var openWindows by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var expanded by remember { mutableStateOf(false) }
    var windowBounds by rememberSaveable(stateSaver = windowBoundsSaver) {
        mutableStateOf<WindowBounds?>(null)
    }
    BackHandler(enabled = windowOpen) {
        expanded = false
        windowOpen = false
    }
    BackHandler(enabled = menu) { menu = false }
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
                        if (windowOpen && runtimeWindow && selected in apps && selected != name && selected !in openWindows) {
                            openWindows = openWindows + selected
                        }
                        selected = name
                        runtimeWindow = name != "Устройство"
                        windowOpen = true
                        menu = false
                        search = ""
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        if (maxHeight >= 145.dp && maxWidth >= 420.dp) {
                            LiveMonitor(Modifier.align(Alignment.BottomStart).widthIn(max = maxWidth * 0.27f).padding(start = 12.dp, bottom = 8.dp))
                            AssistantTab({ menu = !menu }, Modifier.align(Alignment.CenterEnd))
                        }
                        if (windowOpen && maxWidth > 0.dp && maxHeight > 0.dp) {
                            val workspaceWidth = maxWidth.value
                            val workspaceHeight = maxHeight.value
                            val density = LocalDensity.current.density
                            val initial = WindowBounds.centered(workspaceWidth, workspaceHeight)
                            fun currentBounds() =
                                (windowBounds ?: initial).fit(workspaceWidth, workspaceHeight)
                            val bounds = currentBounds()
                            if (runtimeWindow) {
                                key(selected) { RuntimeWindow(initial = selected, desktopArgs = apps[selected], russian = russian,
                                    toggleLayout = { russian = !russian },
                                    onExpand = { expanded = it },
                                    modifier = if (expanded) Modifier.fillMaxSize() else Modifier.offset {
                                        IntOffset((bounds.x * density).roundToInt(), (bounds.y * density).roundToInt())
                                    }.size(bounds.width.dp, bounds.height.dp),
                                    onClose = { expanded = false; windowOpen = false; runtimeWindow = false },
                                )
                                }
                                openWindows.filter { it != selected }.forEachIndexed { index, name ->
                                    val offset = 28.dp * (index + 1)
                                    key(name) { RuntimeWindow(initial = name, desktopArgs = apps[name], russian = russian,
                                        toggleLayout = { russian = !russian }, onExpand = {},
                                        modifier = Modifier.offset(offset, offset).fillMaxWidth(0.82f).fillMaxHeight(0.76f),
                                        onClose = { openWindows = openWindows.filterNot { it == name } }) }
                                }
                            } else DeviceWindow(
                                modifier = Modifier.offset {
                                    IntOffset(
                                        (bounds.x * density).roundToInt(),
                                        (bounds.y * density).roundToInt(),
                                    )
                                }.size(bounds.width.dp, bounds.height.dp),
                                onMove = { delta ->
                                    val current = currentBounds()
                                    windowBounds = current.copy(
                                        x = current.x + delta.x / density,
                                        y = current.y + delta.y / density,
                                    ).fit(workspaceWidth, workspaceHeight)
                                },
                                onResize = { delta ->
                                    windowBounds = currentBounds().resize(
                                        delta.x / density, delta.y / density,
                                        workspaceWidth, workspaceHeight,
                                    )
                                },
                                onClose = { windowOpen = false },
                            )
                        }
                        if (menu) {
                            CommandPanel(search, { search = it }, apps.keys, ::launchItem,
                                { menu = false }, Modifier.align(Alignment.Center))
                        }
                    }
                    if (!expanded && WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                        NeonDock(if (menu) "Команды" else if (windowOpen) selected else "",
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
private fun DeviceWindow(
    modifier: Modifier,
    onMove: (Offset) -> Unit,
    onResize: (Offset) -> Unit,
    onClose: () -> Unit,
) {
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
    val moveWindow by rememberUpdatedState(onMove)
    val resizeWindow by rememberUpdatedState(onResize)
    val resizeLabel = stringResource(R.string.resize_window)
    Surface(
        modifier,
        shape = CutCornerShape(topEnd = 16.dp, bottomStart = 16.dp),
        border = BorderStroke(1.dp, colors.primary),
    ) {
        Box {
            Column(Modifier.fillMaxSize()) {
                Surface(color = colors.surfaceVariant) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.weight(1f).heightIn(min = 48.dp).pointerInput(Unit) {
                                detectDragGestures { change, delta ->
                                    change.consume()
                                    moveWindow(delta)
                                }
                            },
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                stringResource(R.string.device),
                                color = colors.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            onClick = {
                                failed = false
                                refreshing = true
                                request++
                            },
                            enabled = !refreshing,
                        ) { Text(stringResource(R.string.refresh)) }
                        TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    UpdateButton()
                    if (refreshing) Text(stringResource(R.string.loading))
                    if (failed) Text(stringResource(R.string.read_failed), color = colors.error)
                    snapshot?.let { DeviceDetails(it) }
                }
            }
            Canvas(
                Modifier.align(Alignment.BottomEnd).size(48.dp)
                    .semantics { contentDescription = resizeLabel }
                    .pointerInput(Unit) {
                        detectDragGestures { change, delta ->
                            change.consume()
                            resizeWindow(delta)
                        }
                    },
            ) {
                val end = 10.dp.toPx()
                for (length in 1..3) {
                    val start = end + length * 6.dp.toPx()
                    drawLine(
                        colors.primary,
                        Offset(size.width - start, size.height - end),
                        Offset(size.width - end, size.height - start),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
            }
        }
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
