package dev.idev.studio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.input.*

/** Lightweight coloring for the Swift and Clang source editor, with one-to-one cursor positions. */
object SwiftColors : VisualTransformation {
    private val tokens =
        Regex(
            """//[^\n]*|"(?:[^"\\\n]|\\.)*"|[@#][a-zA-Z]+|\b(?:import|let|var|some|struct|class|func|if|else|guard|for|in|return|private|public|true|false|nil|self|async|await|try|throws|enum|case|switch|extension|init|static|void|int|long|unsigned|char|short|double|float|return|typedef|const|extern|sizeof|union|break|continue|while|do|id|instancetype|nonatomic|strong|weak)\b|\b[A-Z]\w*|\b\d+\b"""
        )

    override fun filter(text: AnnotatedString): TransformedText {
        if (text.length > 100000) return TransformedText(text, OffsetMapping.Identity)
        val out = AnnotatedString.Builder(text)
        for (match in tokens.findAll(text.text)) {
            val color =
                when (match.value.first()) {
                    '/' -> Color(0xff95a49d)
                    '"' -> Color(0xffadf681)
                    '@',
                    '#' -> Color(0xffffc98a)
                    in 'A'..'Z' -> Color(0xff88d8ff)
                    in '0'..'9' -> Color(0xfffee19f)
                    else -> Color(0xffd5a5ff)
                }
            out.addStyle(SpanStyle(color = color), match.range.first, match.range.last + 1)
        }
        return TransformedText(out.toAnnotatedString(), OffsetMapping.Identity)
    }
}
