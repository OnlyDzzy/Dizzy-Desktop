package dev.onlydzzy.dizzydesktop.ui

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process
import java.io.File
import androidx.compose.foundation.*
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.onlydzzy.dizzydesktop.runtime.DesktopBackend
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import dev.onlydzzy.dizzydesktop.R
import kotlinx.coroutines.*

private val pink = Color(0xffff5add)
private val ice = Color(0xff4bffe2)
private val lilac = Color(0xffeedaff)
private val edge = Brush.linearGradient(listOf(pink, Color(0xffaf8aff), ice))
private val glass = Brush.linearGradient(listOf(Color(0xfa36193f), Color(0xf6130e22), Color(0xf6241a38)))
private fun Modifier.glass(radius: Int) = clip(RoundedCornerShape(radius.dp))
    .background(glass).border(1.dp, edge, RoundedCornerShape(radius.dp))

private fun path(data: String) = PathParser().parsePathString(data).toPath()

@Composable
internal fun CircuitWallpaper() {
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val lines = listOf(
            "M0 400H250L315 338H380L400 322H540",
            "M0 502L60 443H295L346 392H595",
            "M122 941L222 840H380L524 699H650L763 586",
            "M590 240L640 190H810L882 118H1092L1180 30",
            "M822 242L918 147H1094L1210 31",
            "M1020 217H1120L1236 102H1340L1442 0",
            "M1090 549H1338L1394 493H1672",
            "M1180 507H1303L1382 428H1672",
            "M1234 713H1472L1510 671H1672",
            "M1380 767H1610L1646 732H1672"
        ).map(::path)
        val streak = path("M0 284L284 0H401L291 119H232L70 284Z M107 282L389 0H569L286 283Z")
        val traces = Brush.linearGradient(listOf(Color(0xff402063),pink,Color(0xff663485),ice), Offset.Zero, Offset(450f,110f),TileMode.Mirror)
        val halo = Brush.radialGradient(listOf(Color(0xff691c80),Color(0xff321449),Color(0xff110a1f)),Offset(786f,865f),850f)
        val slash = Brush.verticalGradient(listOf(Color.Transparent,Color(0x99632388),Color(0xeefa37d7),Color.Transparent),0f,287f)
        onDrawBehind {
            scale(size.width/1672f,size.height/941f,Offset.Zero) {
                drawRect(halo,size=Size(1672f,941f))
                drawPath(path("M215 942Q950 725 1450 694L1672 940Z"),Color(0xaa180c2b))
                for (i in 0..1) translate(i*1040f,i*545f) {
                    drawPath(streak,slash,alpha=0.56f)
                    clipPath(streak) {
                        for(j in 0..11) drawLine(pink.copy(alpha=.45f),Offset(234f,125f+j*9),Offset(513f,125f+j*9),3f)
                    }
                }
                lines.forEach { line ->
                    drawPath(line,traces,alpha=.07f,style=Stroke(12f))
                    drawPath(line,traces,alpha=.8f,style=Stroke(1.7f))
                }
                listOf(Offset(283f,367f),Offset(524f,699f),Offset(984f,118f),Offset(1450f,428f)).forEach {
                    drawCircle(Color(0xff301444),6f,it)
                    drawCircle(pink,6f,it,style=Stroke(1.8f))
                }
            }
        }
    })
}

