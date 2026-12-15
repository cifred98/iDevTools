package dev.idev

import java.nio.ByteBuffer

/** USB transfers may contain several multiplexed packets, or a fraction of one. */
class Frames {
    private var data = ByteArray(16384)
    private var end = 0

    fun accept(chunk: ByteArray, count: Int, receive: (ByteBuffer) -> Unit) {
        require(count in 0..chunk.size && count <= 65536)
        if (end + count > data.size) data = data.copyOf(maxOf(end + count, data.size * 2))
        chunk.copyInto(data, end, 0, count)
        end += count
        var position = 0
        while (end - position >= 8) {
            val header = ByteBuffer.wrap(data, position, end - position)
            val protocol = header.int
            val length = header.int
            require(length in 8..1048576) { "Invalid USB frame size" }
            if (end - position < length) break
            if (protocol == 6) {
                require(length >= 28)
                val frame = ByteBuffer.wrap(data, position, length).slice()
                val offset = (frame.get(20).toInt() ushr 4 and 15) * 4
                require(offset >= 20 && offset + 8 <= length)
                receive(frame)
            }
            position += length
        }
        if (position != 0) {
            data.copyInto(data, 0, position, end)
            end -= position
        }
    }
}

fun frame(
    source: Int,
    destination: Int,
    seq: Int,
    ack: Int,
    flags: Int,
    data: ByteArray,
): ByteArray {
    require(data.isEmpty() || flags == 16) { "Apple USB data must use ACK without PSH" }
    val size = 28 + data.size
    return ByteBuffer.allocate(size)
        .putInt(6)
        .putInt(size)
        .putShort(source.toShort())
        .putShort(destination.toShort())
        .putInt(seq)
        .putInt(ack)
        .put(0x50)
        .put(flags.toByte())
        .putShort(16384)
        .putInt(0)
        .put(data)
        .array()
}
