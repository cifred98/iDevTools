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
    @Test
    fun progressIsClampedAndDoesNotEstimateAnUnknownRoute() {
        assertNull(RouteProgress.from(7, null))
        assertNull(RouteProgress.from(7, 0))
        assertEquals(0, RouteProgress.from(-10, 80)?.percent)
        assertEquals(50, RouteProgress.from(40, 80)?.percent)
        assertEquals(40, RouteProgress.from(40, 80)?.remaining)
        assertEquals(100, RouteProgress.from(Int.MAX_VALUE, Int.MAX_VALUE)?.percent)
        assertEquals(0, RouteProgress.from(500, 80)?.remaining)
    }

    @Test
    fun pingPongTurnsAtEndpointsWithoutSkippingOrReplayingTheWholePath() {
        val path = listOf("a", "b", "c", "d")
        val route = Route(path)
        val points = mutableListOf<String>()
        val legProgress = mutableListOf<Int>()
        val returning = mutableListOf<Boolean>()
        repeat(13) {
            points += requireNotNull(route.current())
            // Reading an unacknowledged point must not consume it.
            assertEquals(points.last(), route.current())
            route.accepted()
            legProgress += route.legElapsed
            returning += route.returning
        }
        assertEquals(listOf("a", "b", "c", "d", "c", "b", "a", "b", "c", "d", "c", "b", "a"), points)
        assertEquals(listOf(0, 1, 2, 0, 1, 2, 0, 1, 2, 0, 1, 2, 0), legProgress)
        assertEquals(listOf(false, false, false, true, true, true, false, false, false, true, true, true, false), returning)
        assertEquals(path, route.points)
        assertFalse(route.stopped)
    }

    @Test
    fun reconnectAtTurnaroundReplaysOnlyLastAcknowledgedPointAndDoesNotChangeDirection() {
        val route = Route(listOf("a", "b", "c"))
        route.reconnect() // Nothing acknowledged yet.
        assertEquals("a", route.current())
        repeat(3) { route.accepted() }
        assertTrue(route.returning)
        assertEquals("b", route.current())
        route.reconnect()
        route.reconnect()
        assertEquals("c", route.current())
        route.accepted()
        assertEquals(0, route.legElapsed)
        assertTrue(route.returning)
        assertEquals("b", route.current())
        route.accepted()
        assertEquals(1, route.legElapsed)
        route.reconnect()
        assertEquals("b", route.current())
        route.accepted()
        assertEquals(1, route.legElapsed)
        assertEquals("a", route.current())
        route.accepted()
        assertFalse(route.returning)
        route.reconnect()
        assertEquals("a", route.current())
        route.accepted()
        assertEquals("b", route.current())
    }

    @Test
    fun returningRoutePreservesProgressAndManualPauseAcrossDisconnect() {
        val running = State(task = "gps", uid = "fixture", elapsed = 2,
            routeReturning = true, routeLegTotal = 6, routePosition = "[1.0,2.0]")
        val interrupted = running.awaitRouteReconnect().pauseRouteOnDisconnect().copy(uid = null)
        assertTrue(interrupted.routeReturning)
        assertEquals(6, interrupted.routeLegTotal)
        assertEquals(2, interrupted.elapsed)
        assertEquals(running, interrupted.copy(uid = "fixture").onAuthenticated())
        val manual = running.copy(resumeOnConnect = false).pauseRouteOnDisconnect().copy(uid = null)
        assertTrue(manual.copy(uid = "fixture").onAuthenticated().paused)
        assertTrue(manual.copy(uid = "fixture").onAuthenticated().routeReturning)
    }

    @Test
    fun twoPointAndSinglePointRoutesAreBoundedAndStopIsTerminal() {
        val two = Route(listOf("a", "b"))
        repeat(20) { index ->
            assertEquals(if (index % 2 == 0) "a" else "b", two.current())
            two.accepted()
        }
        two.stop()
        two.reconnect()
        two.accepted()
        assertNull(two.current())
        assertEquals(listOf("a", "b"), two.points)
        val one = Route(listOf("only"))
        repeat(3) {
            assertEquals("only", one.current())
            one.accepted()
            assertEquals(0, one.legElapsed)
        }
        one.stop()
        assertNull(one.current())
    }

}
