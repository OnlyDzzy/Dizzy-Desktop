package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun DisconnectedWindows(stack: WindowStack, onMoved: () -> Unit = {}) {
    val monitor = stack.disconnectedMonitor ?: return
    var pending by remember(monitor) { mutableStateOf<DesktopTask?>(null) }
    Text("Окна отключённого монитора", style = MaterialTheme.typography.titleSmall)
    for (task in monitor.ordered()) {
        val name = when (task.name) {
            "Files" -> "Файлы"
            "Terminal" -> "Терминал"
            else -> task.name
        }
        val duplicate = stack.tasks.any { it.name == task.name }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Стол ${task.space} · $name", Modifier.padding(end = 8.dp))
            TextButton(enabled = !duplicate, onClick = {
                if (stack.disconnectedMonitor === monitor && monitor.move(task, stack)) onMoved()
            }) { Text(if (duplicate) "Уже открыто на телефоне" else "На телефон") }
            TextButton(onClick = { pending = task }) { Text("Закрыть") }
        }
        if (pending === task) AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Закрыть «$name» на мониторе?") },
            text = { Text("Несохранённые изменения могут пропасть. Чтобы сохранить их, перенесите окно на телефон или подключите монитор.") },
            confirmButton = {
                TextButton(onClick = {
                    if (stack.disconnectedMonitor === monitor && task in monitor.tasks) monitor.close(task)
                    pending = null
                }) { Text("Закрыть окно") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Отмена") } },
        )
    }
}
