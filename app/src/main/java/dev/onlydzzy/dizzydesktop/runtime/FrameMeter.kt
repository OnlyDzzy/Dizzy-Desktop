package dev.onlydzzy.dizzydesktop.runtime

internal data class FrameStats(val fps: Float, val meanMs: Float?, val p95Ms: Float?, val clientFps: Float)

/** Android TextureView callbacks and Linux base buffers, both over the last two seconds. */
internal class FrameMeter {
    @Volatile var gles = false
    private val times = LongArray(1024)
    private var count = 0
    private var next = 0
    // The dispatcher may run on another thread. Never hold this lock during
    // rendering or while sorting the Android frame intervals.
    private val clientTimes = LongArray(1024)
    private var clientCount = 0
    private var clientNext = 0

    fun recordClient(now: Long, mapped: Int) = synchronized(clientTimes) {
        val n = mapped.coerceIn(0, clientTimes.size)
        repeat(n) {
            clientTimes[clientNext] = now
            clientNext = (clientNext + 1) % clientTimes.size
        }
        clientCount = (clientCount + n).coerceAtMost(clientTimes.size)
    }

    private fun clientRate(now: Long): Float = synchronized(clientTimes) {
        var frames = 0
        for (i in 1..clientCount) {
            val t = clientTimes[(clientNext - i + clientTimes.size) % clientTimes.size]
            if (now - t >= 2_000_000_000L) break
            if (t <= now) frames++
        }
        frames / 2f
    }

    fun reset() {
        count = 0
        next = 0
        synchronized(clientTimes) { clientCount = 0; clientNext = 0 }
    }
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
        }, intervals.getOrNull((intervals.size * 95 + 99) / 100 - 1)?.div(1e6f), clientRate(now))
    }
}
