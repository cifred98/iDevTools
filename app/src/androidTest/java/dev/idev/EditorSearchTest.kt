package dev.idev

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test

class EditorSearchTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun showsPositionWrapsAndClearsWithoutChangingDocument() {
        ui.setContent {
            MaterialTheme {
                Column { SourceEditor("one two one", false, false, false) { error("Unexpected edit") } }
            }
        }
        fun control(name: String) = ui.onNodeWithContentDescription(name)
        fun status(text: String) = ui.onNodeWithTag("documentFindStatus").assertTextEquals(text)
        val find = ui.onNodeWithTag("documentFind")

        control("Find and replace").performClick()
        find.assertIsFocused().performTextInput("one")
        status("2 matches on page")
        control("Previous match").performClick()
        status("Match 2 of 2")
        control("Next match").performClick()
        status("Match 1 of 2")
        control("Clear search").performClick()
        find.assertIsFocused()
        status("Enter text to find")
        control("Next match").assertIsNotEnabled()
        control("Previous match").assertIsNotEnabled()
        find.performTextInput("missing")
        status("No matches")
    }
}
