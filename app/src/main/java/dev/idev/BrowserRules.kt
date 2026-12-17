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

fun browserEntries(names: List<String>, query: String, sort: Int, onlyMedia: Boolean): List<String> {
    val alpha = String.CASE_INSENSITIVE_ORDER.thenBy { it }
    val order = when (sort) {
        1 -> alpha.reversed()
        2 -> compareBy<String> { it.substringAfterLast('.', "").lowercase() }.then(alpha)
        else -> alpha
    }
    return names.asSequence()
        .filter { it.isNotBlank() && it != "." && it != ".." && '/' !in it && '\u0000' !in it }
        .filter { it.contains(query, true) }
        .filter { !onlyMedia || it.substringAfterLast('.', "").lowercase() in mediaExtensions }
        .distinct().sortedWith(order).toList()
}
