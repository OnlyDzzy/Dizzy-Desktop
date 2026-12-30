package dev.onlydzzy.dizzydesktop.ui

import dev.onlydzzy.dizzydesktop.runtime.DesktopBackend
import org.junit.Assert.*
import org.junit.Test

class WindowStackTest {
    @Test fun draggingKeepsTheOriginalSurfaceThroughPausesUntilRelease() {
        val preview = ResizePreview()
        val old = 1674 to 694
        assertEquals(old, preview.measure(1674, 694, false))
        repeat(40) { n -> assertEquals(old, preview.measure(1674 - 9*n, 694 - 3*n, true)) }
        assertEquals(1314 to 574, preview.measure(1314, 574, false))
        assertEquals(1314 to 574, preview.measure(2100, 960, true))
        assertEquals(2400 to 1080, preview.measure(2400, 1080, false))
    }

    @Test fun resizeNeverScalesFromAnEmptyOrUnrelatedSurface() {
        val preview = ResizePreview()
        assertEquals(0 to 0, preview.measure(0, 0, false))
        assertEquals(600 to 300, preview.measure(600, 300, true))
        assertEquals(600 to 300, preview.measure(700, 500, true))
        assertEquals(800 to 400, ResizePreview().measure(800, 400, true))
    }

    @Test fun steamReusesTheSameSessionOnBothDisplaysEvenAfterDisconnect() {
        val phone = WindowStack()
        val monitor = WindowStack("monitor")
        phone.peer = monitor
        monitor.peer = phone
        phone.destination = monitor
        monitor.destination = phone
        phone.open("Steam", null)
        monitor.open("Steam", null)
        val args = DesktopBackend.steamLinux
        phone.open("Steam Linux", args)
        val steam = phone.active!!
        val session = steam.session
        steam.minimized = true
        monitor.space = 3
        assertEquals("Перенести Steam Linux сюда", monitor.steamLinuxAction)
        monitor.open("Steam Linux", args)
        assertSame(session, monitor.active!!.session)
        assertEquals(3, steam.space)
        assertEquals("Steam", phone.tasks.single().name)
        monitor.space = 2
        assertEquals("Показать Steam Linux", monitor.steamLinuxAction)
        monitor.open("Steam Linux", args)
        assertEquals(3, monitor.space)
        assertSame(steam, monitor.active)
        phone.destination = null
        monitor.destination = null
        phone.restore(DesktopTask("Steam Linux", args, 0))
        assertEquals(1, phone.tasks.size)
        phone.open("Steam Linux", args)
        assertSame(session, phone.active!!.session)
        assertEquals("Steam", monitor.tasks.single().name)
        phone.close(steam)
        assertEquals("Steam Linux", monitor.steamLinuxAction)
        monitor.open("Steam Linux", args)
        assertNotSame(session, monitor.active!!.session)
    }

    @Test fun offlineMonitorWindowsAreReachableAndStillProtectTheProfile() {
        val phone = WindowStack()
        val monitor = WindowStack("monitor")
        phone.peer = monitor
        monitor.peer = phone
        phone.open("Debian", null)
        val manager = phone.active!!
        monitor.space = 3
        monitor.open("Files", null)
        val files = monitor.active!!
        val session = files.session
        files.minimized = true
        phone.destination = monitor
        assertNull(phone.disconnectedMonitor)
        phone.destination = null
        assertFalse(phone.isOnlyWindow(manager))
        assertTrue(phone.disconnectedMonitor!!.move(files, phone))
        assertNull(phone.disconnectedMonitor)
        assertSame(session, phone.active!!.session)
        assertFalse(phone.isOnlyWindow(manager))
        phone.close(files)
        assertTrue(phone.isOnlyWindow(manager))
        monitor.restore(DesktopTask("Debian", null, 0, "monitor"))
        // A restored task on another virtual desktop is not active.
        val duplicate = monitor.ordered().single()
        assertFalse(monitor.move(duplicate, phone))
        phone.disconnectedMonitor!!.close(duplicate)
        assertTrue(phone.isOnlyWindow(manager))
        assertSame(manager, phone.active)
    }

