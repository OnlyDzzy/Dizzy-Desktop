package dev.onlydzzy.dizzydesktop.runtime

import java.io.File

internal data class ScreenOptions(
    val monitorWidget: Boolean, val assistant: Boolean, val keepAwake: Boolean,
    val russian: Boolean, val space: Int, val scale: Int, val resolution: Int
) {
    fun encode() = listOf(monitorWidget, assistant, keepAwake, russian, space, scale, resolution).joinToString(" ")

    companion object {
        fun parse(line: String): ScreenOptions {
            val p = line.split(' ')
            require(p.size == 7)
            return ScreenOptions(p[0].toBooleanStrict(), p[1].toBooleanStrict(), p[2].toBooleanStrict(),
                p[3].toBooleanStrict(), p[4].toInt(), p[5].toInt(), p[6].toInt()).also {
                require(it.space in 1..3 && it.scale in 75..125 && it.resolution in 75..125)
            }
        }
    }
}

internal data class ProfileExtras(val phone: ScreenOptions, val monitor: ScreenOptions, val packages: List<String>) {
    fun encode() = (listOf(phone.encode(), monitor.encode()) + packages).joinToString("\n")

    companion object {
        fun parse(text: String): ProfileExtras {
            val lines = text.lines()
            require(lines.size in 2..4098)
            val packages = lines.drop(2)
            require(packages.all { it.length <= 255 && DebianIndex.valid(it) && !it.endsWith('-') })
            return ProfileExtras(ScreenOptions.parse(lines[0]), ScreenOptions.parse(lines[1]), packages.distinct())
        }

        // Desktop IDs often differ from package names. Use dpkg ownership, never Exec strings.
        fun owners(root: File, ids: Set<String>): List<String> {
            if (ids.isEmpty()) return emptyList()
            val paths = ids.map { "/usr/share/applications/$it.desktop" }.toSet()
            val installed = DebianIndex.installed(root)
            val lists = checkNotNull(File(root, "var/lib/dpkg/info").listFiles())
            return lists.asSequence().filter { it.extension == "list" && it.isFile }
                .mapNotNull { file ->
                    val id = file.nameWithoutExtension.substringBefore(':')
                    if (installed[id]?.protected == false && !id.endsWith('-') &&
                        file.useLines { lines -> lines.any { it in paths } }) id else null
                }.distinct().sorted().toList()
        }
    }
}
