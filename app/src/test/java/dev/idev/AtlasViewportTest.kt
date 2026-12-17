package dev.idev

import org.junit.Assert.*
import org.junit.Test

class AtlasViewportTest {
    @Test
    fun reopeningTheSameDraftDoesNotResetPanOrZoom() {
        val initial = Geo(0.0, 0.0)
        val pin = Geo(1.0, 2.0)
        val moved = Geo(3.0, 4.0)
        val viewport = AtlasViewport(initial)
        viewport.selectionChanged(pin, selected = true, preserveCenter = false)
        assertEquals(pin, viewport.center.value)
        assertEquals(14.0, viewport.zoom.doubleValue, 0.0)

        viewport.center.value = moved
        viewport.zoom.doubleValue = 10.0
        viewport.selectionChanged(pin, selected = true, preserveCenter = false)
        assertEquals(moved, viewport.center.value)
        assertEquals(10.0, viewport.zoom.doubleValue, 0.0)

        viewport.selectionChanged(initial, selected = true, preserveCenter = false)
        assertEquals(initial, viewport.center.value)
        assertEquals(10.0, viewport.zoom.doubleValue, 0.0)
    }

    @Test
    fun tappingAWaypointPreservesTheCurrentView() {
        val center = Geo(2.0, 3.0)
        val waypoint = Geo(4.0, 5.0)
        val viewport = AtlasViewport(center)
        viewport.zoom.doubleValue = 12.0
        viewport.selectionChanged(waypoint, selected = true, preserveCenter = true)
        viewport.selectionChanged(waypoint, selected = true, preserveCenter = false)
        assertEquals(center, viewport.center.value)
        assertEquals(12.0, viewport.zoom.doubleValue, 0.0)
    }
}
