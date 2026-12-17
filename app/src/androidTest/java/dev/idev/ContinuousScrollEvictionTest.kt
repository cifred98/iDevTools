package dev.idev

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ContinuousScrollEvictionTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun distantChunksReloadIntoTheirOriginalOrderInBothDirections() {
        val chunkSize = 12
        val lastPage = 5
        val loads = mutableListOf<Int>()
        ui.setContent {
            MaterialTheme {
                ContinuousChunkList(
                    sourceKey = "six stable chunks",
                    chunkSize = chunkSize,
                    modifier = Modifier.fillMaxWidth().height(192.dp),
                    load = { page ->
                        loads.add(page)
                        check(page in 0..lastPage)
                        ScrollChunk(
                            List(chunkSize) { offset -> page * chunkSize + offset },
                            more = page < lastPage,
                        )
                    },
                ) { record ->
                    Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.CenterStart) {
                        Text("Record $record")
                    }
                }
            }
        }

        val list = ui.onNodeWithTag("continuous.list")
        fun record(id: Int) = ui.onNodeWithText("Record $id", substring = false)
        fun assertOrder(first: Int, second: Int) {
            val top = record(first).assertIsDisplayed().getUnclippedBoundsInRoot().top
            val bottom = record(second).assertIsDisplayed().getUnclippedBoundsInRoot().top
            assertTrue("Record $first is above record $second", top < bottom)
        }

        assertOrder(0, 1)
        for (page in 0 until lastPage) {
            // Scroll to the last row of the known chunk, not into undiscovered content.
            list.performScrollToIndex((page + 1) * chunkSize - 1)
            record((page + 1) * chunkSize).assertIsDisplayed()
        }
        val tail = lastPage * chunkSize
        list.performScrollToIndex(tail)
        assertOrder(tail, tail + 1)
        ui.runOnIdle {
            assertEquals((0..lastPage).toList(), loads)
        }

        list.performScrollToIndex(0)
        assertOrder(0, 1)
        ui.runOnIdle {
            assertEquals((0..lastPage).toList() + 0, loads)
        }

        // Returning to the known tail must work even after its cached rows were evicted.
        list.performScrollToIndex(tail)
        assertOrder(tail, tail + 1)
        ui.runOnIdle {
            assertEquals((0..lastPage).toList() + listOf(0, lastPage), loads)
        }
    }
}
