package dev.onlydzzy.dizzydesktop.runtime

import kotlin.math.abs

/** Optional Steam fallback for lists that ignore X11 wheel events.
 * Linux evdev page keys go to the focused control. Never click to acquire focus.
 */
internal class SteamPageScroll {
    private var remainder = 0f
    private var lastTime = 0L

    fun reset() { remainder = 0f }

    fun send(delta: Float, time: Long, key: (Int) -> Boolean) {
        if (!delta.isFinite() || delta == 0f) return
        if (time - lastTime !in 0L..500L || delta * remainder < 0f) reset()
        lastTime = time
        remainder += delta.coerceIn(-3f, 3f)
        while (abs(remainder) >= 1f) {
            val down = remainder > 0
            if (!key(if (down) 109 else 104)) {
                reset()
                return
            }
            remainder += if (down) -1f else 1f
        }
    }
}
