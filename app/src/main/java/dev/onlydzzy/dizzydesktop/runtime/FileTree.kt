package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import java.io.IOException
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes

// Wine drive mappings can point at / or at another directory in the profile.
internal fun deleteTreeNoFollow(dir: File) {
    if (!Files.exists(dir.toPath(), LinkOption.NOFOLLOW_LINKS)) return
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
