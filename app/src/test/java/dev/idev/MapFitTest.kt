package dev.idev

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class MapFitTest {
    @Test
    fun fitsAroundTheDateLineWithoutZoomingOutToTheWholeWorld() {
        val fit = checkNotNull(fitMapRoute(listOf(Geo(12.0, 179.0), Geo(12.0, -179.0)), 480, 360, 224.0))
        assertEquals(180.0, abs(fit.center.lon), .00001)
        assertEquals(12.0, fit.center.lat, .00001)
        assertTrue(fit.zoom > 7.0)
    }

    @Test
    fun followsTheTrackBeyondHalfAWorldFromItsStartingPoint() {
        val path = listOf(0.0, 100.0, 170.0, -130.0, -90.0).map { Geo(0.0, it) }
        assertEquals(135.0, checkNotNull(fitMapRoute(path, 480, 360, 224.0)).center.lon, .00001)
        assertEquals(135.0, checkNotNull(fitMapRoute(path.reversed(), 480, 360, 224.0)).center.lon, .00001)
    }

    @Test
    fun avoidsFittingBeforeMeasurementAndCapsDegenerateRoutes() {
        val point = Geo(39.0, 15.0)
        assertNull(fitMapRoute(listOf(point, point), 0, 360, 224.0))
        assertNull(fitMapRoute(listOf(point), 480, 360, 224.0))
        assertEquals(19.0, checkNotNull(fitMapRoute(listOf(point, point), 480, 360, 224.0)).zoom, 0.0)
    }
}
