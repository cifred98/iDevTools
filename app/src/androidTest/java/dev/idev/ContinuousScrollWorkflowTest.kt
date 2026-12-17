package dev.idev

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ContinuousScrollWorkflowTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun scrollingLoadsNextPageRetryKeepsPriorRowsAndEndStopsLoading() {
        val pages = mutableListOf<Int>()
        ui.setContent {
            MaterialTheme {
                ContinuousChunkList(
                    sourceKey = "fixture",
                    chunkSize = 24,
                    modifier = Modifier.fillMaxWidth().height(192.dp),
                    load = { page ->
                        pages.add(page)
                        when {
                            page == 0 -> ScrollChunk((0..23).toList(), more = true)
                            page == 1 && pages.count { it == 1 } == 1 ->
                                throw IllegalStateException("Synthetic loading failure")
                            page == 1 -> ScrollChunk(listOf(24, 25), more = false)
                            else -> error("Requested page after end: $page")
                        }
                    },
                ) { item ->
                    Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.CenterStart) {
                        Text("Row $item")
                    }
                }
            }
        }

        val list = ui.onNodeWithTag("continuous.list")
        ui.onNodeWithText("Row 0").assertIsDisplayed()
        ui.runOnIdle { assertEquals(listOf(0), pages) }

        list.performScrollToIndex(23)
        ui.onNodeWithText("Couldn't load items.").assertIsDisplayed()
        ui.onNodeWithText("Row 23").assertIsDisplayed()
        ui.runOnIdle { assertEquals(listOf(0, 1), pages) }

        ui.onNodeWithTag("continuous.retry").performClick()
        list.performScrollToIndex(25)
        ui.onNodeWithText("Row 25").assertIsDisplayed()
        ui.onNodeWithText("End of list").assertIsDisplayed()

        list.performScrollToIndex(0)
        ui.onNodeWithText("Row 0").assertIsDisplayed()
        list.performScrollToIndex(25)
        ui.onNodeWithText("End of list").assertIsDisplayed()
        ui.runOnIdle { assertEquals(listOf(0, 1, 1), pages) }
    }

    @Test
    fun emptyTerminalPageDisplaysEmptyMessageWithoutLoadingAgain() {
        val pages = mutableListOf<Int>()
        ui.setContent {
            MaterialTheme {
                ContinuousChunkList<Int>(
                    sourceKey = "empty",
                    chunkSize = 24,
                    modifier = Modifier.fillMaxWidth().height(192.dp),
                    emptyText = "No matching records",
                    load = { page ->
                        pages.add(page)
                        ScrollChunk(emptyList(), more = false)
                    },
                ) { error("Empty source rendered a row") }
            }
        }

        ui.onNodeWithText("No matching records").assertIsDisplayed()
        ui.onNodeWithTag("continuous.retry").assertDoesNotExist()
        ui.runOnIdle { assertEquals(listOf(0), pages) }
    }
    @Test
    fun restoresPositionBeyondTheFirstChunkWithoutLoadingEarlierChunks() {
        val state = LazyListState(firstVisibleItemIndex = 51)
        val pages = mutableListOf<Int>()
        ui.setContent {
            MaterialTheme {
                ContinuousChunkList(
                    sourceKey = "retained",
                    chunkSize = 24,
                    modifier = Modifier.fillMaxWidth().height(192.dp),
                    state = state,
                    load = { page ->
                        pages.add(page)
                        ScrollChunk((0..23).map { page * 24 + it }, more = page < 3)
                    },
                ) { item ->
                    Box(Modifier.fillMaxWidth().height(48.dp)) { Text("Row $item") }
                }
            }
        }

        ui.onNodeWithText("Row 51").assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(51, state.firstVisibleItemIndex)
            assertEquals(listOf(2), pages)
        }
    }

}
