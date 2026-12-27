package dev.idev

import org.junit.Assert.*
import org.junit.Test

class PolicyTest {
    @Test
    fun neverSwitchSilently() {
        assertEquals(Choice.ASK, choose("A", "B", true, false))
        assertEquals(Choice.ASK, choose("A", "B", false, true))
        assertEquals(Choice.IGNORE, choose("A", "B", false, false))
    }

    @Test
    fun sameDevice() {
        assertEquals(Choice.CONNECT, choose("A", "A", true, false))
        assertEquals(Choice.CONNECT, choose("A", "A", false, false))
    }

    @Test
    fun resume() {
        val r = Route(listOf("a", "b", "c"))
        r.accepted()
        r.accepted()
        r.reconnect()
        // Another disconnect before the replay is acknowledged must not rewind again.
        r.reconnect()
        assertEquals(2, r.next)
        assertEquals("b", r.current())
        r.accepted()
        assertEquals("c", r.current())
        r.accepted()
        assertEquals("b", r.current())
        assertTrue(r.returning)
        assertEquals(0, r.legElapsed)
    }

    @Test
    fun stopWins() {
        val r = Route(listOf("a", "b"))
        r.accepted()
        r.stop()
        r.reconnect()
        assertNull(r.current())
    }
}
