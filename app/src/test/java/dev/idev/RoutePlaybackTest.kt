package dev.idev

import org.junit.Assert.*
import org.junit.Test

class RoutePlaybackTest {
    @Test
    fun disconnectPreservesProgressAndRequiresExplicitAuthenticatedResume() {
        val running = State(task = "gps", uid = "fixture", elapsed = 73, routePosition = "[1.0,2.0]")
        val offline = running.pauseRouteOnDisconnect().copy(uid = null)
        assertTrue(offline.paused)
        assertEquals(73, offline.elapsed)
        assertEquals(running.routePosition, offline.routePosition)
        assertFalse(offline.canResumeRoute())
        assertEquals(offline, offline.toggleRoutePause(authenticated = true))
        val reconnected = offline.copy(uid = "fixture")
        assertTrue(reconnected.paused)
        assertTrue(reconnected.canResumeRoute())
        assertEquals(reconnected, reconnected.toggleRoutePause(authenticated = false))
        val busy = reconnected.copy(busy = true)
        assertEquals(busy, busy.toggleRoutePause(authenticated = true))
        assertEquals(running, reconnected.toggleRoutePause(authenticated = true))
    }

    @Test
    fun doesNotAffectOtherTasks() {
        val logging = State(task = "logs", uid = "fixture")
        assertSame(logging, logging.pauseRouteOnDisconnect())
        assertSame(logging, logging.toggleRoutePause(authenticated = true))
    }
}
