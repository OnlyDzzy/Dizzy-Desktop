package dev.onlydzzy.dizzydesktop.ui

internal data class ProcessReading(val pid: Int, val start: Long, val ticks: Long, val rss: Long, val pss: Long?)

internal fun processReading(pid: Int, stat: String, pageSize: Long, pss: Long?): ProcessReading? {
    // Field 3 follows the last ')' because the process name may contain spaces and parentheses.
    val fields = stat.substringAfterLast(") ", "").split(' ')
    if (fields.size < 22) return null
    val user = fields[11].toLongOrNull() ?: return null
    val kernel = fields[12].toLongOrNull() ?: return null
    val start = fields[19].toLongOrNull() ?: return null
    val pages = fields[21].toLongOrNull() ?: return null
    return ProcessReading(pid, start, user + kernel, pages * pageSize, pss)
}

internal fun processUsage(previous: List<ProcessReading>, current: List<ProcessReading>,
                          elapsedMs: Long, hz: Long, cores: Int): Float? {
    if (elapsedMs <= 0 || hz <= 0 || cores <= 0) return null
    val last = previous.associateBy { it.pid }
    val deltas = current.mapNotNull { p ->
        last[p.pid]?.takeIf { it.start == p.start }?.let { (p.ticks - it.ticks).coerceAtLeast(0) }
    }
    if (deltas.isEmpty()) return null
    return (deltas.sum() * 1000.0 / hz / elapsedMs / cores).coerceIn(0.0, 1.0).toFloat()
}