// Common 32-unit view box for the dock and command palette.
private val glyphs = listOf(
    "M5 10L13 16L5 22M16 22H26",
    "M2 25V7Q2 4 5 4H12L16 8H27Q30 8 30 11V25Q30 28 27 28H5Q2 28 2 25ZM7 13H30",
    "M20 1Q25 4 26 9L27 6C37 18 28 31 16 31C3 31 -2 17 6 8L6 12L12 8L11 12L16 14L12 17L8 17Q10 26 19 23C26 20 24 11 18 9Q17 5 20 1Z",
    "M6 3H21L28 10V27Q28 30 25 30H6Q3 30 3 27V6Q3 3 6 3ZM21 3V10H28M9 12H16M9 17H22M9 22H17",
    "M13 1H19L20 5L23 6L26 4L30 9L27 12L28 14L31 15V20L27 21L26 23L28 26L24 30L20 27L18 28L17 31H12L11 27L9 26L5 28L2 24L5 20L4 18L1 17V12L5 11L6 9L4 6L8 3L11 5L13 1ZM21 16A5 5 0 1 1 11 16A5 5 0 1 1 21 16",
    "M3 5Q3 3 5 3H11Q13 3 13 5V11Q13 13 11 13H5Q3 13 3 11ZM19 5Q19 3 21 3H27Q29 3 29 5V11Q29 13 27 13H21Q19 13 19 11ZM3 21Q3 19 5 19H11Q13 19 13 21V27Q13 29 11 29H5Q3 29 3 27ZM19 21Q19 19 21 19H27Q29 19 29 21V27Q29 29 27 29H21Q19 29 19 27Z",
    "M23 13A10 10 0 1 1 3 13A10 10 0 1 1 23 13M20 20L29 29",
    "M1 16H8L12 5L18 27L22 13L25 16H31",
    "M5 5H27V27H5ZM10 1V5M16 1V5M22 1V5M10 27V31M16 27V31M22 27V31M1 10H5M1 16H5M1 22H5M27 10H31M27 16H31M27 22H31",
    "M2 9H30V23H2ZM8 14V18M14 14V18M20 14V18M26 14V18",
    "M2 19L7 4H25L30 19V28H2ZM2 19H30M7 24H11M24 24H25",
    "M1 17L10 21M6 22A5 5 0 1 0 11 16L16 10M15 22L24 16M30 10A7 7 0 1 1 16 10A7 7 0 1 1 30 10M26 10A3 3 0 1 1 20 10A3 3 0 1 1 26 10"
).map(::path)

