package dev.onlydzzy.dizzydesktop.runtime

import java.io.*
import java.nio.file.*

internal fun requireProfileName(name: String) {
    require(name.isNotBlank() && !name.startsWith('.') && name.none { it in "/\\" || it.isISOControl() }) {
        "Недопустимое имя файла"
    }
}

internal class ProfileStorage(private val home: File) {
    private fun child(parent: File, name: String): File {
        requireProfileName(name)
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

    // Called with the profile lock held. Resolve the destination only after all
    // streams have closed. The staging area and HOME are on the same volume.
    fun publishInstaller(staged: File): InstallerLocation {
        val source = staged.toPath()
        val batch = Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)
        check(batch || Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) { "Установщик недоступен" }
        games()
        val parts = listOf("Games", "Installers")
        val parent = folder(parts)
        val names = (parent.list() ?: throw IOException("Не удалось прочитать папку установщиков"))
            .mapTo(mutableSetOf()) { it.lowercase() }
        val name = staged.name
        val split = if (batch) name.length else name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        for (i in 0..999) {
            val suffix = if (i == 0) "" else " (${if (batch) i + 1 else i})"
            val candidate = name.take(split) + suffix + name.drop(split)
            if (candidate.lowercase() in names) continue
            val target = child(parent, candidate).toPath()
            if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) continue
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
            return InstallerLocation(if (batch) parts + candidate else parts, candidate)
        }
        throw IOException("Слишком много одноимённых установщиков")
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
