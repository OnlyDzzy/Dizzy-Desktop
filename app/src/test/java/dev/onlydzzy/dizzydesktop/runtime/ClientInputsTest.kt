package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class ClientInputsTest {
    @Test fun dispatchCanWakeOnlyAfterTheInputIsQueued() {
        val inputs = ClientInputs()
        val received = mutableListOf<BrowserInput>()
        inputs.wakeWith { received.add(inputs.tryReceive().getOrThrow()) }
        val pointer = BrowserInput(0, .25f, .75f)
        val wheel = BrowserInput(-6, -1f, 1f)
        inputs.trySend(pointer)
        inputs.trySend(wheel)
        inputs.wakeWith(null)
        val click = BrowserInput(1, .2f, .3f)
        inputs.trySend(click)
        assertEquals(listOf(pointer, wheel), received)
        assertEquals(click, inputs.tryReceive().getOrThrow())
    }

    @Test fun rejectedInputCannotSignalAndRestartUsesTheNewDispatcher() {
        val inputs = ClientInputs()
        var old = 0
        var current = 0
        inputs.wakeWith { old++ }
        repeat(256) { assertTrue(inputs.trySend(BrowserInput(it)).isSuccess) }
        assertTrue(inputs.trySend(BrowserInput(-5)).isFailure)
        assertEquals(256, old)
        inputs.wakeWith(null)
        repeat(256) { assertEquals(it, inputs.tryReceive().getOrThrow().kind) }
        inputs.wakeWith { current++ }
        inputs.trySend(BrowserInput(1))
        assertEquals(1, current)
        assertEquals(256, old)
    }
}
