package dev.idev

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test

class BrowserFolderStateTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun eachFolderKeepsItsOwnSearchWhenNavigatingThroughBreadcrumbs() {
        val listing = mapOf(
            "/" to listOf("folder", "sibling.txt"),
            "/folder" to listOf("first.txt", "second.txt"),
        )

        ui.setContent {
            var path by remember { mutableStateOf("/") }
            val report = remember(path) {
                JSONObject().put("path", path).put("entries", JSONArray(listing.getValue(path)))
            }
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    BrowserPane(
                        report, busy = false, connected = true,
                        open = { check(it in listing); path = it },
                        upload = { error("Unexpected upload") },
                        action = { _, _, _, _ -> error("Unexpected mutation") },
                    )
                }
            }
        }

        val search = ui.onNodeWithTag("browser.search")
        fun item(name: String) = ui.onNodeWithTag("browser.item.$name")

        item("sibling.txt").assertIsDisplayed()
        search.performTextReplacement("FOLDER")
        item("sibling.txt").assertDoesNotExist()
        item("folder").performClick()

        item("first.txt").assertIsDisplayed()
        item("second.txt").assertIsDisplayed()
        search.performTextReplacement("second")
        item("first.txt").assertDoesNotExist()
        item("second.txt").assertIsDisplayed()

        ui.onNodeWithText("iPhone").performClick()
        search.assertTextContains("FOLDER")
        item("sibling.txt").assertDoesNotExist()
        item("folder").performClick()

        search.assertTextContains("second")
        item("first.txt").assertDoesNotExist()
        item("second.txt").assertIsDisplayed()
    }
}
