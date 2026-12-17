package dev.idev

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DocumentPagesTest {
    private fun roundTrip(bytes: ByteArray, block: (Pages, File) -> Unit) {
        val original = File.createTempFile("source-", ".txt")
        val edited = File.createTempFile("output-", ".txt")
        try {
            original.writeBytes(bytes)
            block(Pages(original), edited)
            assertArrayEquals(bytes, original.readBytes())
        } finally {
            original.delete()
            edited.delete()
        }
    }

    @Test
    fun changesAcrossUtf8BoundaryPreserveUneditedTailAndBaseline() {
        val first = "a".repeat(32767) + "📁"
        val second = "b".repeat(32768)
        val tail = "\r\n東京\r\n"
        roundTrip((first + second + tail).encodeToByteArray()) { doc, out ->
            assertEquals(first, doc.read(0))
            assertTrue(doc.hasNext)
            doc.change("shorter")
            assertEquals(second, doc.read(1))
            doc.change("β".repeat(40000))
            assertEquals(tail, doc.read(2))
            assertFalse(doc.hasNext)
            assertTrue(doc.dirty)
            doc.write(out)
            assertEquals("shorter" + "β".repeat(40000) + tail, out.readText())
            doc.markSaved()
            assertFalse(doc.dirty)
            assertEquals("shorter", doc.read(0))
            doc.change(first)
            assertTrue(doc.dirty)
            doc.change("shorter")
            assertFalse(doc.dirty)
        }
    }

    @Test
    fun emptyFileIsEditableAndInvalidUtf8IsRejected() {
        roundTrip(byteArrayOf()) { doc, out ->
            assertEquals("", doc.read(0))
            assertFalse(doc.hasNext)
            doc.change("First line")
            doc.write(out)
            assertEquals("First line", out.readText())
        }
        roundTrip(byteArrayOf(0xc3.toByte(), 0x28)) { doc, _ ->
            assertThrows(java.nio.charset.CharacterCodingException::class.java) { doc.read(0) }
        }
    }
}
