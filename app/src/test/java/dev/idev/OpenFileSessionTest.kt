package dev.idev

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class OpenFileSessionTest {
    private val open = State(
        uid = "A", fileOwner = "A", file = File("fixture"),
        reports = mapOf("browse" to "metadata", "battery" to "old"),
    )

    @Test fun droppingAndRestoringTheSameConnectionKeepsTheEditor() {
        val offline = open.retainOpenFile(null).copy(uid = null)
        assertSame(open.file, offline.file)
        assertEquals("A", offline.fileOwner)
        assertEquals(mapOf("browse" to "metadata"), offline.reports)
        assertEquals(offline, offline.retainOpenFile("A"))
    }

    @Test fun switchingDevicesAndReturningToFoldersDiscardStaleState() {
        val switched = open.retainOpenFile("B")
        assertNull(switched.file)
        assertNull(switched.fileOwner)
        assertTrue(switched.reports.isEmpty())
        assertTrue(open.copy(file = null).retainOpenFile("A").reports.isEmpty())
    }
}
