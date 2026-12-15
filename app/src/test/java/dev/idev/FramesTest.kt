package dev.idev

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class FramesTest {
    @Test
    fun allBoundaries() {
        val payload = ByteArray(5000) { it.toByte() }
        val one = frame(62078, 13000, 1, 1, 16, payload)
        val both = one + one
        for (split in 0..both.size step 7) {
            val parser = Frames()
            var seen = 0
            val check: (ByteBuffer) -> Unit = { b ->
                assertEquals(62078, b.getShort(8).toInt() and 65535)
                assertEquals(13000, b.getShort(10).toInt())
                assertEquals(5028, b.limit())
                assertArrayEquals(
                    payload,
                    b.array().copyOfRange(b.arrayOffset() + 28, b.arrayOffset() + b.limit()),
                )
                seen++
            }
            parser.accept(both, split, check)
            parser.accept(both.copyOfRange(split, both.size), both.size - split, check)
            assertEquals(2, seen)
        }
    }

    @Test
    fun appleDataFlags() {
        assertThrows(IllegalArgumentException::class.java) { frame(1, 2, 1, 1, 24, byteArrayOf(1)) }
        assertEquals(16, frame(1, 2, 1, 1, 16, byteArrayOf(1))[21].toInt())
    }

    @Test
    fun rejectsBrokenHeader() {
        for (length in listOf(-1, 0, 7, 9, Int.MAX_VALUE)) {
            val input = ByteBuffer.allocate(16).putInt(6).putInt(length).array()
            assertThrows(IllegalArgumentException::class.java) {
                Frames().accept(input, input.size) {}
            }
        }
    }

    @Test
    fun ignoresNonData() {
        val control = ByteBuffer.allocate(20).putInt(0).putInt(20).putInt(1).array()
        val message = control + frame(1, 2, 3, 4, 16, byteArrayOf())
        var seen = 0
        Frames().accept(message, message.size) { seen++ }
        assertEquals(1, seen)
    }
}