@Composable
internal fun Glyph(id: Int, tint: Color, side: Dp) {
    Canvas(Modifier.size(side)) {
        scale(size.width/32f,size.height/32f,Offset.Zero) {
            drawPath(glyphs[id],tint,style=if(id==2) Fill else Stroke(2.2f,cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
    }
}

@Composable
internal fun NeonDock(active: String, running: List<String>, space: Int, overview: Boolean, collapsed: Boolean, manage: () -> Unit, restore: () -> Unit, modifier: Modifier, launch: (String)->Unit, close: (String)->Unit) {
    if (collapsed) {
        Box(modifier.glass(18).size(74.dp), contentAlignment = Alignment.Center
        ) {
            Image(painterResource(R.drawable.dizzy_launcher), "Открыть dock", Modifier.size(48.dp)
                .clickable(onClick = restore))
        }
        return
    }
    val names = listOf("Terminal","Files","Firefox ESR","Debian","Устройство","Steam","Команды")
    val labels = listOf("Терминал","Файлы","Firefox ESR","Debian","Настройки системы","Steam","Команды")
    Row(modifier.glass(16).horizontalScroll(rememberScrollState()).padding(horizontal=14.dp)) {
        Box(Modifier.size(48.dp,DockHeight.dp).semantics { contentDescription = "Рабочие столы" }
            .clickable(onClick = manage), contentAlignment = Alignment.Center) {
            val tint = if (overview) pink else ice
            Text(space.toString(), Modifier.border(1.5.dp,tint,RoundedCornerShape(6.dp))
                .padding(horizontal=10.dp, vertical=2.dp), color=tint,fontSize=16.sp)
        }
        names.forEachIndexed { i,name ->
            Box(Modifier.size(58.dp,DockHeight.dp).semantics { contentDescription=labels[i] }
                .clickable { launch(name) },contentAlignment=Alignment.Center) {
                Box(if(i==0) Modifier.border(1.6.dp,ice,RoundedCornerShape(6.dp)).padding(horizontal=4.dp) else Modifier) {
                    Glyph(listOf(0,1,2,3,4,11,5)[i],listOf(Color.White,pink,pink,lilac,ice,Color(0xff70cfff),lilac)[i],if(i==6) 25.dp else 29.dp)
                }
                if(active==name || name in running)
                    Spacer(Modifier.align(Alignment.BottomCenter).offset(y=(-3).dp).size(19.dp,3.dp).background(if(active==name) ice else pink,RoundedCornerShape(2.dp)))
            }
        }
        running.filterNot { it in names }.forEach { name ->
            var menu by remember(name) { mutableStateOf(false) }
            Box(Modifier.height(DockHeight.dp).widthIn(max=150.dp)
                .combinedClickable(onClick = { launch(name) }, onLongClick = { menu = true })
                .pointerInput(name) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                menu = true
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
                .padding(horizontal=10.dp),
                contentAlignment=Alignment.Center) {
                Text(name,color=if(name==active) ice else pink,maxLines=1)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Закрыть приложение") }, onClick = { menu = false; close(name) })
                }
            }
        }
    }
}

@Composable
internal fun CommandPanel(query:String, edit:(String)->Unit, apps:Set<String>, launch:(String)->Unit,
                          close:()->Unit, modifier:Modifier) {
    var catalog by remember { mutableStateOf(false) }
    val commands = listOf("Открыть терминал","Открыть файлы","Настройки системы","Запустить приложение","Запустить ARM64 игру","Игра x86-64 через FEX")
    val targets = listOf("Terminal","Files","Устройство","Debian","Dizzy GPU Test Game","Dizzy x86-64 · FEX")
    val icons = listOf(0,1,4,5,7,7)
    val names = (listOf("Steam", DesktopBackend.wineName, DesktopBackend.orbitName, DesktopBackend.benchmarkName, DesktopBackend.wevName, "Firefox ESR", "Dizzy x86-64 · FEX", "Dizzy GPU Test Game", "Links", "Debian") + apps.sorted()).distinct()
    BoxWithConstraints(modifier.fillMaxWidth(.44f).heightIn(max=310.dp).glass(18)) {
        val compact = maxHeight < 310.dp
        Column {
            Row(Modifier.fillMaxWidth().background(Color(0x282e2049)).height(if(compact) 32.dp else 40.dp)
                .padding(start=22.dp), verticalAlignment=Alignment.CenterVertically) {
                Glyph(0,pink,26.dp)
                Text(if(catalog) "Приложения" else "Команды",Modifier.weight(1f).padding(start=8.dp),color=lilac,fontSize=17.sp,maxLines=1)
                listOf("−","×").forEach { label ->
                    Box(Modifier.width(36.dp).fillMaxHeight().clickable {
                        if(catalog && label=="×") { catalog=false;edit("") } else close()
                    },contentAlignment=Alignment.Center) { Text(label,color=Color.White,fontSize=21.sp) }
                }
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(Color(0x665f4589)))
            Column(Modifier.padding(horizontal=14.dp,vertical=if(compact) 4.dp else 12.dp)) {
                BasicTextField(query,edit,Modifier.fillMaxWidth().height(if(compact) 32.dp else 38.dp)
                    .glass(13).padding(horizontal=14.dp),singleLine=true,cursorBrush=SolidColor(ice),
                    textStyle=TextStyle(color=Color.White,fontSize=16.sp)) { input ->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Glyph(6,lilac,18.dp)
                        Box(Modifier.padding(start=12.dp)) {
                            if(query.isEmpty()) Text("Поиск",color=Color(0xffc2afcd),fontSize=16.sp)
                            input()
                        }
                    }
                }
                Spacer(Modifier.height(if(compact) 4.dp else 12.dp))
                val choices = (if(catalog) names else if(query.isBlank()) commands else commands+names)
                    .filter { it.contains(query.trim(),true) }
                LazyColumn {
                    items(choices) { label ->
                        val index = commands.indexOf(label)
                        val selected = label==choices.first()
                        Row(Modifier.fillMaxWidth().height(if(compact) 28.dp else 32.dp)
                            .then(if(selected) Modifier.background(Color(0x554f174e),RoundedCornerShape(6.dp))
                            .border(1.dp,Color(0x99ec54c5),RoundedCornerShape(6.dp)) else Modifier)
                            .clickable {
                                if(index==3) { catalog=true;edit("") }
                                else launch(targets.getOrNull(index) ?: label)
                            }.padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                            Glyph(icons.getOrNull(index) ?: 5,if(selected) pink else lilac,18.dp)
                            Text(label,Modifier.weight(1f).padding(start=12.dp),color=lilac,fontSize=14.sp,maxLines=1)
                            Text(if(selected) "↵" else "→",color=lilac)
                        }
                    }
                    if(choices.isEmpty()) item { Text("Ничего не найдено",color=lilac) }
                    if(catalog) item { UpdateButton() }
                }
            }
        }
    }
}

@Composable
internal fun AssistantTab(open:()->Unit, modifier:Modifier) {
    BoxWithConstraints(modifier.heightIn(max = 276.dp).fillMaxHeight()) {
        // The illustration contains the top corner. Its left rim meets the bottom at x=30.5%.
        val portrait = minOf(96.dp, maxHeight * .42f)
        val tabHeight = maxHeight - portrait
        val compact = tabHeight < 140.dp
        Column(
            Modifier.width(portrait).clickable(
                role = Role.Button, onClickLabel = "Открыть помощника", onClick = open
            ),
            horizontalAlignment = Alignment.End
        ) {
            Image(painterResource(R.drawable.dizzy_peek), null, Modifier.size(portrait))
            Box(
                Modifier.width(portrait * .698f).height(tabHeight).drawBehind {
                    val radius = 20.dp.toPx()
                    val outline = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(0f, size.height - radius)
                        quadraticTo(0f, size.height, radius, size.height)
                        lineTo(size.width, size.height)
                    }
                    val fill = Path().apply {
                        addPath(outline)
                        lineTo(size.width, 0f)
                        close()
                    }
                    drawPath(fill, Brush.verticalGradient(listOf(Color(0xff210c2e), Color(0xff15132a))))
                    drawPath(outline, Brush.verticalGradient(listOf(Color(0xffff00b9), ice)),
                        style = Stroke(1.dp.toPx()))
                },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (compact) "Помощь" else "Открыть помощника",
                    Modifier.rotate(-90f).layout { measurable, _ ->
                        val p = measurable.measure(Constraints(maxWidth = tabHeight.roundToPx()))
                        layout(p.height, p.width) { p.place((p.height-p.width)/2, (p.width-p.height)/2) }
                    },
                    color = lilac, fontSize = 13.sp, maxLines = 1
                )
                Text("‹", Modifier.align(Alignment.CenterStart).padding(start = 5.dp), color = pink, fontSize = 24.sp)
            }
        }
    }
}

