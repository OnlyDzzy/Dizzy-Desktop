package dev.onlydzzy.dizzydesktop.ui

import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.onlydzzy.dizzydesktop.runtime.*
import kotlinx.coroutines.*

@Composable
internal fun ProfileBrowser(manager: DebianRuntimeManager, gaming: Boolean, active: Boolean, steamLinuxAction: String,
                            launchProgram: (List<String>) -> Unit) {
    val context = LocalContext.current
    val graphics = remember { context.getSharedPreferences("graphics", android.content.Context.MODE_PRIVATE) }
    var fastSteam by remember { mutableStateOf(graphics.getBoolean("steamFast", true)) }
    var pageScroll by remember { mutableStateOf(graphics.getBoolean("steamPageScroll", false)) }
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val games = listOf("Games")
    val installers = games + "Installers"
    var path by rememberSaveable { mutableStateOf(if (gaming) games else emptyList<String>()) }
    var selected by rememberSaveable { mutableStateOf("") }
    var rows by remember { mutableStateOf(emptyList<DizzyFile>()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var executable by remember { mutableStateOf<String?>(null) }
    var download by remember { mutableStateOf<String?>(null) }
    var transfer by remember { mutableStateOf<Job?>(null) }
    var steamReady by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(path, refresh, active) {
        rows = emptyList()
        try {
            rows = manager.withProfileFiles { storage ->
                if (gaming) {
                    storage.games()
                    steamReady = runCatching { storage.wineCommand(games + "Steam", "steam.exe") }.isSuccess
                }
                storage.list(path)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { status = "Не удалось открыть папку" }
    }
    fun runTransfer(operation: suspend () -> String) {
        busy = true
        status = ""
        progress = null
        transfer = scope.launch {
            try { status = operation() }
            catch (e: CancellationException) { status = "Отменено"; throw e }
            catch (e: Exception) {
                status = if (e is java.io.IOException) "Не удалось скопировать файл. Проверьте доступ и свободное место."
                    else e.message ?: "Не удалось скопировать файл"
            }
            finally { busy = false; refresh++ }
        }
    }
    fun runOperation(operation: suspend CoroutineScope.(List<String>, ProfileStorage) -> String) {
        val target = path
        runTransfer { manager.withProfileFiles { coroutineScope { operation(target, it) } } }
    }
    fun reportTransfer(label: String, part: InstallerProgress) {
        val size = part.size?.takeIf { it > 0 }
        progress = size?.let { (part.bytes.toDouble() / it).toFloat().coerceIn(0f, 1f) }
        val amount = Formatter.formatShortFileSize(context, part.bytes) +
            (size?.let { " из " + Formatter.formatShortFileSize(context, it) } ?: "")
        status = "$label ${part.index} из ${part.count} · $amount · ${part.name}"
    }
    val importer = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runOperation { parts, files ->
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Документ"
            val saved = requireNotNull(resolver.openInputStream(uri)).use { input ->
                files.save(parts, name, input) { ensureActive() }
            }
            "Скопировано в Debian · $saved"
        }
    }
    val gameImporter = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) runTransfer {
            status = "Проверяем выбранные файлы"
            val parts = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    ensureActive()
                    val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
                    resolver.query(uri, columns, null, null, null)?.use { cursor ->
                        check(cursor.moveToFirst()) { "Файл недоступен" }
                        val name = cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                            ?: error("Нет имени файла")
                        val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                        val size = if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index).takeIf { it >= 0 } else null
                        InstallerPart(name, size) { checkNotNull(resolver.openInputStream(uri)) { "Файл недоступен" } }
                    } ?: error("Не удалось прочитать сведения о файле")
                }
            }
            val saved = manager.gameTransfers.importGame(parts) { reportTransfer("Импорт", it) }
            path = saved.path
            "Добавлено файлов: ${parts.size} · ${saved.name}"
        }
    }
    val exporter = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        val name = selected
        if (uri != null) runOperation { parts, files ->
            files.export(parts, name).use { input ->
                requireNotNull(resolver.openOutputStream(uri,"wt")).use { output ->
                    files.transfer(input, output) { ensureActive() }
                }
            }
            "Сохранено в Android · $name"
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal=10.dp)) {
        Row(Modifier.fillMaxWidth().height(38.dp),verticalAlignment=Alignment.CenterVertically) {
            TextButton(enabled = path.isNotEmpty() && (!gaming || path != games) && !busy, onClick = { path = path.dropLast(1); status = "" }) { Text("↑ Вверх") }
            Text(if (gaming) "G:\\" + path.drop(1).joinToString("\\") else (listOf("/home/dizzy")+path).joinToString("/"),Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
            if (gaming) TextButton(onClick = {
                pageScroll = !pageScroll
                graphics.edit().putBoolean("steamPageScroll", pageScroll).apply()
                status = if (pageScroll) "Steam Linux · выберите список в библиотеке. Колесо отправляет Page Up и Page Down"
                    else "Steam Linux · обычная прокрутка колесом"
            }) { Text(if (pageScroll) "Колесо · Страницы" else "Колесо · Обычно") }
            if (gaming) TextButton(onClick = {
                fastSteam = !fastSteam
                graphics.edit().putBoolean("steamFast", fastSteam).apply()
                status = "Режим вступит в силу при следующем запуске Steam Linux"
            }) { Text(if (fastSteam) "Steam · Быстрый" else "Steam · Чёткий") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).height(40.dp)) {
            if (busy) TextButton(onClick = { transfer?.cancel(); status = "Отменено" }) { Text("Отмена") }
            if (gaming) {
                Button(enabled = !busy, onClick = { launchProgram(DesktopBackend.steamLinux) }) { Text(steamLinuxAction) }
                Button(enabled = !busy, onClick = {
                    runOperation { _, files ->
                        files.games()
                        val name = if (steamReady) "steam.exe" else fetchSteam(files)
                        withContext(Dispatchers.Main) { path = games + "Steam"; executable = name }
                        if (steamReady) "" else "Steam x64 · SHA-256 проверена"
                    }
                }) { Text(if (steamReady) "Steam Windows" else "Установить Steam Windows") }
                TextButton(enabled = !busy, onClick = { download = "" }) { Text("По ссылке") }
                TextButton(enabled = !busy, onClick = { gameImporter.launch(arrayOf("*/*")) }) { Text("Импорт игры") }
                TextButton(enabled = !busy, onClick = { path = installers; status = "" }) { Text("Установщики") }
            }
            TextButton(enabled = !busy, onClick = {
                runOperation { _, files ->
                    files.games()
                    withContext(Dispatchers.Main) { path = games }
                    ""
                }
            }) { Text("Игры · G:") }
            if (!gaming) TextButton(enabled = !busy, onClick = { importer.launch(arrayOf("*/*")) }) { Text("Из Android") }
            TextButton(enabled = !busy, onClick = { newFolder = "" }) { Text("+ Папка") }
            TextButton(enabled = !busy, onClick = { refresh++; status = "" }) { Text("Обновить") }
        }
        if (busy) {
            val fraction = progress
            if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        }
        if (status.isNotEmpty()) Text(status, color=MaterialTheme.colorScheme.secondary, maxLines=1,overflow=TextOverflow.Ellipsis)
        key(path) {
            LazyColumn(Modifier.weight(1f)) {
                if (gaming && path == games) item {
                    Text("Steam Linux · экспериментальный запуск. Устанавливайте игры в G:\\Название игры. Для запуска откройте папку игры и нажмите EXE.", style=MaterialTheme.typography.bodySmall)
                }
                if (rows.isEmpty() && !busy) item { Text("Нет файлов",Modifier.padding(10.dp)) }
                items(rows, key={ it.name }) { entry ->
                    Row(Modifier.fillMaxWidth().clickable(enabled=!busy) {
                        if (entry.directory) {
                            path = path + entry.name
                            status = ""
                        } else if (entry.name.endsWith(".exe", true)) {
                            executable = entry.name
                        } else {
                            selected = entry.name
                            exporter.launch(entry.name)
                        }
                    }.padding(horizontal=8.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                        Glyph(if(entry.directory) 1 else 3, MaterialTheme.colorScheme.secondary, 20.dp)
                        Text(entry.name,Modifier.weight(1f).padding(horizontal=8.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(if(entry.directory) "›" else if(entry.name.endsWith(".exe", true)) "Запустить · Wine" else Formatter.formatShortFileSize(context,entry.size)+"  ·  В Android",
                            color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
    executable?.let { name ->
        AlertDialog(onDismissRequest = { executable = null }, title = { Text(name, maxLines = 2) },
            text = { Text("Запускайте только доверенные EXE. Для игр выбирайте диск G:. Программа получит доступ к файлам профиля и диску C. Настройки Wine сохраняются.") },
            confirmButton = {
                if (path.firstOrNull() == "Games" && path.getOrNull(1) !in listOf("Installers", "Steam")) {
                    TextButton(onClick = {
                        executable = null
                        runOperation { parts, _ ->
                            val args = manager.gameCommand(parts, name)
                            withContext(Dispatchers.Main) { launchProgram(args) }
                            ""
                        }
                    }) { Text("Proton") }
                }
                TextButton(onClick = {
                executable = null
                runOperation { parts, storage ->
                    check(manager.installed()) { "Сначала установите Debian" }
                    val args = storage.wineCommand(parts, name)
                    withContext(Dispatchers.Main) { launchProgram(args) }
                    ""
                }
            }) { Text("Запустить в Wine") } },
            dismissButton = {
                TextButton(onClick = { executable = null; selected = name; exporter.launch(name) }) { Text("В Android") }
                TextButton(onClick = { executable = null }) { Text("Отмена") }
            })
    }
    download?.let { url ->
        AlertDialog(onDismissRequest = { download = null }, title = { Text("Скачать в G:\\Installers") },
            text = { OutlinedTextField(url, { download = it }, singleLine = true,
                label = { Text("Прямая HTTPS-ссылка на EXE") }) },
            confirmButton = { TextButton(enabled = url.isNotBlank(), onClick = {
                download = null
                runTransfer {
                    status = "Подключаемся к серверу"
                    val saved = manager.gameTransfers.downloadGame(url) { reportTransfer("Загрузка", it) }
                    path = saved.path
                    "Скачано · ${saved.name}"
                }
            }) { Text("Скачать") } },
            dismissButton = { TextButton(onClick = { download = null }) { Text("Отмена") } })
    }
    newFolder?.let { name ->
        AlertDialog(onDismissRequest={ newFolder=null }, title={ Text("Новая папка") },
            text={ OutlinedTextField(name,{ newFolder=it },singleLine=true,label={ Text("Название") }) },
            confirmButton={ TextButton(enabled=name.isNotBlank(),onClick={
                newFolder=null
                runOperation { parts, files -> files.create(parts,name); "Папка создана" }
            }) { Text("Создать") } },
            dismissButton={ TextButton(onClick={ newFolder=null }) { Text("Отмена") } })
    }
}
