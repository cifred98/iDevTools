package dev.idev

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class JoystickTest {
    @get:Rule val ui = createComposeRule()

    @Test fun holdingMovesContinuouslyAndReleaseCenters() {
        val moves = mutableListOf<Offset>()
        ui.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                GpsJoystick(true, 36) { direction, _ -> moves.add(direction); true }
            }
        }
        val pad = ui.onNodeWithContentDescription("GPS joystick")
        ui.mainClock.autoAdvance = false
        pad.performTouchInput { down(center); moveTo(center + Offset(width * .18f, 0f)) }
        ui.mainClock.advanceTimeBy(600)
        ui.runOnIdle {
            assertTrue(moves.size >= 3)
            assertTrue(moves.all { it.x in 0.3f..0.7f && it.y == 0f })
        }
        pad.performTouchInput { moveTo(topCenter) }
        ui.mainClock.advanceTimeBy(350)
        ui.runOnIdle { assertTrue(moves.last().y < -.95f) }
        pad.performTouchInput { up() }
        ui.mainClock.advanceTimeBy(100)
        val count = ui.runOnIdle { moves.size }
        ui.mainClock.advanceTimeBy(500)
        ui.runOnIdle { assertEquals(count, moves.size) }
    }
}
