package dev.onlydzzy.dizzydesktop.runtime

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

internal const val WINE_HOME = "/home/dizzy/"

// Keep the path in one argv element. Never pass a document name to a shell.
internal fun ProfileStorage.wineCommand(parts: List<String>, name: String): List<String> {
    require(name.endsWith(".exe", true) && (parts + name).none { ':' in it }) {
        "Выберите EXE без двоеточия в пути"
    }
    val invalid = "Нужен исполняемый файл Windows x86-64 (PE32+)"
    try {
        DataInputStream(export(parts, name).buffered()).use { input ->
            fun word() = java.lang.Short.reverseBytes(input.readShort()).toInt() and 65535
            fun skip(n: Int) = require(input.skipBytes(n) == n) { invalid }
            require(word() == 0x5a4d) { invalid }
            skip(58)
            val offset = Integer.reverseBytes(input.readInt())
            require(offset in 64..1048576) { invalid }
            skip(offset - 64)
            require(input.readInt() == 0x50450000 && word() == 0x8664) { invalid }
            skip(14)
            require(word() >= 2 && word() and 0x2002 == 2 && word() == 0x20b) { invalid }
        }
    } catch (_: EOFException) {
        throw IllegalArgumentException(invalid)
    }
    return DesktopBackend.wineArgs.take(2) + (WINE_HOME + (parts + name).joinToString("/"))
}

internal fun prepareWinePrefix(prefix: File, zlib: File) {
    var dir = prefix
    for (segment in listOf("", "drive_c", "windows", "system32")) {
        if (segment.isNotEmpty()) dir = File(dir, segment)
        if (!dir.exists()) dir.mkdirs()
        check(Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS)) { "Папка Wine недоступна" }
    }
    val dll = File(dir, "zlib1.dll")
    if (!Files.exists(dll.toPath(), LinkOption.NOFOLLOW_LINKS)) {
        val temp = File.createTempFile("zlib", ".tmp", dir)
        try {
            zlib.copyTo(temp, overwrite = true)
            check(temp.renameTo(dll))
        } finally { temp.delete() }
    }
}
