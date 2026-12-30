package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.onlydzzy.dizzydesktop.runtime.*
import kotlinx.coroutines.*

@Composable
internal fun PackageCatalog(manager: DebianRuntimeManager, exit: () -> Unit, changed: () -> Unit) {
    var packages by remember { mutableStateOf(emptyList<DebianPackage>()) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Все") }
    var message by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<DebianPackage?>(null) }
    var confirm by remember { mutableStateOf<DebianPackage?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    fun load(refresh: Boolean = false, item: DebianPackage? = null, remove: Boolean = false) {
        if (busy) return
        busy = true
        failed = false
        message = if (refresh) "Обновление индекса Debian…" else "Чтение каталога Debian…"
        scope.launch {
            try {
                if (item != null) {
                    if (remove) manager.removePackage(item.id) { message = it }
                    else manager.installPackage(item.id, expectedVersion = item.version) { message = it }
                    changed()
                }
                packages = manager.packageCatalog(refresh)
                message = when {
                    item == null -> if (refresh) "Обновлено · ${packages.size} пакетов" else ""
                    remove -> "Удалён пакет ${item.id}"
                    else -> "Установлен пакет ${item.id}"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                message = e.message ?: "Не удалось выполнить операцию"
            } finally { busy = false }
        }
    }
    fun preview(item: DebianPackage) {
        focus.clearFocus()
        busy = true
        failed = false
        message = "Проверка зависимостей…"
        scope.launch {
            try {
                val summary = manager.previewInstall(item)
                if (summary == null) {
                    packages = manager.packageCatalog()
                    message = "Уже установлен пакет ${item.id} ${item.version}"
                } else {
                    message = summary
                    confirm = item
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                message = e.message ?: "Не удалось рассчитать размер"
            } finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { load() }
    val categories = remember(packages) {
        listOf("Все","Установлены","Обновления") + packages.map { it.category }.distinct().sorted()
    }
    val shown by produceState(packages, packages, query, category) {
        val term = query.trim()
        value = withContext(Dispatchers.Default) {
            val result = packages.filter { p ->
                val match = when(category) {
                    "Все" -> true
                    "Установлены" -> p.installed != null
                    "Обновления" -> p.update
                    else -> p.category == category
                }
                match && (term.isEmpty() || p.id.contains(term,true) || p.name.contains(term,true) ||
                    p.description.contains(term,true))
            }
            if (term.isBlank()) result else result.sortedBy {
                when { it.id.equals(term,true) -> 0; it.id.startsWith(term,true) -> 1; else -> 2 }
            }
        }
    }
    confirm?.let { item ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleLarge)
            Text(item.id + " · " + if (item.update) "${item.installed} → ${item.version}" else item.version)
            Text(message, color = MaterialTheme.colorScheme.primary)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(modifier = Modifier.fillMaxWidth(), onClick = { confirm = null; load(item = item) }) {
                    Text(if (item.update) "Обновить" else "Установить")
                }
                TextButton(modifier = Modifier.fillMaxWidth(), onClick = { confirm = null; message = "" }) { Text("Отмена") }
            }
            Text(item.description)
            if (item.id == "firefox-esr") Text("Это отдельный пакет Debian. Встроенный Firefox останется в доке.")
        }
        return
    }
    val state = rememberLazyListState()
    LaunchedEffect(query, category) { state.scrollToItem(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = exit, enabled = !busy) { Text("Назад") }
            OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("Поиск · ${shown.size} пакетов",maxLines=1) },
                trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("×") } })
            TextButton(enabled = !busy, onClick = { load(true) }) { Text("Обновить") }
        }
        LazyColumn(Modifier.weight(1f), state = state) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    categories.forEach { label ->
                        FilterChip(category == label, { category = label; focus.clearFocus() }, label = { Text(label) })
                    }
                }
            }
            if (shown.isEmpty() && !busy) item { Text(if (category == "Обновления" && query.isBlank()) "Нет доступных обновлений" else "Пакеты не найдены") }
            items(shown,key = { it.id }) { item ->
                Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, color=MaterialTheme.colorScheme.primary,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text("${item.version} · ${item.sizeKiB} КиБ",fontSize=12.sp,maxLines=1)
                        Text(item.description,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    if (item.installed == null || item.update) {
                        Button(enabled = !busy,onClick = { preview(item) }) {
                            Text(if (item.update) "Обновить" else "Установить")
                        }
                    } else if (item.protected) Text("Системный",fontSize=12.sp)
                    else if (pending == item) {
                        TextButton(onClick = { pending = null }) { Text("Отмена") }
                        TextButton(onClick = { pending = null; load(item=item, remove=true) }) { Text("Удалить?") }
                    } else TextButton(enabled = !busy,onClick = { pending = item }) { Text("Удалить") }
                }
                HorizontalDivider()
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message.isNotEmpty()) Text(message, Modifier.heightIn(max=54.dp).verticalScroll(rememberScrollState()),
            fontSize=13.sp,color=if(failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
    }
}
