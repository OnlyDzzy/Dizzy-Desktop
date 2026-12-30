package dev.onlydzzy.dizzydesktop.runtime

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes

// Wine drive mappings can point at / or at another directory in the profile.
internal fun deleteTreeNoFollow(dir: File) {
    // Unknown (e.g. permission denied) must surface as an error, not success.
    if (Files.notExists(dir.toPath(), LinkOption.NOFOLLOW_LINKS)) return
    Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.delete(file)
            return FileVisitResult.CONTINUE
        }
        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (exc != null) throw exc
            Files.delete(dir)
            return FileVisitResult.CONTINUE
        }
    })
}

// Only the install tree is retired. The Linux home, browser profiles and games
// live outside these directories. A failed cleanup stays visible across restarts.
internal class DebianFiles(private val files: File, testGpu: Boolean) {
    private companion object {
        // Each display creates its own manager for the same installation.
        val firefoxSetup = Mutex()
    }

    val root = File(files, "linux/debian/rootfs")
    val firefox = File(files, "linux/firefox")
    val gpu = File(files, if (testGpu) "linux/gpu-test" else "linux/gpu-38")
    private val retired = File(root.parentFile, "rootfs.removing")
    val pending get() = Files.exists(retired.toPath(), LinkOption.NOFOLLOW_LINKS)

    fun checkParents() {
        for (dir in listOf(File(files, "linux"), root.parentFile!!)) {
            check(!Files.isSymbolicLink(dir.toPath())) { "Каталог среды заменён ссылкой" }
        }
    }

    suspend fun ensureFirefox(revision: String, prepare: suspend (File) -> Unit) {
        firefoxSetup.withLock {
            currentCoroutineContext().ensureActive()
            checkParents()
            val marker = firefox.resolve(".installed")
            if (marker.isFile && marker.readText() == revision) return
            val partial = File(firefox.parentFile, "firefox.partial")
            deleteTreeNoFollow(partial)
            try {
                prepare(partial)
                currentCoroutineContext().ensureActive()
                partial.resolve(".installed").writeText(revision)
                deleteTreeNoFollow(firefox)
                check(partial.renameTo(firefox)) { "Не удалось установить Firefox" }
            } finally {
                deleteTreeNoFollow(partial)
            }
        }
    }

    fun remove() {
        checkParents()
        if (!pending) {
            // Atomic rename keeps an interrupted removal from looking installed.
            Files.move(root.toPath(), retired.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        deleteTreeNoFollow(firefox)
        deleteTreeNoFollow(gpu)
        deleteTreeNoFollow(retired)
    }
}
