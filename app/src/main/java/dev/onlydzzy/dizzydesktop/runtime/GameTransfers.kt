package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class InstallerPart(val name: String, val size: Long?, val open: () -> InputStream)
internal data class InstallerLocation(val path: List<String>, val name: String)
internal data class InstallerProgress(val index: Int, val count: Int, val name: String, val bytes: Long, val size: Long?)

internal class GameTransfers(
    private val root: File,
    private val access: RuntimeAccess,
    private val publish: suspend (File) -> InstallerLocation,
) {
    // Both displays use this private directory outside the profile. Reap only
    // leftovers from a previous process, never another window's active transfer.
    private companion object {
        val initialized = mutableSetOf<File>()
        val temporary = Regex("transfer-[0-9]+")

        @Synchronized fun begin(root: File): File {
            check(root.mkdir() || Files.isDirectory(root.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                "Не удалось создать временную папку установщиков"
            }
            if (root !in initialized) {
                checkNotNull(root.listFiles()).filter { it.name.matches(temporary) }.forEach(::deleteTreeNoFollow)
                initialized.add(root)
            }
            return Files.createTempDirectory(root.toPath(), "transfer-").toFile()
        }
    }

    suspend fun importGame(parts: List<InstallerPart>, report: (InstallerProgress) -> Unit): InstallerLocation =
        transfer { stage -> prepare(stage, parts, report) }

    suspend fun downloadGame(
        url: String,
        connect: (URI) -> HttpURLConnection = { it.toURL().openConnection() as HttpsURLConnection },
        report: (InstallerProgress) -> Unit,
    ): InstallerLocation = transfer { stage ->
        val uri = URI(url.trim())
        require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null) {
            "Вставьте прямую HTTPS-ссылку на EXE"
        }
        val name = uri.path.substringAfterLast('/')
        require(name.endsWith(".exe", true) && ':' !in name && name.length <= 180) { "Нужна ссылка на файл .exe" }
        requireProfileName(name)
        val connection = connect(uri)
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 45000
            connection.setRequestProperty("Accept-Encoding", "identity")
            check(connection.responseCode == 200) { "Сервер вернул HTTP ${connection.responseCode}" }
            val part = InstallerPart(name, connection.contentLengthLong.takeIf { it >= 0 }) { connection.inputStream }
            prepare(stage, listOf(part), report, requireExe = true)
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun transfer(prepare: suspend (File) -> File): InstallerLocation = withContext(Dispatchers.IO) {
        // Reserve the profile against replacement without holding the package
        // manager lock during a potentially long network or document read.
        access.client {
            val stage = begin(root)
            try {
                val ready = prepare(stage)
                currentCoroutineContext().ensureActive()
                publish(ready)
            } finally {
                deleteTreeNoFollow(stage)
            }
        }
    }

    private suspend fun prepare(stage: File, parts: List<InstallerPart>, report: (InstallerProgress) -> Unit,
                                requireExe: Boolean = false): File {
        require(parts.isNotEmpty())
        val names = mutableSetOf<String>()
        for (part in parts) {
            requireProfileName(part.name)
            require(':' !in part.name) { "Выберите файлы без двоеточия в имени" }
            require(names.add(part.name.lowercase())) { "Выберите файлы с разными именами" }
        }
        val destination = if (parts.size == 1) stage else {
            val base = parts.firstOrNull { it.name.endsWith(".exe", true) }?.name
                ?.dropLast(4)?.take(60)?.trim()?.takeIf { it.isNotBlank() } ?: "Игра"
            requireProfileName(base)
            Files.createDirectory(stage.resolve(base).toPath()).toFile()
        }
        val buffer = ByteArray(65536)
        for ((i, part) in parts.withIndex()) {
            currentCoroutineContext().ensureActive()
            var bytes = 0L
            var last = 0L
            fun progress() {
                last = bytes
                report(InstallerProgress(i + 1, parts.size, part.name, bytes, part.size))
            }
            progress()
            part.open().buffered().use { input ->
                if (requireExe) {
                    input.mark(2)
                    require(input.read() == 77 && input.read() == 90) { "По ссылке нет Windows EXE" }
                    input.reset()
                }
                Files.newOutputStream(destination.resolve(part.name).toPath(), StandardOpenOption.CREATE_NEW).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        bytes += read
                        check(part.size == null || bytes <= part.size) { "Размер файла ${part.name} изменился" }
                        output.write(buffer, 0, read)
                        if (bytes - last >= 1_048_576) progress()
                    }
                }
            }
            check(part.size == null || bytes == part.size) { "Файл ${part.name} скопирован не полностью" }
            if (last != bytes) progress()
        }
        return if (parts.size == 1) stage.resolve(parts.single().name) else destination
    }
}
