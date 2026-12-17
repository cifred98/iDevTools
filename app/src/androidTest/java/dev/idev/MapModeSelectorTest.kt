package dev.idev

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MapModeSelectorTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun mapModesExposeAndUpdateSelectionWithoutReselecting() {
        val mode = mutableStateOf(false)
        var changes = 0
        ui.setContent {
            MaterialTheme {
                MapModeSelector(mode.value) {
                    mode.value = it
                    changes++
                }
            }
        }
        val pin = ui.onNodeWithText("Single pin")
        val waypoints = ui.onNodeWithText("Waypoints")
        pin.assertIsSelected()
        waypoints.assertIsNotSelected().performClick()
        pin.assertIsNotSelected()
        waypoints.assertIsSelected().performClick()
        ui.runOnIdle { assertEquals(1, changes) }
        pin.performClick()
        pin.assertIsSelected()
        waypoints.assertIsNotSelected()
        ui.runOnIdle { assertEquals(2, changes) }
    }
}
