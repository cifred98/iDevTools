package dev.idev

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** No location, map tiles, hardware, pairing or transport. */
class RoutePlaybackControlsTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun offlineBlocksResumeButStopRemainsAvailable() {
        val running = State(task = "gps", uid = "fixture", elapsed = 7)
        val state = mutableStateOf(running)
        var stops = 0
        ui.setContent {
            MaterialTheme {
                Column {
                    RoutePlaybackButtons(
                        state.value,
                        { state.value = state.value.toggleRoutePause(state.value.uid != null) },
                        { stops++ },
                    )
                }
            }
        }
        ui.onNodeWithText("Pause").assertIsEnabled()
        ui.runOnIdle { state.value = state.value.pauseRouteOnDisconnect().copy(uid = null) }
        ui.onNodeWithText("Route paused. Reconnect your iPhone, then tap Resume.").assertIsDisplayed()
        ui.onNodeWithText("Resume").assertIsNotEnabled()
        ui.onNodeWithText("Stop route", substring = true).assertIsEnabled().performClick()
        ui.runOnIdle {
            assertEquals(1, stops)
            state.value = state.value.copy(uid = "fixture")
            assertTrue(state.value.paused)
        }
        ui.onNodeWithText("Resume").assertIsEnabled().performClick()
        ui.onNodeWithText("Pause").assertIsDisplayed()
        ui.runOnIdle { assertEquals(running, state.value) }
    }
    @Test
    fun routeProgressHasAnAccessiblePausedTimeAndDoesNotInventMissingEstimates() {
        val state = mutableStateOf(State(task = "gps", uid = "fixture", elapsed = 40))
        val total = mutableStateOf<Int?>(80)
        ui.setContent { MaterialTheme { Column { RoutePlaybackProgress(state.value, total.value) } } }
        val progress = ui.onNodeWithContentDescription("Simulated route progress")
        progress.assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, "Outbound leg. 50 percent complete. Estimated time to turnaround: 40 seconds.",
        ))
        ui.runOnIdle { state.value = state.value.copy(routeReturning = true).pauseRouteOnDisconnect().copy(uid = null) }
        progress.assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, "Paused. Return leg. 50 percent complete. Estimated time to turnaround: 40 seconds.",
        ))
        ui.runOnIdle { total.value = null }
        progress.assertDoesNotExist()
        ui.onNodeWithText("Route time unavailable").assertIsDisplayed()
    }

}