private data class Sample(val cpu: Float?, val ram: Long, val memory: Long, val disk: Long?, val capacity: Long,
                          val battery: Float?, val thermal: Int?, val processes: Int, val rss: Boolean)

internal fun dizzyProcesses(includePss: Boolean = true): List<ProcessReading> {
    val uid = Process.myUid()
    val pages = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
    return File("/proc").listFiles().orEmpty().mapNotNull { dir ->
        val pid = dir.name.toIntOrNull() ?: return@mapNotNull null
        runCatching {
            if (android.system.Os.stat(dir.path).st_uid != uid) return@runCatching null
            val stat = File(dir, "stat").readText()
            val pss = if (!includePss) null else runCatching {
                File(dir, "smaps_rollup").useLines { lines ->
                    lines.first { it.startsWith("Pss:") }.substringAfter(':').trim().substringBefore(' ').toLong() * 1024
                }
            }.getOrNull()
            processReading(pid, stat, pages, pss)
        }.getOrNull()
    }
}

private fun thermalLabel(status: Int?) = when (status) {
    PowerManager.THERMAL_STATUS_NONE -> "Норма"
    PowerManager.THERMAL_STATUS_LIGHT -> "Лёгкий нагрев"
    PowerManager.THERMAL_STATUS_MODERATE -> "Умеренный нагрев"
    PowerManager.THERMAL_STATUS_SEVERE -> "Сильный нагрев"
    PowerManager.THERMAL_STATUS_CRITICAL -> "Критический нагрев"
    PowerManager.THERMAL_STATUS_EMERGENCY, PowerManager.THERMAL_STATUS_SHUTDOWN -> "Перегрев"
    else -> "Нет данных"
}

