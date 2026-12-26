package dev.onlydzzy.dizzydesktop.runtime

/** Only display input reported by the Debian client, never Android's raw input. */
internal class WevEvents {
    private var clicks = 0
    private var position = ""
    private val coordinates = Regex("""x, y: (-?[0-9.]+), (-?[0-9.]+)""")

    fun accept(line: String): String? {
        if ("wl_pointer]" !in line && "wl_touch]" !in line) return null
        val event = line.substringAfter("] ")
        val kind = event.substringBefore(':')
        if (kind == "frame") return null
        if (kind == "down" || kind == "button" && "(pressed)" in event) clicks++
        coordinates.find(event)?.let {
            val x = it.groupValues[1].toDoubleOrNull()?.toInt() ?: return@let
            val y = it.groupValues[2].toDoubleOrNull()?.toInt() ?: return@let
            position = "   X $x   Y $y"
        }
        val action = when (kind) {
            "button" -> when {
                "(right)" in event -> "Правая кнопка"
                "(middle)" in event -> "Средняя кнопка"
                else -> "Левая кнопка"
            }
            "motion" -> "Движение"
            "axis" -> "Прокрутка"
            "enter" -> "Указатель в окне"
            "leave" -> "Указатель вне окна"
            else -> return null
        }
        return "Нажатий · $clicks$position   $action"
    }
}
