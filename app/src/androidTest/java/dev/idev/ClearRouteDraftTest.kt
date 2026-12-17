package dev.idev

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ClearRouteDraftTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun routeDraftCanBeClearedOnlyAfterExplicitConfirmation() {
        val route = mutableStateOf(listOf(Geo(1.0, 2.0), Geo(3.0, 4.0)))
        ui.setContent { MaterialTheme { ClearRouteDraftButton(route.value) { route.value = emptyList() } } }
        val clear = ui.onNodeWithText("Clear route")
        clear.performClick()
        ui.onNodeWithText("Remove all 2 stops from the route draft?").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle { assertEquals(2, route.value.size) }
        clear.performClick()
        ui.onNodeWithText("Clear stops").performClick()
        ui.runOnIdle { assertTrue(route.value.isEmpty()) }
        clear.assertIsNotEnabled()
    }
}
