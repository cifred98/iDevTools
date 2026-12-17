package dev.idev

import java.io.File
import java.io.RandomAccessFile
import org.json.JSONObject

fun Tools.scratchDir() = File(cacheDir, "documents").apply { mkdirs() }

fun Tools.scratch(): File = File.createTempFile("edit-", ".tmp", scratchDir())

suspend fun convertFile(source: File, out: File, binary: Boolean) {
    Link()
        .call(
            "plistFile",
            source.path,
            JSONObject().put("out", out.path).put("binary", binary).toString(),
        )
}

// Bound the active text field, not the document. Offsets refer to the unmodified source.
class Pages(val source: File) {
    private val offsets = mutableListOf(0L)
    private val edits = sortedMapOf<Int, String>()
    private var original = ""
    private var saved = emptyMap<Int, String>()
    val dirty get() = edits != saved

    fun markSaved() {
        saved = edits.toMap()
    }

    var index = 0
        private set

    val hasNext
        get() = offsets[index + 1] < source.length()

    fun read(i: Int): String {
        val start = offsets[i]
        val data =
            RandomAccessFile(source, "r").use { f ->
                var end = minOf(start + 32768, f.length())
                while (end < f.length()) {
                    f.seek(end)
                    if (f.read() and 192 != 128) break
                    end++
                }
                if (i + 1 == offsets.size) offsets.add(end)
                f.seek(start)
                ByteArray((end - start).toInt()).also { f.readFully(it) }
            }
        original = data.decodeToString(throwOnInvalidSequence = true)
        index = i
        return edits[i] ?: original
    }

    fun change(text: String) {
        if (text == original) edits.remove(index) else edits[index] = text
    }

    fun write(out: File) {
        source.inputStream().use { input ->
            out.outputStream().buffered().use { output ->
                var cursor = 0L
                val buf = ByteArray(65536)
                for ((page, text) in edits) {
                    while (cursor < offsets[page]) {
                        val n =
                            input.read(
                                buf,
                                0,
                                minOf(buf.size.toLong(), offsets[page] - cursor).toInt(),
                            )
                        check(n > 0)
                        output.write(buf, 0, n)
                        cursor += n
                    }
                    output.write(text.encodeToByteArray(throwOnInvalidSequence = true))
                    cursor = offsets[page + 1]
                    input.channel.position(cursor)
                }
                input.copyTo(output)
            }
        }
    }
}
