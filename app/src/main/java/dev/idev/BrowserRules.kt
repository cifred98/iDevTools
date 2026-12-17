package dev.idev

import java.text.Normalizer

private val mediaExtensions = setOf(
    "jpg","jpeg","png","heic","mov","mp4","m4a","mp3","gif","webp","dng","heif"
)

private fun canonical(name: String) = Normalizer.normalize(name, Normalizer.Form.NFC)

fun browserNameError(name: String, names: List<String>): String? = when {
    name.isBlank() -> "Enter a name."
    name != name.trim() -> "Remove leading or trailing spaces."
    name == "." || name == ".." || name.any {
        it in "/\\:" || it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'
    } -> "Choose a single name without separators or control characters."
    name.encodeToByteArray().size > 255 -> "Choose a shorter name (255 bytes maximum)."
    names.any { canonical(it).equals(canonical(name), ignoreCase = true) } ->
        "This name is already in use."
    else -> null
}

/** Sorted and classified once per folder snapshot, not on every keystroke. */
internal class BrowserListing(names: List<String>, sort: Int) {
    private data class Entry(val name: String, val extension: String)
    private val entries: List<Entry>
    init {
        val alpha = compareBy<Entry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
            .thenBy { it.name }
        val order = when (sort) {
            1 -> alpha.reversed()
            2 -> compareBy<Entry> { it.extension }.then(alpha)
            else -> alpha
        }
        entries = names.asSequence()
            .filter { it.isNotBlank() && it != "." && it != ".." && '/' !in it && '\u0000' !in it }
            .distinct()
            .map { Entry(it, it.substringAfterLast('.', "").lowercase()) }
            .sortedWith(order)
            .toList()
    }

    private val allNames = entries.map(Entry::name)
    private val media = entries.filter { it.extension in mediaExtensions }.map(Entry::name)

    fun matching(query: String, onlyMedia: Boolean): List<String> {
        val names = if (onlyMedia) media else allNames
        return if (query.isEmpty()) names else names.filter { it.contains(query, ignoreCase = true) }
    }
}
