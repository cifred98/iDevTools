package dev.idev

import org.junit.Assert.*
import org.junit.Test

class VideoTest {
    @Test
    fun portraitHevc() {
        // VPS/SPS/PPS from a synthetic 390 × 844 x265 stream.
        val header =
            ("0000000140010c01ffff01600000030090000003000003005a9598090000" +
                    "000142010101600000030090000003000003005aa00c480351d5e5959a49" +
                    "32bc05a02000000300200000030321000000014401c172b46240000000012601")
                .chunked(2)
                .map { it.toInt(16).toByte() }
                .toByteArray()
        val f = checkNotNull(videoFormat(header))
        assertEquals(390, f.width)
        assertEquals(844, f.height)
        assertNull(videoFormat(header.copyOf(18)))
    }

    @Test
    fun keyboardMapping() {
        assertEquals(listOf(listOf(4, 1), listOf(30, 0), listOf(30, 1)), keyStrokes("A1!"))
        assertThrows(IllegalArgumentException::class.java) { keyStrokes("aπ") }
    }
}

class InputTest {
    @Test
    fun coalesceMoves() {
        val q = TouchQueue()
        q.offer(Pointer("A", 1, 2, Phase.DOWN))
        repeat(50) { q.offer(Pointer("A", it, it, Phase.MOVE)) }
        q.offer(Pointer("A", 50, 50, Phase.UP))
        assertEquals(Phase.DOWN, q.next()?.phase)
        assertEquals(49, q.next()?.x)
        assertEquals(Phase.UP, q.next()?.phase)
        assertNull(q.next())
    }

    @Test
    fun doNotResumeInterruptedGesture() {
        val q = TouchQueue()
        q.offer(Pointer("A", 5, 6, Phase.DOWN))
        q.clear()
        q.offer(Pointer("B", 5, 6, Phase.MOVE))
        q.offer(Pointer("B", 5, 6, Phase.UP))
        assertNull(q.next())
    }
}
