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
internal fun ProfileBrowser(manager: DebianRuntimeManager, launchWine: (List<String>) -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var path by rememberSaveable { mutableStateOf(listOf<String>()) }
    var selected by rememberSaveable { mutableStateOf("") }
    var rows by remember { mutableStateOf(emptyList<DizzyFile>()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var executable by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(path, refresh) {
        rows = emptyList()
        try {
            rows = manager.withProfileFiles { it.list(path) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { status = "Не удалось открыть папку" }
    }
    fun runOperation(operation: suspend CoroutineScope.(List<String>, ProfileStorage) -> String) {
        val target = path
        busy = true
        status = ""
        scope.launch {
            try { status = manager.withProfileFiles { operation(target, it) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.message ?: "Не удалось скопировать файл" }
            finally { busy = false; refresh++ }
        }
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
            TextButton(enabled = path.isNotEmpty() && !busy, onClick = { path = path.dropLast(1); status = "" }) { Text("↑ Вверх") }
            Text((listOf("/home/dizzy")+path).joinToString("/"),Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).height(40.dp)) {
            TextButton(enabled = !busy, onClick = { importer.launch(arrayOf("*/*")) }) { Text("Из Android") }
            TextButton(enabled = !busy, onClick = { newFolder = "" }) { Text("+ Папка") }
            TextButton(enabled = !busy, onClick = { refresh++; status = "" }) { Text("Обновить") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status, color=MaterialTheme.colorScheme.secondary, maxLines=1,overflow=TextOverflow.Ellipsis)
        key(path) {
            LazyColumn(Modifier.weight(1f)) {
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
            text = { Text("Запускайте только доверенные EXE x86-64. Программа получит доступ к файлам профиля и диску C. Настройки Wine сохраняются.") },
            confirmButton = { TextButton(onClick = {
                executable = null
                runOperation { parts, storage ->
                    check(manager.installed()) { "Сначала установите Debian" }
                    val args = storage.wineCommand(parts, name)
                    withContext(Dispatchers.Main) { launchWine(args) }
                    ""
                }
            }) { Text("Запустить в Wine") } },
            dismissButton = {
                TextButton(onClick = { executable = null; selected = name; exporter.launch(name) }) { Text("В Android") }
                TextButton(onClick = { executable = null }) { Text("Отмена") }
            })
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
