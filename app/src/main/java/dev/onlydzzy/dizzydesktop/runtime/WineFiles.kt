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
    windows32(parts, name)
    return DesktopBackend.wineArgs.take(2) + (WINE_HOME + (parts + name).joinToString("/"))
}

internal fun ProfileStorage.windows32(parts: List<String>, name: String): Boolean {
    val invalid = "Нужен EXE для Windows x86 или x86-64"
    try {
        DataInputStream(export(parts, name).buffered()).use { input ->
            fun word() = java.lang.Short.reverseBytes(input.readShort()).toInt() and 65535
            fun skip(n: Int) = require(input.skipBytes(n) == n) { invalid }
            require(word() == 0x5a4d) { invalid }
            skip(58)
            val offset = Integer.reverseBytes(input.readInt())
            require(offset in 64..1048576) { invalid }
            skip(offset - 64)
            require(input.readInt() == 0x50450000) { invalid }
            val machine = word()
            skip(14)
            require(word() >= 2 && word() and 0x2002 == 2) { invalid }
            return when (machine to word()) {
                0x8664 to 0x20b -> false
                0x14c to 0x10b -> true
                else -> throw IllegalArgumentException(invalid)
            }
        }
    } catch (_: EOFException) {
        throw IllegalArgumentException(invalid)
    }
}

internal fun linkGames(prefix: File) {
    val drives = File(prefix, "dosdevices").toPath()
    if (!Files.exists(drives, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(drives)
    check(Files.isDirectory(drives, LinkOption.NOFOLLOW_LINKS))
    for ((name, dest) in mapOf("c:" to "../drive_c", "z:" to "/")) {
        val link = drives.resolve(name)
        if (!Files.exists(link, LinkOption.NOFOLLOW_LINKS)) Files.createSymbolicLink(link, java.nio.file.Paths.get(dest))
    }
    val g = drives.resolve("g:")
    val target = java.nio.file.Paths.get("/home/dizzy/Games")
    if (!Files.exists(g, LinkOption.NOFOLLOW_LINKS)) Files.createSymbolicLink(g, target)
    check(Files.isSymbolicLink(g) && Files.readSymbolicLink(g) == target) { "Диск G уже занят" }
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

internal fun protonScript(home: File): String? {
    val common = File(home, ".local/share/Steam/steamapps/common")
    val tool = common.listFiles()?.filter { it.name.startsWith("Proton ") &&
        File(it, "proton").isFile && File(it, "files/bin").isDirectory &&
        File(it, "proton").canonicalFile == File(home.canonicalFile, ".local/share/Steam/steamapps/common/${it.name}/proton")
    }?.maxByOrNull { it.lastModified() } ?: return null
    return WINE_HOME + ".local/share/Steam/steamapps/common/" + tool.name + "/proton"
}

internal fun protonCommand(home: File, parts: List<String>, name: String): List<String> {
    require(parts.firstOrNull() == "Games" && parts.getOrNull(1) !in listOf("Installers", "Steam"))
    val exe = ProfileStorage(home).wineCommand(parts, name).last()
    val script = checkNotNull(protonScript(home)) { "Сначала установите Proton через библиотеку Steam Linux → Инструменты" }
    return DesktopBackend.protonRunner + listOf(script, "run", exe)
}
