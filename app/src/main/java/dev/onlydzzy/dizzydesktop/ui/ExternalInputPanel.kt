package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
internal fun ExternalInputPanel() {
    val activity = LocalContext.current as? dev.onlydzzy.dizzydesktop.MainActivity ?: return
    var text by remember { mutableStateOf("") }
    Surface(Modifier.fillMaxSize().padding(12.dp), color = Color(0xee160f24)) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Управление внешним экраном", style = MaterialTheme.typography.titleLarge)
            Text("Телефон работает как тачпад и клавиатура", color = Color(0xff53f9de))
            Box(Modifier.fillMaxWidth().weight(1f).background(Color(0xff241735)).pointerInput(Unit) {
                detectTapGestures(onTap = { activity.externalInput?.invoke("click") }, onLongPress = { activity.externalInput?.invoke("right-click") })
            }) { Text("Касание — левый клик\nДолгое касание — правый клик", Modifier.padding(24.dp), color = Color.White) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { activity.externalInput?.invoke("key ESC") }) { Text("Esc") }
                Button(onClick = { activity.externalInput?.invoke("key TAB") }) { Text("Tab") }
                Button(onClick = { activity.externalInput?.invoke("key ENTER") }) { Text("Enter") }
            }
            BasicTextField(text, { text = it; activity.externalInput?.invoke("text $it") }, Modifier.fillMaxWidth().background(Color(0xff241735)).padding(14.dp))
        }
    }
}
