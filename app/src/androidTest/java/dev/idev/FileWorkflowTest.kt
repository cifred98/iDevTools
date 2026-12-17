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
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Real pane -> command validator -> synthetic storage -> refreshed pane. No bridge or device. */
class FileWorkflowTest {
    @get:Rule val ui = createComposeRule()

    private fun tag(id: String) = ui.onNodeWithTag(id)
    private fun tap(text: String) {
        ui.onNodeWithText(text).performClick()
        // Let popups leave the scene before interacting with the next dialog.
        ui.mainClock.advanceTimeBy(320)
    }
    private fun icon(label: String) = ui.onNodeWithContentDescription(label).performScrollTo().performClick()

    @Test
    fun createRenameCancelThenDelete() {
        val files = mutableStateListOf("old.txt")
        val commands = mutableListOf<String>()
        val busy = mutableStateOf(true)
        ui.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    BrowserPane(
                        JSONObject().put("path", "/").put("entries", JSONArray(files.toList())),
                        busy.value, true,
                        open = { error("Unexpected open") },
                        upload = { error("Unexpected upload") },
                        action = { op, dir, src, leaf ->
                            val target = checkedFileAction(op, dir, src, leaf)
                            commands.add("$op:$src:$target")
                            if (src.isNotEmpty()) check(files.remove(src.removePrefix("/")))
                            if (op != "delete") files.add(target.removePrefix("/"))
                        },
                    )
                }
            }
        }
        tag("browser.add").assertIsNotEnabled()
        ui.runOnIdle { busy.value = false }
        tag("browser.add").performClick()
        tap("New file")
        for (invalid in listOf("../bad", "OLD.txt")) {
            tag("browser.name").performTextReplacement(invalid)
            tag("browser.confirm").assertIsNotEnabled()
        }
        tag("browser.name").performTextReplacement("draft.txt")
        tag("browser.name").performImeAction()
        tag("browser.actions.draft.txt").performClick()
        tap("Rename")
        tag("browser.name").performTextReplacement("final.txt")
        tag("browser.confirm").performClick()
        tag("browser.item.draft.txt").assertDoesNotExist()
        tag("browser.actions.final.txt").performClick()
        tap("Delete")
        tap("Cancel")
        ui.runOnIdle { assertEquals(2, commands.size) }
        tag("browser.actions.final.txt").performClick()
        tap("Delete")
        tag("browser.confirm").performClick()
        tag("browser.item.final.txt").assertDoesNotExist()
        tag("browser.item.old.txt").assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(
                listOf("create::/draft.txt", "rename:/draft.txt:/final.txt", "delete:/final.txt:/final.txt"),
                commands,
            )
        }
    }

    @Test
    fun filterOpenEditReplaceUndoRedo() {
        val content = mutableStateOf("before")
        ui.setContent {
            var opened by remember { mutableStateOf("") }
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    if (opened.isEmpty()) {
                        BrowserPane(
                            JSONObject().put("path", "/").put("entries", JSONArray(listOf("a", "note.txt"))),
                            false, true,
                            open = { check(it == "/note.txt"); opened = it },
                            upload = { error("Unexpected upload") },
                            action = { _, _, _, _ -> error("Unexpected mutation") },
                        )
                    } else SourceEditor(content.value, false, false, false) { content.value = it }
                }
            }
        }
        tag("browser.search").performTextReplacement("NOTE")
        tag("browser.search").performImeAction()
        tag("browser.search").assertIsNotFocused()
        tag("browser.item.a").assertDoesNotExist()
        tag("browser.item.note.txt").performClick()
        tag("documentSource").performTextReplacement("one one")
        icon("Find and replace")
        tag("documentFind").performTextReplacement("one")
        tag("documentReplacement").performTextReplacement("two")
        tap("Replace all")
        ui.runOnIdle { assertEquals("two two", content.value) }
        icon("Undo")
        ui.runOnIdle { assertEquals("one one", content.value) }
        icon("Redo")
        ui.runOnIdle { assertEquals("two two", content.value) }
    }

    @Test
    fun emptyFolderOffersCreateAndFiltersOfferReset() {
        val files = mutableStateListOf<String>()
        ui.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    BrowserPane(
                        JSONObject().put("path", "/").put("entries", JSONArray(files.toList())),
                        false, true,
                        open = { error("Unexpected open") },
                        upload = { error("Unexpected upload") },
                        action = { op, dir, src, leaf ->
                            check(op == "create" && checkedFileAction(op, dir, src, leaf) == "/note.txt")
                            files.add(leaf)
                        },
                    )
                }
            }
        }
        ui.onNodeWithText("This folder is empty").assertIsDisplayed()
        tap("Create a file")
        tag("browser.name").performTextReplacement("note.txt")
        tag("browser.confirm").performClick()
        tag("browser.item.note.txt").assertIsDisplayed()
        tag("browser.search").performTextReplacement("absent")
        ui.onNodeWithText("No matching items").assertIsDisplayed()
        tap("Clear search")
        tag("browser.item.note.txt").assertIsDisplayed()
        ui.onNodeWithContentDescription("Media only").performClick()
        ui.onNodeWithText("No media in this folder").assertIsDisplayed()
        tap("Clear filters")
        tag("browser.item.note.txt").assertIsDisplayed()
    }

    @Test
    fun moveAcrossFolders() {
        var moved by mutableStateOf(false)
        ui.setContent {
            var dir by remember { mutableStateOf("/") }
            val entries = when {
                dir == "/" -> if (moved) listOf("destination") else listOf("destination", "note.txt")
                moved -> listOf("note.txt")
                else -> emptyList()
            }
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    BrowserPane(
                        JSONObject().put("path", dir).put("entries", JSONArray(entries)),
                        false, true,
                        open = { dir = it },
                        upload = { error("Unexpected upload") },
                        action = { op, folder, src, leaf ->
                            check(op == "rename" && src == "/note.txt")
                            check(checkedFileAction(op, folder, src, leaf) == "/destination/note.txt")
                            moved = true
                        },
                    )
                }
            }
        }
        tag("browser.actions.note.txt").performClick()
        tap("Move")
        ui.onNodeWithText("Move here").assertIsNotEnabled()
        tag("browser.item.destination").performClick()
        tap("Move here")
        ui.runOnIdle { assertTrue(moved) }
        tag("browser.item.note.txt").assertIsDisplayed()
    }

    @Test
    fun dirtyExitRequiresExplicitDiscard() {
        var exits = 0
        ui.setContent {
            MaterialTheme {
                DocumentGuard {
                    val guard = LocalDocumentGuard.current
                    GuardEdits("/note.txt", dirty = true, busy = false)
                    androidx.compose.material3.TextButton({ guard { exits++ } }) {
                        androidx.compose.material3.Text("Leave editor")
                    }
                }
            }
        }
        tap("Leave editor")
        tap("Cancel")
        ui.runOnIdle { assertEquals(0, exits) }
        tap("Leave editor")
        tap("Discard")
        ui.runOnIdle { assertEquals(1, exits) }
    }
}
