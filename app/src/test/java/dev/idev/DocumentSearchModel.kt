package dev.idev


object DocumentSearchModel {
    private fun assertEquals(expected: Any, actual: Any) = check(expected == actual) { "$expected != $actual" }
    private fun words(depth: Int): List<String> =
        if (depth == 0) listOf("")
        else listOf("") + words(depth - 1).flatMap { listOf(it + "a", it + "B") }

    fun exhaustiveLiteralMatchesAndWrap() {
        for (text in words(6)) for (query in words(3)) {
            val search = DocumentSearch(text, query)
            val expected =
                if (query.isEmpty()) emptyList()
                else Regex(Regex.escape(query)).findAll(text).map { it.range.first }.toList()
            assertEquals(expected, search.matches)
            for (cursor in 0..text.length) {
                assertEquals(expected.firstOrNull { it >= cursor } ?: expected.firstOrNull() ?: -1,
                    search.next(cursor))
                assertEquals(expected.lastOrNull { it < cursor } ?: expected.lastOrNull() ?: -1,
                    search.previous(cursor))
            }
            for (replacement in listOf("", "a", "$1", "ñ")) {
                val result = if (query.isEmpty()) text else text.replace(query, replacement)
                assertEquals(result, search.replaceAll(replacement))
            }
        }
    }

    fun rejectsExcessiveGrowth() {
        check(runCatching {
            DocumentSearch("x".repeat(1026), "x").replaceAll("a".repeat(1024))
        }.exceptionOrNull() is IllegalArgumentException)
    }
}
