package dev.idev

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import org.junit.Assert.*
import org.junit.Test

class DocumentHighlightTest {
    @Test
    fun syntaxIsReusedWhileChangingQueryAndPreservesOffsets() {
        val original = AnnotatedString("""{"name": "a", "note": "a"}""")
        val syntax = DocumentSyntax(true)
        val baseline = syntax.style(original)
        assertTrue(baseline.spanStyles.isNotEmpty())
        val search = DocumentSearch(original.text, "\"a\"")
        val rendered = Highlight(syntax, search).filter(original)

        assertSame(baseline, syntax.style(AnnotatedString(original.text)))
        assertSame(OffsetMapping.Identity, rendered.offsetMapping)
        assertEquals(original.text, rendered.text.text)
        assertEquals(search.matches, rendered.text.spanStyles.filter { it.item.color == Color.White }.map { it.start })
        val changed = AnnotatedString("[]")
        assertNotSame(baseline, syntax.style(changed))
        assertEquals(changed.text, syntax.style(changed).text)
    }

    @Test
    fun interimTextUsesCurrentMatchesAndKeepsExistingAnnotations() {
        val index = DocumentSearch("at the end", "end")
        val text = AnnotatedString("end", listOf(AnnotatedString.Range(SpanStyle(color = Color.Blue), 0, 3)))
        val highlighted = Highlight(DocumentSyntax(false), index).filter(text)
        assertEquals(text.text, highlighted.text.text)
        assertEquals(text.spanStyles.first(), highlighted.text.spanStyles.first())
        assertEquals(0, highlighted.text.spanStyles.last().start)
        assertEquals(3, highlighted.text.spanStyles.last().end)
    }
}
