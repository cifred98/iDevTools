package dev.idev

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BrowserImeSafetyTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun doneRejectsUnsafeOrBusyRenameButSubmitsValidNameWhenReady() {
        val busy = mutableStateOf(false)
        val requests = mutableListOf<String>()
        ui.setContent {
            var showPrompt by remember { mutableStateOf(true) }
            MaterialTheme {
                if (showPrompt) {
                    BrowserPrompt(
                        operation = "rename",
                        dir = "/folder",
                        initial = "original.txt",
                        names = listOf("original.txt", "existing.txt"),
                        enabled = !busy.value,
                        dismiss = { showPrompt = false },
                    ) { leaf ->
                        requests.add(
                            checkedFileAction("rename", "/folder", "/folder/original.txt", leaf),
                        )
                        showPrompt = false
                    }
                }
            }
        }

        val input = ui.onNodeWithTag("browser.name")
        val submit = ui.onNodeWithTag("browser.confirm")
        for (invalid in listOf("../escape.txt", "EXISTING.TXT")) {
            input.performTextReplacement(invalid)
            submit.assertIsNotEnabled()
            input.performImeAction()
            ui.runOnIdle { assertTrue(requests.isEmpty()) }
        }

        input.performTextReplacement("revised.txt")
        submit.assertIsEnabled()
        ui.runOnIdle { busy.value = true }
        submit.assertIsNotEnabled()
        input.performImeAction()
        ui.runOnIdle {
            assertTrue(requests.isEmpty())
            busy.value = false
        }

        submit.assertIsEnabled()
        input.performImeAction()
        input.assertDoesNotExist()
        ui.runOnIdle { assertEquals(listOf("/folder/revised.txt"), requests) }
    }
}
