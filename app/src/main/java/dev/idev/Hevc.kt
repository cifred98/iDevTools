package dev.idev

import java.io.ByteArrayOutputStream

/** Extract native decoder configuration from an Annex B random access unit. */
data class VideoFormat(val width: Int, val height: Int, val config: ByteArray)

private class Bits(private val data: ByteArray) {
    private var bit = 0

    fun skip(n: Int) {
        bit += n
        require(bit <= data.size * 8)
    }

    fun read(n: Int): Int {
        var v = 0
        repeat(n) {
            v = (v shl 1) or ((data[bit / 8].toInt() ushr (7 - bit % 8)) and 1)
            bit++
        }
        return v
    }

    fun ue(): Int {
        var zeros = 0
        while (read(1) == 0) {
            require(++zeros < 24)
        }
        return (1 shl zeros) - 1 + read(zeros)
    }
}

internal fun dimensions(sps: ByteArray): Pair<Int, Int> {
    val bytes = ByteArrayOutputStream()
    var zeros = 0
    for (i in 6 until sps.size) {
        val b = sps[i].toInt() and 255
        if (zeros == 2 && b == 3) {
            zeros = 0
            continue
        }
        bytes.write(b)
        zeros = if (b == 0) zeros + 1 else 0
    }
    val bits = Bits(bytes.toByteArray())
    bits.skip(4)
    val subs = bits.read(3)
    bits.skip(1 + 96)
    val profiles = List(subs) { bits.read(2) }
    if (subs > 0) bits.skip(2 * (8 - subs))
    for (p in profiles) {
        if (p and 2 != 0) bits.skip(88)
        if (p and 1 != 0) bits.skip(8)
    }
    bits.ue()
    val chroma = bits.ue()
    if (chroma == 3) bits.skip(1)
    var w = bits.ue()
    var h = bits.ue()
    if (bits.read(1) != 0) {
        w -= (if (chroma in 1..2) 2 else 1) * (bits.ue() + bits.ue())
        h -= (if (chroma == 1) 2 else 1) * (bits.ue() + bits.ue())
    }
    require(w in 1..8192 && h in 1..8192) { "Unexpected stream dimensions" }
    return w to h
}

fun videoFormat(frame: ByteArray): VideoFormat? {
    val sets = mutableMapOf<Int, ByteArray>()
    var start = -1
    var i = 0
    while (i <= frame.size) {
        if (
            i == frame.size ||
                i + 5 < frame.size &&
                    frame[i] == 0.toByte() &&
                    frame[i + 1] == 0.toByte() &&
                    frame[i + 2] == 0.toByte() &&
                    frame[i + 3] == 1.toByte()
        ) {
            if (start >= 0) {
                val type = frame[start + 4].toInt() ushr 1 and 63
                if (type in 32..34) sets[type] = frame.copyOfRange(start, i)
                if (type <= 31) break
            }
            start = i
            i += 4
        } else i++
    }
    if (sets.size != 3) return null
    val sps = sets.getValue(33)
    val (w, h) = dimensions(sps)
    return VideoFormat(w, h, sets.getValue(32) + sps + sets.getValue(34))
}
