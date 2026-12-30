package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

@Composable
internal fun DesktopFrame(task: DesktopTask, stack: WindowStack, w: Float, screenHeight: Float,
                          active: Boolean, focus: () -> Unit, content: @Composable () -> Unit) {
    val hidden = task.minimized || task.space != stack.space
    val density = LocalDensity.current
    val densityValue = density.density
    val topInset = with(density) { WindowInsets.safeDrawing.getTop(density).toDp().value }
    val h = windowAreaHeight(screenHeight, topInset, task.maximized)
    val frame = task.frame(w, h).let { it.copy(y = it.y + topInset) }
    val currentFocus by rememberUpdatedState(focus)
    val accent = if (active) Color(0xff53f9de) else Color(0xff9d75b6)
    val shape = RoundedCornerShape(12.dp)
    var titleMenu by remember(task) { mutableStateOf(false) }
    val title = when(task.name) {
        "Устройство" -> "Настройки системы"
        "Files" -> "Файлы"
        else -> task.name
    }
    fun Modifier.drag(resize: Boolean) = pointerInput(task,w,h,task.maximized) {
        if (task.maximized) return@pointerInput
        try {
            detectDragGestures(
                onDragStart = { if (resize) task.resizing = true },
                onDragEnd = { if (resize) task.resizing = false },
                onDragCancel = { if (resize) task.resizing = false },
            ) { event, delta ->
                event.consume()
                val old = task.frame(w,h)
                val dx = delta.x / densityValue
                val dy = delta.y / densityValue
                task.bounds = if (resize) old.resize(dx,dy,w,h)
                    else old.copy(x=old.x+dx,y=old.y+dy).fit(w,h)
            }
        } finally {
            if (resize) task.resizing = false
        }
    }
    Box(Modifier.zIndex(stack.depth(task))
        .offset(if (hidden) (-w-1f).dp else frame.x.dp, frame.y.dp)
        .size(frame.width.dp, frame.height.dp)
        .then(if (hidden) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)
        .clip(shape).background(Color(0xff1a102a)).border(1.dp,accent,shape)
        .pointerInput(task,w,h) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                currentFocus()
                if (task.clientChrome && !task.maximized && down.position.y < 21.dp.toPx()) {
                    var moving = false
                    do {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moving = true
                        if (moving) {
                            val delta = change.positionChange()
                            change.consume()
                            val old = task.frame(w,h)
                            task.bounds = old.copy(x=old.x+delta.x/densityValue,y=old.y+delta.y/densityValue).fit(w,h)
                        }
                    } while (change.pressed)
                }
            }
        }) {
        Column(Modifier.fillMaxSize().padding(1.dp)) {
            if (!task.clientChrome) Row(Modifier.fillMaxWidth().height(36.dp).background(if(active) Color(0xff42204c) else Color(0xff281c35)),
                verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f).fillMaxHeight().drag(false).padding(start=12.dp),contentAlignment=Alignment.CenterStart) {
                    Box(Modifier.fillMaxSize().combinedClickable(onClick = focus, onLongClick = { titleMenu = true })
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.buttons.isSecondaryPressed) {
                                        titleMenu = true
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        }, contentAlignment=Alignment.CenterStart) {
                        Text(title,color=Color.White,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        DropdownMenu(expanded = titleMenu, onDismissRequest = { titleMenu = false }) {
                            DropdownMenuItem(text = { Text("Закрыть приложение") }, onClick = { titleMenu = false; stack.close(task) })
                        }
                    }
                }
                @Composable fun control(symbol:String,label:String,action:()->Unit) {
                    Box(Modifier.width(42.dp).fillMaxHeight().semantics { contentDescription="$label $title" }
                        .clickable(onClick=action),contentAlignment=Alignment.Center) {
                        Text(symbol,color=Color.White,fontSize=20.sp)
                    }
                }
                control("−","Свернуть") { task.minimized=true }
                control(if(task.maximized) "❐" else "□",if(task.maximized) "Восстановить" else "Развернуть") { task.maximized=!task.maximized }
                control("×","Закрыть") { stack.close(task) }
            }
            Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(0.dp))) { content() }
        }
        if (!task.maximized) Canvas(Modifier.align(Alignment.BottomEnd).size(32.dp)
            .semantics { contentDescription="Изменить размер $title" }.drag(true)) {
            val end=size.width-5.dp.toPx()
            for (length in listOf(9.dp,15.dp)) drawLine(accent,Offset(end-length.toPx(),end),Offset(end,end-length.toPx()),2.dp.toPx())
        }
    }
}
