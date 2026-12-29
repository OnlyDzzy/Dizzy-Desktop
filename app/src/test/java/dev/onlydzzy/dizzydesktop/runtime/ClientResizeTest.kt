package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class ClientResizeTest {
    private val first = BrowserInput(-2, 1674f, 599f)
    private val wide = BrowserInput(-2, 3440f, 1440f)

    @Test fun wideMonitorKeepsAspectAndNativeSizeWithinBufferLimits() {
        assertEquals(3440 to 1440, clientViewport(3440, 1440, false))
        assertEquals(4096 to 1152, clientViewport(5120, 1440, false))
        assertEquals(1509 to 540, clientViewport(1674, 599, true))
        assertEquals(320 to 180, clientViewport(0, 0, false))
    }

    @Test fun steamDragSendsFinalSizeOnceAndForwardsFocusImmediately() {
        val resize = ClientResize(true)
        assertEquals(first, resize.update(first, 0))
        assertNull(resize.update(first.copy(x = 1800f), 1))
        assertNull(resize.update(wide, 100))
        val inactive = wide.copy(kind = -3)
        assertEquals(first.copy(kind = -3), resize.update(inactive, 150))
        assertNull(resize.update(inactive, 259))
        assertEquals(inactive, resize.update(inactive, 260))
        assertNull(resize.update(inactive, 300))
    }

    @Test fun cancelledDragDoesNotApplyAnOldSize() {
        val resize = ClientResize(true)
        resize.update(first, 0)
        assertNull(resize.update(wide, 1))
        assertNull(resize.update(first, 100))
        assertNull(resize.update(wide, 200))
        assertEquals(wide, resize.update(wide, 360))
    }

    @Test fun firefoxResizesImmediately() {
        val resize = ClientResize(false)
        resize.update(first, 0)
        assertEquals(wide, resize.update(wide, 1))
    }
}
