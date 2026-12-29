package dev.onlydzzy.dizzydesktop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowBoundsTest {
    @Test fun restoredAndResizedFramesStopAboveDock() {
        val h = windowAreaHeight(380f, 44f, false)
        val frame = WindowBounds(30f, 55f, 500f, 320f).fit(840f, h)
        assertEquals(310f, 44f + frame.y + frame.height)
        assertEquals(frame, frame.resize(0f, 200f, 840f, h))
        assertEquals(336f, windowAreaHeight(380f, 44f, true))
        assertEquals(1f, windowAreaHeight(80f, 44f, false))
    }

    @Test fun draggingPastEdgesKeepsTheWholeWindowInside() {
        assertEquals(
            WindowBounds(0f, 150f, 600f, 250f),
            WindowBounds(-30f, 340f, 600f, 250f).fit(800f, 400f),
        )
    }

    @Test fun resizingStopsAtWorkspaceEdgesWithoutMovingTheTitleBar() {
        val original = WindowBounds(80f, 40f, 500f, 250f)
        assertEquals(WindowBounds(80f, 40f, 720f, 360f), original.resize(500f, 500f, 800f, 400f))
        assertEquals(WindowBounds(80f, 40f, 300f, 180f), original.resize(-500f, -500f, 800f, 400f))
    }

    @Test fun windowFitsAfterTheWorkspaceBecomesSmallerThanItsMinimum() {
        val original = WindowBounds(80f, 40f, 500f, 250f)
        val fitted = original.fit(260f, 140f)
        assertEquals(WindowBounds(0f, 0f, 260f, 140f), fitted)
        assertEquals(fitted, fitted.resize(-250f, -150f, 260f, 140f))
    }
}
