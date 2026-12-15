package dev.idev

import org.junit.Assert.*
import org.junit.Test

class JourneyTest {
    @Test
    fun speedControlsDistancePerSecond() {
        val origin = Geo(0.0, 0.0)
        val route = Journey(listOf(origin, Geo(0.0, 0.01)), 36.0)
        assertEquals(10.0, origin.distance(Geo.parse(route[1])), 0.001)
        assertEquals(112, route.lastIndex)
        assertEquals(Geo(0.0, 0.01).toString(), route.last())
    }

    @Test
    fun duplicateWaypointsAndTurns() {
        val origin = Geo(0.0, 0.0)
        val route = Journey(listOf(origin, origin, Geo(0.0, 0.001), Geo(0.001, 0.001)), 36.0)
        val point = Geo.parse(route[12])
        assertTrue(point.lat > 0)
        assertEquals(0.001, point.lon, 1e-8)
    }

    @Test
    fun usesShortPathAcrossDateLine() {
        val route = Journey(listOf(Geo(0.0, 179.999), Geo(0.0, -179.999)), 36.0)
        assertTrue(route.distance < 225)
        assertTrue(kotlin.math.abs(Geo.parse(route[11]).lon) > 179.99)
    }

    @Test
    fun durationChangesWithSpeed() {
        val path = listOf(Geo(40.0, 12.0), Geo(40.1, 12.0))
        assertTrue(Journey(path, 5.0).size > 9 * Journey(path, 50.0).size)
    }
}
