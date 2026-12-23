package dev.idev

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WifiGpsTest {
    @Test fun wifiKeepsTryingUntilAvailableOrCancelled() = runBlocking {
        var attempts = 0
        val delays = mutableListOf<Long>()
        retryWifi({ delays.add(it) }) { ++attempts == 101 }
        assertEquals(100, delays.size)
        assertEquals(listOf(1000L, 2000L, 4000L), delays.take(3))
        assertTrue(delays.drop(3).all { it == 8000L })
        val result = runCatching {
            retryWifi({ throw CancellationException() }) { attempts++; false }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(102, attempts)
    }

    @Test fun onlyRunningRoutesResume() {
        val running = State(uid = "paired", task = "gps", elapsed = 52, routePosition = "[1,2]")
        for (original in listOf(running, running.copy(paused = true))) {
            val offline = original.awaitRouteReconnect().pauseRouteOnDisconnect().copy(uid = null)
            assertTrue(offline.paused)
            assertEquals(!original.paused, offline.resumeOnConnect)
            assertEquals(original, offline.copy(uid = "paired").onAuthenticated())
        }
    }

    @Test fun joystickUsesMetresAndWrapsLongitude() {
        val origin = Geo(60.0, 179.99999)
        val east = Offset(2f, 0f).stickVelocity()
        val half = Offset(.54f, 0f).stickVelocity()
        assertEquals(Offset.Zero, Offset(.01f, 0f).stickVelocity())
        assertEquals(10.0, origin.distance(origin.advance(east, 36, 1.0)), .001)
        assertEquals(5.0, origin.distance(origin.advance(half, 36, 1.0)), .001)
        assertTrue(origin.advance(east, 36, 1.0).lon < 0)
        assertTrue(origin.advance(Offset(0f, -1f), 36, 1.0).lat > origin.lat)
    }
}
