package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private data class PackageCard(val id: String, val name: String, val category: String, val description: String)
private val packageCatalog = listOf(
    PackageCard("galculator", "Galculator", "Офис", "Калькулятор для рабочего стола"),
    PackageCard("mousepad", "Mousepad", "Офис", "Лёгкий текстовый редактор"),
    PackageCard("thunar", "Thunar", "Система", "Файловый менеджер XFCE"),
    PackageCard("gimp", "GIMP", "Графика", "Редактор изображений"),
    PackageCard("vlc", "VLC", "Мультимедиа", "Проигрыватель аудио и видео"),
    PackageCard("audacity", "Audacity", "Мультимедиа", "Редактор звука"),
    PackageCard("0ad", "0 A.D.", "Игры", "Стратегия в реальном времени"),
    PackageCard("htop", "Htop", "Разработка", "Монитор процессов"),
    PackageCard("neofetch", "Neofetch", "Система", "Информация о системе"),
)

@Composable
internal fun PackageCatalog(query: String, onQuery: (String) -> Unit, category: String, onCategory: (String) -> Unit,
    installed: Set<String>, busy: Boolean, onInstall: (String) -> Unit, onRemove: (String) -> Unit) {
    val categories = listOf("Все") + packageCatalog.map { it.category }.distinct()
    val shown = packageCatalog.filter { (category == "Все" || it.category == category) &&
        (query.isBlank() || it.name.contains(query, true) || it.id.contains(query, true)) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(query, onQuery, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Поиск пакетов") }, placeholder = { Text("Например, gimp") })
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            categories.forEach { item -> FilterChip(category == item, { onCategory(item) }, label = { Text(item) }) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (shown.isEmpty()) item { Text("Пакеты не найдены", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(shown, key = { it.id }) { item ->
                val isInstalled = item.id in installed
                ListItem(headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text("${item.id} · ${item.description}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    trailingContent = { if (isInstalled) TextButton(enabled = !busy, onClick = { onRemove(item.id) }) { Text("Удалить") }
                        else Button(enabled = !busy, onClick = { onInstall(item.id) }) { Text("Установить") } })
            }
        }
    }
}
