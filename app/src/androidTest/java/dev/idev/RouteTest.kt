package dev.idev

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*

class RouteTest {
    private val stops = listOf(Geo(52.517037, 13.38886), Geo(52.529407, 13.397634))

    @Test
    fun streetAndPresetRoundTrip() {
        assertTrue(roadUrl(stops).contains("13.388860,52.517037;13.397634,52.529407"))
        val line =
            roadGeometry(
                """{"code":"Ok","routes":[{"geometry":{"coordinates":[[13.38886,52.517037],[13.392,52.521],[13.397634,52.529407]]}}]}"""
            )
        assertEquals(stops.first(), line.first())
        val trip = SavedTrip(stops, 21, true, line)
        assertEquals(trip, SavedTrip.decode(trip.encode()))
        assertTrue(runCatching { roadGeometry("""{"code":"NoRoute"}""") }.isFailure)
    }

    @Test
    fun folders() {
        assertEquals("/", parentPath("/DCIM"))
        assertEquals("/DCIM/100APPLE", childPath("/DCIM", "100APPLE"))
        assertEquals("/DCIM", parentPath("/DCIM/100APPLE"))
    }

    @Test
    fun publicExample() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("routing") == "yes")
        val line = runBlocking { roadsFor(stops) }
        assertTrue(line.size > 2)
        assertTrue(line.first().distance(stops.first()) < 100)
    }
}
