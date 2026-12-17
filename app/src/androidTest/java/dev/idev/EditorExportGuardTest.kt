package dev.idev

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class EditorExportGuardTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun choosingExportDoesNotLeaveOrClearDirtyGuard() {
        var exports = 0
        var exits = 0
        ui.setContent {
            MaterialTheme {
                DocumentGuard {
                    val guard = LocalDocumentGuard.current
                    GuardEdits("/note.txt", dirty = true, busy = false, exportCopy = { exports++ })
                    TextButton({ guard { exits++ } }) { Text("Leave editor") }
                }
            }
        }

        ui.onNodeWithText("Leave editor").performClick()
        ui.onNodeWithText("Export copy").performClick()
        ui.onNodeWithText("Discard changes?").assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(1, exports)
            assertEquals(0, exits)
        }

        ui.onNodeWithText("Leave editor").performClick()
        ui.onNodeWithText("Discard changes?").assertExists()
        ui.onNodeWithText("Discard").performClick()
        ui.runOnIdle { assertEquals(1, exits) }
    }
}
