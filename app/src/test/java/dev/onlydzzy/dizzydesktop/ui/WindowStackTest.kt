package dev.onlydzzy.dizzydesktop.ui

import org.junit.Assert.*
import org.junit.Test

class WindowStackTest {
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
