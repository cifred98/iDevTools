package dev.idev

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test

class EditorLineNavigationTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun fullScreenJumpValidatesInputAndMovesCaretWithoutEditing() {
        ui.setContent {
            MaterialTheme {
                Column { SourceEditor("one\ntwo\nthree", false, false, false) { error("Unexpected edit") } }
            }
        }

        ui.onNodeWithContentDescription("Full screen").performClick()
        ui.onNodeWithContentDescription("Go to line").performClick()
        val field = ui.onNodeWithTag("documentLineInput")
        val go = ui.onNodeWithText("Go")
        field.assertIsFocused().performTextInput("4")
        go.assertIsNotEnabled()
        field.performTextReplacement("3")
        go.assertIsEnabled()
        field.performImeAction()
        field.assertDoesNotExist()
        ui.onNodeWithText("Ln 3/3   Col 1    ·    13 characters").assertExists()
    }
}
