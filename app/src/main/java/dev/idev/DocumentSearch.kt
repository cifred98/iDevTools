package dev.idev

/** Literal, case-sensitive, non-overlapping matches within one editor page. */
class DocumentSearch(val text: String, val query: String) {
    val matches = buildList<Int> {
        if (query.isNotEmpty()) {
            var start = text.indexOf(query)
            while (start >= 0) {
                add(start)
                start = text.indexOf(query, start + query.length)
            }
        }
    }

    private fun insertion(cursor: Int) = matches.binarySearch(cursor).let {
        if (it < 0) -it - 1 else it
    }

    fun next(cursor: Int) =
        matches.getOrNull(insertion(cursor)) ?: matches.firstOrNull() ?: -1

    fun previous(cursor: Int) =
        matches.getOrNull(insertion(cursor) - 1) ?: matches.lastOrNull() ?: -1

    fun replaceAll(replacement: String): String {
        if (matches.isEmpty()) return text
        require(matches.size.toLong() * (replacement.length - query.length) <= 1_048_576) {
            "Too much inserted text. Replace fewer matches at a time."
        }
        return text.replace(query, replacement)
    }
}
