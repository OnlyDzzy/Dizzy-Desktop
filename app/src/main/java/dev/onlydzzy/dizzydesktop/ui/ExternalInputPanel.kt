package dev.onlydzzy.dizzydesktop.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.MonitorDesktop

@Composable
internal fun ExternalInputPanel(session: MonitorDesktop, exit: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun submit() {
        error = text.isNotEmpty() && !session.type(text)
        if (!error) text = ""
        focus.clearFocus()
    }
    BackHandler { exit() }
    DisposableEffect(session) { onDispose { session.editing = false; session.release(cancel = true) } }
    val accent = Color(0xff53f9de)
    Surface(Modifier.fillMaxSize(), color = Color(0xff160f24)) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = exit) { Text("Свернуть", color = accent) }
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { session.switch?.invoke(false) }) { Text("Окна") }
                    for ((label, code) in listOf("Esc" to KeyEvent.KEYCODE_ESCAPE, "Tab" to KeyEvent.KEYCODE_TAB,
                        "Enter" to KeyEvent.KEYCODE_ENTER, "⌫" to KeyEvent.KEYCODE_DEL,
                        "←" to KeyEvent.KEYCODE_DPAD_LEFT, "↑" to KeyEvent.KEYCODE_DPAD_UP,
                        "↓" to KeyEvent.KEYCODE_DPAD_DOWN, "→" to KeyEvent.KEYCODE_DPAD_RIGHT)) {
                        TextButton(onClick = { session.key(code) }) { Text(label) }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)
                .background(Color(0xff241735), RoundedCornerShape(16.dp))
                .border(1.dp, if (held) accent else Color(0xff884e9a), RoundedCornerShape(16.dp))
                .pointerInput(session) {
                    awaitEachGesture {
                        val first = awaitFirstDown()
                        first.consume()
                        var multi = false
                        var moved = false
                        var distance = 0f
                        do {
                            val event = awaitPointerEvent()
                            multi = multi || event.changes.size > 1
                            val delta = event.calculatePan()
                            distance += delta.getDistance()
                            if (distance > viewConfiguration.touchSlop) moved = true
                            if (moved) {
                                if (multi) session.scroll(delta.y / 40.dp.toPx())
                                else session.move(delta.x, delta.y)
                            }
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                        val duration = currentEvent.changes.first().uptimeMillis - first.uptimeMillis
                        if (!moved && !held) session.click(multi || duration >= viewConfiguration.longPressTimeoutMillis)
                    }
                }, contentAlignment = Alignment.Center) {
                Text(when {
                    error -> "Выберите поле ввода на мониторе"
                    held -> "Перетаскивание включено"
                    else -> "Тачпад  ·  Два пальца для прокрутки  ·  Долгое касание для ПКМ"
                }, color = accent)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it; error = false },
                    Modifier.weight(1f).onFocusChanged { session.editing = it.isFocused },
                    placeholder = { Text("Текст для монитора") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }))
                TextButton(onClick = { submit() }) { Text("Ввести") }
                TextButton(onClick = {
                    if (held) session.release() else session.press()
                    held = !held
                }) { Text(if (held) "Отпустить" else "Зажать") }
                TextButton(onClick = { session.click(true) }, enabled = !held) { Text("ПКМ") }
            }
        }
    }
}

internal enum class PhoneMode(val label: String) {
    PAD("Тачпад"), DESKTOP("Рабочий стол"), STATS("Мониторинг")
}

@Composable
internal fun PhoneControls(mode: PhoneMode, remote: Boolean, select: (PhoneMode) -> Unit,
                          toggle: () -> Unit, exit: () -> Unit) {
    Surface(color = Color(0xff160f24)) {
        Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(
            WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).horizontalScroll(rememberScrollState())) {
            for (option in PhoneMode.entries) {
                TextButton(onClick = { select(option) }) {
                    Text(option.label, color = if (option == mode) Color(0xff53f9de) else Color.White)
                }
            }
            TextButton(onClick = toggle) {
                Text(if (remote) "Мышь → монитор" else "Мышь → телефон", color = Color(0xffff83de))
            }
            TextButton(onClick = exit) { Text("Отключить") }
        }
    }
}

@Composable
internal fun PhoneStats(session: MonitorDesktop, back: () -> Unit) {
    BackHandler(onBack = back)
    Surface(Modifier.fillMaxSize(), color = Color(0xff160f24)) {
        Box(Modifier.safeDrawingPadding().padding(12.dp), contentAlignment = Alignment.Center) {
            LiveMonitor(Modifier.widthIn(max = 680.dp), expanded = true, task = session.activeTask)
        }
    }
}
