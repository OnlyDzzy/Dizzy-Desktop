package dev.onlydzzy.dizzydesktop.ui

internal const val DockHeight = 54
internal const val DockMargin = 8

internal class ResizePreview {
    private var last: Pair<Int, Int>? = null

    fun measure(width: Int, height: Int, dragging: Boolean): Pair<Int, Int> {
        if (dragging) last?.let { return it }
        val size = width to height
        if (width > 0 && height > 0) last = size
        return size
    }
}

internal fun windowAreaHeight(screen: Float, top: Float, maximized: Boolean): Float {
    val reserved = if (maximized) 0 else DockHeight + 2 * DockMargin
    return (screen - top - reserved).coerceAtLeast(1f)
}

// Coordinates and dimensions are in dp relative to the workspace.
internal data class WindowBounds(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun fit(workspaceWidth: Float, workspaceHeight: Float): WindowBounds {
        val fittedWidth = width.coerceIn(minOf(300f, workspaceWidth), workspaceWidth)
        val fittedHeight = height.coerceIn(minOf(180f, workspaceHeight), workspaceHeight)
        return WindowBounds(
            x.coerceIn(0f, workspaceWidth - fittedWidth),
            y.coerceIn(0f, workspaceHeight - fittedHeight),
            fittedWidth,
            fittedHeight,
        )
    }

    fun resize(dx: Float, dy: Float, workspaceWidth: Float, workspaceHeight: Float): WindowBounds {
        val availableWidth = workspaceWidth - x
        val availableHeight = workspaceHeight - y
        return copy(
            width = (width + dx).coerceIn(minOf(300f, availableWidth), availableWidth),
            height = (height + dy).coerceIn(minOf(180f, availableHeight), availableHeight),
        )
    }

    companion object {
        fun centered(workspaceWidth: Float, workspaceHeight: Float): WindowBounds {
            val bounds = WindowBounds(0f, 0f, minOf(760f, workspaceWidth * 0.88f), workspaceHeight * 0.90f)
                .fit(workspaceWidth, workspaceHeight)
            return bounds.copy(
                x = (workspaceWidth - bounds.width) / 2,
                y = (workspaceHeight - bounds.height) / 2,
            )
        }
    }
}