@Composable
internal fun FrameOverlay(task: DesktopTask, modifier: Modifier) {
    Box(modifier.glass(9).padding(vertical = 3.dp)) { FrameLine(task, false) }
}

@Composable
private fun FrameLine(task: DesktopTask?, expanded: Boolean) {
    val meter = task?.session?.takeIf { it.attached }?.frames
    var stats by remember(meter) { mutableStateOf(meter?.sample(System.nanoTime())) }
    LaunchedEffect(meter) {
        if (meter != null) while (isActive) {
            delay(1000)
            stats = meter.sample(System.nanoTime())
        }
    }
    val value = stats
    val backend = if (meter?.gles == true) "GL" else "CPU"
    val line = if (value == null) "Нет активного окна Linux"
        else if (value.fps == 0f) "$backend · 0 FPS · покой"
        else "$backend  %.1f FPS".format(value.fps) + (value.meanMs?.let { " · %.1f мс".format(it) } ?: "")
    Text(line, Modifier.padding(horizontal = 10.dp), color = ice, fontSize = if (expanded) 16.sp else 11.sp, maxLines = 1)
    if (expanded && task != null && meter != null) {
        Text(task.name + " · за 2 с" + (value?.p95Ms?.let { " · P95 %.1f мс".format(it) } ?: ""),
            Modifier.padding(horizontal = 10.dp), color = lilac, fontSize = 12.sp)
    }
}

