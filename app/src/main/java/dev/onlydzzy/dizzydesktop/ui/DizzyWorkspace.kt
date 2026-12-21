package dev.onlydzzy.dizzydesktop.ui

import android.util.Log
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
    restore = { WindowBounds(it[0], it[1], it[2], it[3]) },
)

@Composable
fun DizzyWorkspace() {
    var started by rememberSaveable { mutableStateOf(false) }
    var windowOpen by rememberSaveable { mutableStateOf(false) }
    var runtimeWindow by rememberSaveable { mutableStateOf(false) }
    var windowBounds by rememberSaveable(stateSaver = windowBoundsSaver) {
        mutableStateOf<WindowBounds?>(null)
    }
    BackHandler(enabled = started) {
        if (windowOpen) windowOpen = false else started = false
    }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Box {
            Canvas(Modifier.matchParentSize()) {
                val spacing = 32.dp.toPx()
                for (column in 0..(size.width / spacing).toInt()) {
                    val x = column * spacing
                    drawLine(colors.primary.copy(alpha = 0.1f), Offset(x, 0f), Offset(x, size.height))
                }
                for (row in 0..(size.height / spacing).toInt()) {
                    val y = row * spacing
                    drawLine(colors.primary.copy(alpha = 0.1f), Offset(0f, y), Offset(size.width, y))
                }
            }
            if (started) {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(12.dp)) {
                        if (windowOpen && maxWidth > 0.dp && maxHeight > 0.dp) {
                            val workspaceWidth = maxWidth.value
                            val workspaceHeight = maxHeight.value
                            val density = LocalDensity.current.density
                            val initial = WindowBounds.centered(workspaceWidth, workspaceHeight)
                            fun currentBounds() =
                                (windowBounds ?: initial).fit(workspaceWidth, workspaceHeight)
                            val bounds = currentBounds()
                            if (runtimeWindow) {
                                RuntimeWindow(
                                    modifier = Modifier.offset {
                                        IntOffset((bounds.x * density).roundToInt(), (bounds.y * density).roundToInt())
                                    }.size(bounds.width.dp, bounds.height.dp),
                                    onClose = { windowOpen = false; runtimeWindow = false },
                                )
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
                    }
                    Surface(
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                        color = colors.surface,
                        border = BorderStroke(1.dp, colors.outline),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = { windowOpen = true },
                                    shape = CutCornerShape(topEnd = 8.dp),
                                ) { Text(stringResource(R.string.device)) }
                                OutlinedButton(
                                    onClick = { runtimeWindow = true; windowOpen = true },
                                    shape = CutCornerShape(topEnd = 8.dp),
                                ) { Text(stringResource(R.string.linux_runtime)) }
                                UpdateButton()
                            }
                            Text(
                                text = stringResource(R.string.app_version, BuildConfig.VERSION_NAME),
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    }
                }
            } else {
                Column(
                    Modifier.align(Alignment.Center).safeDrawingPadding().padding(24.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.primary,
                    )
                    Button(
                        onClick = {
                            started = true
                            windowOpen = true
                        },
                        shape = CutCornerShape(topEnd = 12.dp),
                    ) { Text(stringResource(R.string.enter_workspace)) }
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
