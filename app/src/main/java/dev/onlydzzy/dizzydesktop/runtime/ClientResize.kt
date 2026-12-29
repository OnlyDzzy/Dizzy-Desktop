package dev.onlydzzy.dizzydesktop.runtime

import kotlin.math.roundToInt

// Wayland SHM accepts up to 4096 pixels per side. Fit both axes together.
internal fun clientViewport(width: Int, height: Int, fastSteam: Boolean): Pair<Int, Int> {
    val (w, h) = steamViewport(width.coerceAtLeast(320), height.coerceAtLeast(180), fastSteam)
    val scale = minOf(1.0, 4096.0 / maxOf(w, h))
    return (w * scale).roundToInt().coerceAtLeast(320) to
        (h * scale).roundToInt().coerceAtLeast(180)
}

// Steam's software renderer reallocates its buffers for each XWayland resize.
// Let TextureView stretch the last frame during a drag. Always forward focus.
internal class ClientResize(private val steam: Boolean) {
    private var sent: BrowserInput? = null
    private var pending: BrowserInput? = null
    private var changedAt = 0L

    fun update(target: BrowserInput, now: Long): BrowserInput? {
        val last = sent
        val next = if (steam && last != null && (last.x != target.x || last.y != target.y)) {
            if (pending?.x != target.x || pending?.y != target.y) {
                pending = target
                changedAt = now
            }
            if (now - changedAt < 160) {
                if (last.kind == target.kind) return null
                last.copy(kind = target.kind)
            } else target
        } else target
        if (next == target) pending = null
        if (next == last) return null
        sent = next
        return next
    }
}
