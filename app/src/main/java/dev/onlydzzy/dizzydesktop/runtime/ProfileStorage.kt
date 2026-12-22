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