@Composable
internal fun LiveMonitor(modifier:Modifier, expanded: Boolean = false, task: DesktopTask? = null, overlay: Boolean = false) {
    val context=LocalContext.current.applicationContext
    var minimized by remember { mutableStateOf(false) }
    var appMode by remember { mutableStateOf(false) }
    var sample by remember(appMode) { mutableStateOf<Sample?>(null) }
    var history by remember(appMode) { mutableStateOf(emptyList<Float>()) }
    LaunchedEffect(minimized, appMode, expanded) {
        if (minimized) return@LaunchedEffect
        val hz = android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK)
        val cores = Runtime.getRuntime().availableProcessors()
        var lastTime = 0L
        var lastCpu = 0L
        var previous = emptyList<ProcessReading>()
        var storage: Long? = null
        var nextStorage = 0L
        while (isActive) {
            val current = withContext(Dispatchers.IO) {
                val info = android.app.ActivityManager.MemoryInfo()
                context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(info)
                val disk = android.os.StatFs(context.filesDir.path)
                val processes = if (appMode) dizzyProcesses() else emptyList()
                val now = android.os.SystemClock.elapsedRealtime()
                val cpu = Process.getElapsedCpuTime()
                val elapsed = now - lastTime
                val usage = when {
                    lastTime == 0L || elapsed < 100 -> null
                    appMode -> processUsage(previous, processes, elapsed, hz, cores)
                    else -> ((cpu-lastCpu).toFloat()/elapsed/cores).coerceIn(0f,1f)
                }
                lastTime = now
                lastCpu = cpu
                previous = processes
                val rss = processes.any { it.pss == null }
                val memory = if (appMode) processes.sumOf { if (rss) it.rss else it.pss!! }
                    else info.totalMem - info.availMem
                if (appMode && now >= nextStorage) {
                    storage = runCatching {
                        context.getSystemService(android.app.usage.StorageStatsManager::class.java)
                            .queryStatsForUid(context.applicationInfo.storageUuid, Process.myUid())
                            .let { it.appBytes + it.dataBytes }
                    }.getOrNull()
                    nextStorage = now + 60000
                }
                val battery = if (expanded) context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                    ?.takeUnless { it == Int.MIN_VALUE }?.div(10f) else null
                val thermal = if (expanded) context.getSystemService(PowerManager::class.java).currentThermalStatus else null
                Sample(usage, memory, info.totalMem, if (appMode) storage else disk.totalBytes-disk.availableBytes,
                    disk.totalBytes, battery, thermal, processes.size, rss)
            }
            sample = current
            current.cpu?.let { history = (history + it).takeLast(40) }
            delay(3000)
        }
    }
    if (expanded) {
        Column(modifier.fillMaxWidth().glass(16).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            sample?.let { s ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("Аккумулятор", color = lilac, fontSize = 14.sp)
                        Text(s.battery?.let { "%.1f °C".format(it) } ?: "Нет данных", color = ice, fontSize = 24.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Тепловой статус Android", color = lilac, fontSize = 14.sp)
                        Text(thermalLabel(s.thermal), color = pink, fontSize = 20.sp)
                    }
                }
                ResourceMeters(s, appMode, true)
                FrameLine(task, true)
                Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                    val peak = history.maxOrNull()?.coerceAtLeast(.02f) ?: 1f
                    history.zipWithNext().forEachIndexed { i,(a,b) ->
                        val step = size.width / 39
                        drawLine(ice, Offset(i*step,size.height*(1-a/peak)),
                            Offset((i+1)*step,size.height*(1-b/peak)), 2.dp.toPx())
                    }
                }
                Text(if (appMode) "${s.processes} процессов · Dizzy и Linux" else "CPU основного процесса · последние 2 минуты", color = lilac, fontSize = 12.sp)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Система", Modifier.clickable { appMode = false }.padding(8.dp), color = if (!appMode) ice else lilac)
                Text("Dizzy + Linux", Modifier.clickable { appMode = true }.padding(8.dp), color = if (appMode) ice else lilac)
            }
        }
        return
    }
    BoxWithConstraints(modifier.widthIn(max=204.dp).fillMaxWidth(1f).heightIn(max=170.dp).glass(14)) {
        Column {
            Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment=Alignment.CenterVertically) {
                Row(Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = "Сменить режим") {
                    appMode = !appMode
                }.padding(start=8.dp), verticalAlignment=Alignment.CenterVertically) {
                    Glyph(7,pink,16.dp)
                    Text(if (appMode) "Dizzy · ${sample?.processes ?: "…"} ⇄" else "Система ⇄",
                        Modifier.padding(start=5.dp), color=ice, fontSize=12.sp, maxLines=1)
                }
                Box(Modifier.size(32.dp).clickable { minimized = !minimized },contentAlignment=Alignment.Center) {
                    Text(if(minimized) "+" else "−",color=lilac)
                }
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(Color(0x66645688)))
            if(!minimized) sample?.let { s ->
                ResourceMeters(s, appMode, false)
                if (task?.session?.attached == true) {
                    if (overlay) Spacer(Modifier.height(32.dp)) else FrameLine(task, false)
                }
                else if(this@BoxWithConstraints.maxHeight>=158.dp) Canvas(Modifier.padding(horizontal=14.dp,vertical=6.dp).fillMaxWidth().height(19.dp)
                    .border(1.dp,Color(0xff65517b),RoundedCornerShape(4.dp)).padding(3.dp)) {
                    val peak=history.maxOrNull()?.coerceAtLeast(.02f) ?: 1f
                    history.zipWithNext().forEachIndexed { i,(a,b) ->
                        val step=size.width/39
                        drawLine(ice,Offset(i*step,size.height*(1-a/peak)),Offset((i+1)*step,size.height*(1-b/peak)),1.dp.toPx())
                    }
                }
            }
        }
    }
}

