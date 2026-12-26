package dev.onlydzzy.dizzydesktop.ui

import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import dev.onlydzzy.dizzydesktop.runtime.DesktopBackend
import kotlinx.coroutines.*

internal data class BenchPoint(val time: Long, val frames: Long, val processes: List<ProcessReading>)
internal data class BenchResult(val fps: Double, val cpu: Double?, val ram: Double?)

internal fun summarizeBench(points: List<BenchPoint>, hz: Long, cores: Int): BenchResult {
    val first = points.first()
    val last = points.last()
    val elapsed = last.time - first.time
    require(elapsed > 0 && last.frames >= first.frames)
    val cpu = processUsage(first.processes, last.processes, elapsed, hz, cores)
    val ram = if (points.any { it.processes.isEmpty() }) null
        else points.map { point -> point.processes.sumOf { it.rss } / 1048576.0 }.average()
    return BenchResult((last.frames - first.frames) * 1000.0 / elapsed, cpu?.times(100.0), ram)
}

private enum class Engine(val label: String, val args: List<String>, val tint: Color) {
    FEX("FEX", DesktopBackend.x86GameArgs, Color(0xff5dffe0)),
    BOX("Box64", DesktopBackend.boxGameArgs, Color(0xffff80db))
}

private class Trial(val engine: Engine, profile: String) {
    val session = LinuxSession(profile)
    val ready = CompletableDeferred<Unit>()
    var error by mutableStateOf<String?>(null)
    fun fail(message: String?) {
        error = message ?: "Не удалось открыть окно"
        ready.complete(Unit)
    }
}

@Composable
internal fun TranslatorBenchmark(manager: DebianRuntimeManager, profile: String, active: Boolean) {
    var run by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf<Trial?>(null) }
    var stage by remember { mutableStateOf("Одна игра · 640×360 · 3 с прогрева + 12 с замера") }
    val results = remember { mutableStateMapOf<Engine, BenchResult>() }
    val history = remember { mutableStateMapOf<Engine, List<Double>>() }
    val failures = remember { mutableStateMapOf<Engine, String>() }
    val foreground by rememberUpdatedState(active)
    LaunchedEffect(run) {
        if (run == 0) return@LaunchedEffect
        val hz = Os.sysconf(OsConstants._SC_CLK_TCK)
        val cores = Runtime.getRuntime().availableProcessors()
        val order = if (run % 2 == 1) Engine.entries else Engine.entries.reversed()
        results.clear()
        history.clear()
        failures.clear()
        try {
            for (engine in order) {
                val trial = Trial(engine, profile)
                stage = "${engine.label} · подготовка и запуск…"
                current = trial
                try {
                    suspend fun sample(): BenchPoint {
                        check(foreground && trial.session.attached) { "Окно потеряло фокус" }
                        trial.error?.let { error(it) }
                        val processes = withContext(Dispatchers.IO) { dizzyProcesses(includePss = false) }
                        return BenchPoint(SystemClock.elapsedRealtime(), trial.session.frames.totalFrames, processes)
                    }
                    check(withTimeoutOrNull(90000) { trial.ready.await() } != null) { "Истекло время запуска" }
                    trial.error?.let { error(it) }
                    stage = "${engine.label} · прогрев"
                    delay(3000)
                    val points = mutableListOf(sample())
                    repeat(12) { index ->
                        stage = "${engine.label} · замер ${index + 1} / 12 с"
                        delay(1000)
                        val point = sample()
                        val interval = summarizeBench(listOf(points.last(), point), hz, cores)
                        history[engine] = history[engine].orEmpty() + interval.fps
                        points.add(point)
                        results[engine] = summarizeBench(points, hz, cores)
                    }
                    check(points.last().frames > points.first().frames) { "Нет кадров" }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    results.remove(engine)
                    history.remove(engine)
                    failures[engine] = e.message.orEmpty().takeLast(140)
                } finally {
                    current = null
                    withContext(NonCancellable) { trial.session.stopAndWait() }
                }
                delay(600)
            }
            stage = if (results.size == 2) "Средние за 12 с · повтор меняет порядок" else "Сравнение не завершено"
        } finally {
            running = false
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stage, Modifier.weight(1f), color = Color.White, fontSize = 13.sp)
            Button(enabled = !running, onClick = { running = true; run++ }) {
                Text(if (run == 0) "Сравнить" else "Повторить")
            }
        }
        Engine.entries.forEach { engine ->
            val r = results[engine]
            fun Double?.metric() = this?.let { "%.1f".format(it) } ?: "—"
            Text("${engine.label}    ${r?.fps.metric()} FPS    CPU ${r?.cpu.metric()}%    RAM ${r?.ram.metric()} МиБ",
                color = engine.tint, fontSize = 13.sp, maxLines = 1)
        }
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                val trial = current
                if (trial != null) key(trial) {
                    WaylandPreviewView(Modifier.aspectRatio(16f/9), trial.session, 100, trial.engine.args,
                        firefox = false, russian = false, manager = manager, active = active,
                        onWindowAction = {}, onReady = {}, onPresented = { trial.ready.complete(Unit) },
                        onFailure = trial::fail)
                    // Both engines see the same unattended animation.
                    Spacer(Modifier.matchParentSize().pointerInput(Unit) {
                        awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                    })
                } else Text(if (failures.isEmpty()) "Dizzy и Linux · CPU от всех ядер, RAM по сумме RSS.\nПеред тестом закройте другие окна."
                    else failures.entries.joinToString("\n") { "${it.key.label} · ${it.value}" },
                    fontSize = 12.sp, color = Color.White)
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Text("FPS · 0–12 с", color = Color.White, fontSize = 12.sp)
                Canvas(Modifier.fillMaxWidth().weight(1f).padding(5.dp)) {
                    val peak = maxOf(1.0, history.values.flatten().maxOrNull() ?: 0.0)
                    for (i in 0..4) {
                        val y = size.height * i / 4
                        drawLine(Color(0x444dd9ff), Offset(0f,y), Offset(size.width,y))
                    }
                    Engine.entries.forEach { engine ->
                        var previous: Offset? = null
                        history[engine]?.forEachIndexed { index, fps ->
                            val point = Offset(size.width * index / 11, size.height * (1f - (fps/peak).toFloat()))
                            previous?.let { drawLine(engine.tint, it, point, 2.dp.toPx()) }
                            drawCircle(engine.tint, 2.dp.toPx(), point)
                            previous = point
                        }
                    }
                }
            }
        }
    }
}
