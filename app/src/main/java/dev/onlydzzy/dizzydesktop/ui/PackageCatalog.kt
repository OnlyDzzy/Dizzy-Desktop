package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.runtime.DebianPackage

@Composable
internal fun PackageCatalog(
    packages: List<DebianPackage>, loading: Boolean, query: String, onQuery: (String) -> Unit,
    category: String, onCategory: (String) -> Unit, installed: Set<String>, busy: Boolean,
    onInstall: (String) -> Unit, onRemove: (String) -> Unit, onRefresh: () -> Unit,
) {
    val visiblePackages = packages.ifEmpty { listOf(
        DebianPackage("firefox-esr", "Firefox ESR", "Интернет", "Графический браузер Firefox ESR"),
        DebianPackage("gnome-system-monitor", "Системный монитор", "Система", "Мониторинг CPU, памяти и процессов")
    ) }
    val categories = listOf("Все") + visiblePackages.map { it.category }.distinct().sorted()
    val shown = visiblePackages.filter { (category == "Все" || it.category == category) &&
        (query.isBlank() || it.id.contains(query, true)) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(query, onQuery, Modifier.weight(1f), singleLine = true,
                label = { Text("Поиск пакетов") }, placeholder = { Text("Например, htop") })
            TextButton(enabled = !loading && !busy, onClick = onRefresh) { Text("Обновить") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            shown.take(2).forEach { item ->
                val isInstalled = item.id in installed
                Row(Modifier.weight(1f).height(54.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                    if (isInstalled) TextButton(enabled = !busy, onClick = { onRemove(item.id) }) { Text("Удалить") }
                    else Button(
                        enabled = !busy,
                        onClick = { onInstall(item.id) },
                        modifier = Modifier.width(190.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) { Text("Установить", color = MaterialTheme.colorScheme.onPrimary) }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            categories.forEach { item -> FilterChip(category == item, { onCategory(item) }, label = { Text(item) }) }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!loading && shown.isEmpty()) Text("Пакеты не найдены", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