    @Test fun transferPreservesProcessAndAvoidsProfileCollision() {
        val phone = WindowStack()
        val monitor = WindowStack("monitor")
        phone.peer = monitor
        monitor.peer = phone
        monitor.space = 3
        phone.open("Firefox ESR", null)
        val browser = phone.active!!
        val session = browser.session
        assertTrue(phone.move(browser, monitor))
        assertTrue(phone.tasks.isEmpty())
        assertSame(session, monitor.active!!.session)
        assertEquals(3, browser.space)
        phone.open("Firefox ESR", null)
        assertNotEquals(browser.profileId, phone.active!!.profileId)
        assertFalse(monitor.move(browser, phone))
        assertSame(browser, monitor.active)
    }

    @Test fun cyclingOnlyVisitsCurrentSpace() {
        val stack = WindowStack()
        stack.open("Files", null)
        val files = stack.active
        stack.space = 2
        assertNull(stack.active)
        stack.open("Links", null)
        stack.cycle()
        assertEquals("Links", stack.active!!.name)
        stack.open("Files", null)
        assertEquals(1, stack.space)
        assertSame(files, stack.active)
    }

    @Test fun onlyExplicitFirefoxCloseDisablesRestorationForThatDesktop() {
        val changes = mutableListOf<Boolean>()
        val remote = WindowStack("monitor") { changes.add(it) }
        val local = WindowStack()
        remote.open("Firefox ESR", null)
        val browser = remote.active!!
        browser.minimized = true
        remote.open("Links", null)
        remote.close(remote.active!!)
        remote.open("Firefox ESR", null)
        local.open("Firefox ESR", null)
        local.close(local.active!!)
        assertSame(browser, remote.active)
        assertEquals(listOf(true), changes)
        remote.close(browser)
        assertEquals(listOf(true, false), changes)
    }

    @Test fun focusAndRestoreKeepSessionAndGeometry() {
        val stack = WindowStack()
        stack.open("Firefox ESR", null)
        val firefox = stack.active!!
        val saved = WindowBounds(37f, 20f, 420f, 226f)
        firefox.bounds = saved
        stack.open("Links", null)
        val links = stack.active!!
        stack.raise(firefox)
        assertTrue(stack.depth(firefox) > stack.depth(links))
        firefox.minimized = true
        assertSame(links, stack.active)
        stack.open("Firefox ESR", null)
        assertSame(firefox, stack.active)
        assertEquals(listOf(firefox, links), stack.tasks)
        firefox.maximized = true
        assertEquals(WindowBounds(0f,0f,800f,350f), firefox.frame(800f,350f))
        firefox.maximized = false
        assertEquals(saved, firefox.frame(800f,350f))
        assertEquals(WindowBounds(0f,0f,285f,130f), firefox.frame(285f,130f))
        assertEquals(saved, firefox.frame(800f,350f))
    }

    @Test fun closingTopWindowSkipsMinimizedTasks() {
        val stack = WindowStack()
        stack.open("Files", null)
        val files = stack.active!!
        stack.open("Links", null)
        val links = stack.active!!
        links.minimized = true
        stack.open("Debian", null)
        stack.close(stack.active!!)
        assertSame(files, stack.active)
        stack.close(files)
        assertNull(stack.active)
        stack.raise(links)
        assertSame(links, stack.active)
        stack.close(links)
        assertTrue(stack.tasks.isEmpty())
    }

    @Test fun cycleWrapsAndRestoresWithoutRecreating() {
        val stack = WindowStack()
        stack.cycle()
        assertNull(stack.active)
        listOf("Firefox ESR","Links","Files").forEach { stack.open(it,null) }
        val original = stack.tasks.toList()
        original.first().minimized = true
        stack.cycle()
        assertSame(original.first(), stack.active)
        stack.cycle()
        assertSame(original[1], stack.active)
        stack.cycle(reverse = true)
        stack.cycle(reverse = true)
        assertSame(original.last(), stack.active)
        assertEquals(original,stack.tasks)
    }
}
