package dev.onlydzzy.dizzydesktop.runtime

import java.io.*
import java.nio.file.*

internal class ProfileStorage(private val home: File) {
    private fun child(parent: File, name: String): File {
        require(name.isNotBlank() && !name.startsWith('.') && name.none { it in "/\\" || it.isISOControl() }) {
            "Недопустимое имя файла"
        }
        val file = File(parent, name)
        require(!Files.isSymbolicLink(file.toPath())) { "Ссылки не поддерживаются" }
        return file
    }

    private fun folder(parts: List<String>): File {
        val dir = parts.fold(home, ::child)
        require(dir.isDirectory && dir.canonicalFile.toPath().startsWith(home.canonicalFile.toPath())) {
            "Папка недоступна"
        }
        return dir
    }

    fun games() {
        for (parts in listOf(listOf("Games"), listOf("Games","Installers"))) {
            val dir = child(folder(parts.dropLast(1)), parts.last())
            check(dir.mkdir() || dir.isDirectory) { "Не удалось открыть диск G" }
        }
    }

    suspend fun verifiedInstaller(parts: List<String>, name: String, fetch: suspend (File) -> Unit,
                                  verified: (File) -> Boolean): String {
        val dir = folder(parts)
        val file = child(dir, name)
        if (!file.exists()) {
            val temp = File.createTempFile(".download", ".part", dir)
            try {
                fetch(temp)
                check(verified(temp)) { "Файл изменился. Проверка не пройдена" }
                Files.move(temp.toPath(), file.toPath())
            } finally { temp.delete() }
        }
        check(verified(file)) { "Файл $name не совпадает с проверенной версией" }
        return name
    }

    fun list(parts: List<String>): List<DizzyFile> =
        (folder(parts).listFiles() ?: throw IOException("Не удалось прочитать папку"))
            .filter { !it.name.startsWith('.') && !Files.isSymbolicLink(it.toPath()) && (it.isDirectory || it.isFile) }
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
            .map { DizzyFile(it.name, it.isDirectory, it.length()) }

    fun create(parts: List<String>, name: String) {
        check(child(folder(parts), name.trim()).mkdir()) { "Не удалось создать папку. Проверьте имя." }
    }

    fun export(parts: List<String>, name: String): InputStream {
        val file = child(folder(parts), name)
        require(file.isFile) { "Файл недоступен" }
        return Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS)
    }

    fun save(parts: List<String>, name: String, input: InputStream, checkActive: () -> Unit): String {
        val parent = folder(parts)
        val ext = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        for (i in 0..999) {
            val candidate = if (i == 0) name else name.take(ext) + " ($i)" + name.drop(ext)
            val file = child(parent, candidate)
            val stream = try {
                Files.newOutputStream(file.toPath(), StandardOpenOption.CREATE_NEW)
            } catch (_: FileAlreadyExistsException) { continue }
            try {
                stream.use { transfer(input, it, checkActive) }
                return candidate
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        }
        throw IOException("Слишком много одноимённых файлов")
    }

    fun transfer(input: InputStream, output: OutputStream, checkActive: () -> Unit) {
        val bytes = ByteArray(65536)
        while (true) {
            checkActive()
            val n = input.read(bytes)
            if (n < 0) break
            output.write(bytes, 0, n)
        }
    }
}

internal suspend fun ProfileStorage.downloadGame(url: String, progress: (Long, Long) -> Unit): String {
    val uri = java.net.URI(url.trim())
    require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null) {
        "Вставьте прямую HTTPS-ссылку на EXE"
    }
    val name = uri.path.substringAfterLast('/')
    require(name.endsWith(".exe", true) && ':' !in name && name.length <= 180) { "Нужна ссылка на файл .exe" }
    val connection = uri.toURL().openConnection() as javax.net.ssl.HttpsURLConnection
    try {
        connection.connectTimeout = 15000
        connection.readTimeout = 45000
        check(connection.responseCode == 200) { "Сервер вернул HTTP ${connection.responseCode}" }
        val expected = connection.contentLengthLong
        val parts = listOf("Games", "Installers")
        games()
        val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]!!
        return connection.inputStream.buffered().use { input ->
            input.mark(2)
            require(input.read() == 77 && input.read() == 90) { "По ссылке нет Windows EXE" }
            input.reset()
            var bytes = 0L
            val stream = object : FilterInputStream(input) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val n = super.read(b, off, len)
                    if (n > 0) {
                        bytes += n
                        progress(bytes, expected)
                    } else if (n < 0 && expected >= 0) check(bytes == expected) { "Загрузка прервалась" }
                    return n
                }
            }
            save(parts, name, stream) { if (!job.isActive) throw kotlinx.coroutines.CancellationException() }
        }
    } finally { connection.disconnect() }
}
