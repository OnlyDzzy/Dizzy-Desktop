package dev.onlydzzy.dizzydesktop.runtime

internal data class FrameStats(val fps: Float, val meanMs: Float?, val p95Ms: Float?)

/** Main-thread TextureView updates, not dispatch iterations or screen refreshes. */
internal class FrameMeter {
    @Volatile var gles = false
    private val times = LongArray(1024)
    private var count = 0
    private var next = 0
    fun reset() { count = 0; next = 0 }
    var totalFrames = 0L
        private set
    fun record(now: Long) {
        totalFrames++
        times[next] = now
        next = (next + 1) % times.size
        count = minOf(count + 1, times.size)
    }

    fun sample(now: Long): FrameStats {
        val intervals = mutableListOf<Long>()
        var frames = 0
        var newer = 0L
        for (i in 1..count) {
            val t = times[(next - i + times.size) % times.size]
            if (now - t >= 2_000_000_000L) break
            if (frames > 0) intervals.add(newer - t)
            newer = t
            frames++
        }
        intervals.sort()
        return FrameStats(frames / 2f, intervals.takeIf { it.isNotEmpty() }?.let {
            (it.average() / 1e6).toFloat()
        }, intervals.getOrNull((intervals.size * 95 + 99) / 100 - 1)?.div(1e6f))
    }
}
