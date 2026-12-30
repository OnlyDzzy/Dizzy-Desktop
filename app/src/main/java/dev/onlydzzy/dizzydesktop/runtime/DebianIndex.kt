package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import java.io.Reader

data class DebianPackage(
    val id: String, val category: String, val description: String, val version: String,
    val sizeKiB: Long, val installed: String? = null, val protected: Boolean = false
) {
    val update get() = installed != null && DebianIndex.compare(version, installed) > 0
    val name get() = when (id) {
        "firefox-esr" -> "Firefox ESR"
        "gnome-system-monitor" -> "Системный монитор"
        "telegram-desktop" -> "Telegram Desktop"
        "thunderbird" -> "Thunderbird"
        "chromium" -> "Chromium"
        "keepassxc" -> "KeePassXC"
        "filezilla" -> "FileZilla"
        "obs-studio" -> "OBS Studio"
        "transmission-gtk" -> "Transmission"
        "evince" -> "Просмотр документов"
        else -> id
    }
}

internal object DebianIndex {
    private val idPattern = Regex("[a-z0-9][a-z0-9+.-]+")
    fun valid(id: String) = idPattern.matches(id)

    // Debian epoch, upstream version and revision. Numeric runs may exceed Long.
    fun compare(left: String, right: String): Int {
        fun order(c: Char?) = when {
            c == '~' -> -1
            c == null || c.isDigit() -> 0
            c.isLetter() -> c.code
            else -> c.code + 256
        }
        fun part(a: String, b: String): Int {
            var i = 0
            var j = 0
            while (i < a.length || j < b.length) {
                val x = a.getOrNull(i)
                val y = b.getOrNull(j)
                if (x?.isDigit() == false || y?.isDigit() == false) {
                    val diff = order(x) - order(y)
                    if (diff != 0) return diff
                    i++
                    j++
                } else {
                    while (a.getOrNull(i) == '0') i++
                    while (b.getOrNull(j) == '0') j++
                    val start = i
                    val other = j
                    while (a.getOrNull(i)?.isDigit() == true) i++
                    while (b.getOrNull(j)?.isDigit() == true) j++
                    val length = (i-start) - (j-other)
                    if (length != 0) return length
                    val diff = a.substring(start,i).compareTo(b.substring(other,j))
                    if (diff != 0) return diff
                }
            }
            return 0
        }
        val epoch = part(left.substringBefore(':',"0"), right.substringBefore(':',"0"))
        if (epoch != 0) return epoch
        val a = left.substringAfter(':')
        val b = right.substringAfter(':')
        val upstream = part(a.substringBeforeLast('-'), b.substringBeforeLast('-'))
        return if (upstream != 0) upstream else part(a.substringAfterLast('-', "0"), b.substringAfterLast('-', "0"))
    }

    private fun category(section: String) = when (section.substringAfterLast('/')) {
        "web","net","mail","comm","news" -> "Интернет"
        "graphics","photography" -> "Графика"
        "sound","video","multimedia" -> "Мультимедиа"
        "games" -> "Игры"
        "editors","text","office","wordprocessors" -> "Офис"
        "devel","python","java","rust","golang","perl","javascript" -> "Разработка"
        "libs","libdevel" -> "Библиотеки"
        "gnome","kde","x11","xfce","lxde" -> "Рабочий стол"
        else -> "Система"
    }

    fun parse(reader: Reader, status: Boolean, accept: (DebianPackage) -> Unit) {
        var id = ""
        var version = ""
        var section = ""
        var description = ""
        var size = 0L
        var installed = false
        var protected = false
        fun finish() {
            if (valid(id) && version.isNotEmpty() && (!status || installed))
                accept(DebianPackage(id,category(section),description,version,size,
                    if (status) version else null,protected))
            id = ""
            version = ""
            section = ""
            description = ""
            size = 0
            installed = false
            protected = false
        }
        reader.buffered(65536).useLines { lines ->
            for (line in lines) when {
                line.isEmpty() -> finish()
                line.startsWith("Package: ") -> id = line.substring(9)
                line.startsWith("Version: ") -> version = line.substring(9)
                line.startsWith("Section: ") -> section = line.substring(9)
                line.startsWith("Installed-Size: ") -> size = line.substring(16).toLongOrNull() ?: 0
                line.startsWith("Description: ") -> description = line.substring(13)
                line.startsWith("Status: ") -> installed = line.endsWith(" ok installed")
                line == "Essential: yes" || line == "Protected: yes" || line == "Priority: required" -> protected = true
            }
            finish()
        }
    }

    fun installed(root: File) = buildMap {
        parse(File(root,"var/lib/dpkg/status").reader(),true) { put(it.id,it) }
    }

    fun read(indexes: List<File>, installed: Map<String,DebianPackage>,
             candidates: (List<String>) -> Map<String, String?>): List<DebianPackage> {
        val packages = HashMap<String,DebianPackage>()
        val alternatives = mutableMapOf<String, MutableList<DebianPackage>>()
        for (index in indexes) parse(index.reader(),false) { item ->
            val first = packages.putIfAbsent(item.id, item)
            if (first != null && item.version != first.version) {
                alternatives.getOrPut(item.id) { mutableListOf(first) }.add(item)
            }
        }
        check(packages.isNotEmpty()) { "Индекс Debian пуст. Нажмите «Обновить»." }
        // Keep the description and installed size of the selected version.
        // Do not spawn a separate PRoot for every row in the catalog.
        for ((id, local) in installed) {
            val indexed = packages[id] ?: continue
            if (indexed.version != local.version) alternatives.getOrPut(id) { mutableListOf(indexed) }
        }
        if (alternatives.isNotEmpty()) {
            val policy = candidates(alternatives.keys.toList())
            for ((id, versions) in alternatives) {
                check(id in policy) { "Не удалось определить версию $id в APT. Обновите каталог." }
                val selected = versions.firstOrNull { it.version == policy[id] }
                if (selected == null) packages.remove(id) else packages[id] = selected
            }
        }
        for ((id, local) in installed) {
            val selected = packages[id]
            packages[id] = if (selected == null || compare(selected.version, local.version) < 0) local
                else selected.copy(installed=local.version,protected=local.protected)
        }
        val featured = listOf("firefox-esr","telegram-desktop","gnome-system-monitor","galculator","gimp","vlc","libreoffice")
        val sorted = packages.values.sortedBy { it.id }.toMutableList()
        for (id in featured.asReversed()) packages[id]?.let { sorted.remove(it); sorted.add(0,it) }
        return sorted
    }
}