@Composable
private fun ResourceMeters(s: Sample, app: Boolean, large: Boolean) {
    fun amount(value: Long, total: Long) = if (app) "%.0f MiB".format(value / 1048576.0)
        else "%.1f / %.1f GiB".format(value / 1073741824.0, total / 1073741824.0)
    Meter(8, if (app) "CPU всего" else "CPU Dizzy", s.cpu?.let { "%.1f%%".format(it * 100) } ?: "—", s.cpu ?: 0f, large)
    Meter(9, if (!app) "RAM" else if (s.rss) "Σ RSS" else "PSS",
        if (app && s.processes == 0) "—" else amount(s.ram,s.memory), s.ram.toFloat()/s.memory, large)
    Meter(10,"Диск",s.disk?.let { amount(it,s.capacity) } ?: "—", (s.disk ?: 0L).toFloat()/s.capacity, large)
}

@Composable
private fun Meter(id:Int,label:String,value:String,fraction:Float, large: Boolean = false) {
    val font = if (large) 15.sp else 11.sp
    Row(Modifier.fillMaxWidth().height(if (large) 36.dp else 31.dp).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Glyph(id,ice,18.dp)
        Column(Modifier.padding(start=8.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text(label,color=Color.White,fontSize=font,lineHeight=font * 1.25f)
                Text(value,color=lilac,fontSize=font,lineHeight=font * 1.25f,maxLines=1)
            }
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xff493057))) {
                Spacer(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f,1f)).background(ice))
            }
        }
    }
}

@Composable
internal fun WorkspacePanel(stack: WindowStack, remote: Boolean, modifier: Modifier, close: () -> Unit) {
    val tint = ice
    Column(modifier.widthIn(max = 510.dp).fillMaxWidth().glass(16)
        .verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable fun button(label: String, selected: Boolean = false, action: () -> Unit) {
            Box(Modifier.heightIn(min = 36.dp).background(if (selected) Color(0x665c3572) else Color.Transparent,
                RoundedCornerShape(8.dp)).clickable(onClick = action).padding(horizontal = 10.dp, vertical = 7.dp)) {
                Text(label, color = if (selected) pink else tint, fontSize = 14.sp)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (remote) "Столы монитора" else "Столы телефона", Modifier.weight(1f),
                color = lilac, fontSize = 17.sp)
            button("Готово", action = close)
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            for (n in 1..3) button("Стол $n", stack.space == n) {
                stack.space = n
                close()
            }
        }
        val task = stack.active
        if (task != null) {
            Text("Перенести · " + when (task.name) {
                "Files" -> "Файлы"
                "Terminal" -> "Терминал"
                else -> task.name
            }, color = lilac, fontSize = 14.sp)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for (n in 1..3) if (n != stack.space) button("На стол $n") {
                    task.space = n
                    stack.space = n
                    stack.raise(task)
                    close()
                }
                stack.destination?.let { to ->
                    if (to.tasks.none { it.name == task.name }) {
                        button(if (remote) "На телефон" else "На монитор") {
                            if (stack.move(task, to)) close()
                        }
                    } else Text("Окно уже есть на втором экране", color = pink, fontSize = 13.sp)
                }
            }
        }
        @Composable fun setting(label: String, value: Int, change: (Int) -> Unit) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.width(160.dp), color = lilac, fontSize = 14.sp)
                for (v in listOf(75,100,125)) button("$v%", v == value) { change(v) }
            }
        }
        setting("Масштаб интерфейса", stack.scale) { stack.scale = it }
        setting("Разрешение Linux", stack.resolution) { stack.resolution = it }
    }
}
