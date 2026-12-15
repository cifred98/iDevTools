package dev.idev

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Only whitespace outside strings is changed, preserving numeric precision and duplicate keys. */
fun indentJson(text: String): String = buildString {
    var quoted = false
    var escape = false
    var level = 0
    var last = ' '
    fun newline() {
        append('\n')
        repeat(level.coerceAtMost(60)) { append("  ") }
    }
    for (c in text) {
        if (quoted) {
            append(c)
            if (escape) escape = false
            else if (c == '\\') escape = true else if (c == '"') quoted = false
        } else
            when (c) {
                ' ',
                '\t',
                '\n',
                '\r' -> continue
                '"' -> {
                    quoted = true
                    append(c)
                }
                '{',
                '[' -> {
                    append(c)
                    level++
                    newline()
                }
                '}',
                ']' -> {
                    level--
                    require(level >= 0)
                    if (last == '{' || last == '[')
                        while (isNotEmpty() && this[length - 1].isWhitespace()) deleteCharAt(
                            length - 1
                        )
                    else newline()
                    append(c)
                }
                ',' -> {
                    append(c)
                    newline()
                }
                ':' -> append(": ")
                else -> append(c)
            }
        last = c
    }
    require(!quoted && level == 0)
}

private val tokens =
    Regex("""<[^>]*>|"(?:[^"\\]++|\\.)*+"\s*:?|\b(?:true|false|null)\b|-?\b\d+(?:\.\d+)?""")

private class Highlight(val code: Boolean, val query: String) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val value = text.text
        val styled = buildAnnotatedString {
            append(text)
            if (code)
                for (match in tokens.findAll(value)) {
                    val token = match.value
                    val color =
                        when {
                            token.startsWith("<") -> Color(0xff9ec8ff)
                            token.endsWith(":") -> Mint
                            token.startsWith('"') -> Color(0xfff0ce99)
                            else -> Color(0xffdbadff)
                        }
                    addStyle(SpanStyle(color = color), match.range.first, match.range.last + 1)
                }
            if (query.isNotEmpty()) {
                var i = value.indexOf(query)
                while (i >= 0) {
                    addStyle(
                        SpanStyle(background = Color(0xff795619), color = Color.White),
                        i,
                        i + query.length,
                    )
                    i = value.indexOf(query, i + query.length)
                }
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }
}

@Composable
fun SourceEditor(
    value: String,
    code: Boolean,
    format: Boolean,
    plist: Boolean,
    change: (String) -> Unit,
) {
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    var searching by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var font by remember { mutableIntStateOf(14) }
    val undo = remember { ArrayDeque<TextFieldValue>() }
    val redo = remember { ArrayDeque<TextFieldValue>() }
    var issue by remember { mutableStateOf("") }
    fun apply(v: TextFieldValue, record: Boolean = true) {
        if (v.text != field.text) {
            if (record) {
                if (undo.size >= 40) undo.removeFirst()
                undo.addLast(field)
                redo.clear()
            }
            change(v.text)
        }
        field = v
        issue = ""
    }
    val count =
        remember(value, find) {
            if (find.isEmpty()) 0 else Regex(Regex.escape(find)).findAll(value).count()
        }
    fun next() {
        if (find.isEmpty()) return
        var at = value.indexOf(find, field.selection.max)
        if (at < 0) at = value.indexOf(find)
        if (at >= 0) field = field.copy(selection = TextRange(at, at + find.length))
    }
    val fields =
        remember(value, format, plist) {
            if (format || plist) runCatching { properties(value, plist) }.getOrDefault(emptyList())
            else emptyList()
        }
    var full by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var jump by remember { mutableStateOf(false) }
    val lines =
        remember(value) {
            buildList {
                add(0)
                value.forEachIndexed { i, c -> if (c == '\n') add(i + 1) }
            }
        }
    val focus = remember { FocusRequester() }
    if (jump) {
        var line by remember { mutableStateOf("") }
        val offset = line.toIntOrNull()?.let { lines.getOrNull(it - 1) }
        AlertDialog(
            onDismissRequest = { jump = false },
            title = { Text("Go to line") },
            text = {
                OutlinedTextField(
                    line,
                    { line = it.filter(Char::isDigit) },
                    singleLine = true,
                    label = { Text("1 – ${lines.size} on this page") },
                    keyboardOptions =
                        androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = KeyboardType.Number
                        ),
                )
            },
            confirmButton = {
                TextButton(
                    {
                        jump = false
                        focus.requestFocus()
                        field = field.copy(selection = TextRange(offset!!))
                    },
                    enabled = offset != null,
                ) {
                    Text("Go")
                }
            },
            dismissButton = { TextButton({ jump = false }) { Text("Cancel") } },
        )
    }
    var structured by remember { mutableStateOf(plist) }
    if (fields.isNotEmpty() && !full && !locked) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!structured, { structured = false }, { Text("Source") })
            FilterChip(structured, { structured = true }, { Text("Fields · ${fields.size}") })
            IconButton(
                {
                    if (undo.isNotEmpty()) {
                        redo.addLast(field)
                        apply(undo.removeLast(), false)
                    }
                },
                enabled = structured && undo.isNotEmpty(),
            ) {
                Icon(Icons.Rounded.Undo, "Undo field edit")
            }
        }
        if (structured) {
            PropertyList(fields, value) { apply(TextFieldValue(it)) }
            return
        }
    }
    val editor: @Composable ColumnScope.() -> Unit = {
        Row(
            Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(18.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton({ full = !full }) {
                Icon(
                    if (full) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    if (full) "Exit full screen" else "Full screen",
                )
            }
            IconToggleButton(locked, { locked = it }) {
                Icon(
                    if (locked) Icons.Rounded.Lock else Icons.Rounded.Edit,
                    if (locked) "Enable editing" else "Read only",
                )
            }
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton({ jump = true }) { Icon(Icons.Rounded.FormatListNumbered, "Go to line") }
                IconButton({ searching = !searching }) {
                    Icon(Icons.Rounded.Search, "Find and replace")
                }
                IconButton(
                    {
                        if (undo.isNotEmpty()) {
                            redo.addLast(field)
                            apply(undo.removeLast(), false)
                        }
                    },
                    enabled = !locked && undo.isNotEmpty(),
                ) {
                    Icon(Icons.Rounded.Undo, "Undo")
                }
                IconButton(
                    {
                        if (redo.isNotEmpty()) {
                            undo.addLast(field)
                            apply(redo.removeLast(), false)
                        }
                    },
                    enabled = !locked && redo.isNotEmpty(),
                ) {
                    Icon(Icons.Rounded.Redo, "Redo")
                }
                IconButton({ font-- }, enabled = font > 11) {
                    Icon(Icons.Rounded.TextDecrease, "Decrease text size")
                }
                IconButton({ font++ }, enabled = font < 24) {
                    Icon(Icons.Rounded.TextIncrease, "Increase text size")
                }
                if (format && !locked)
                    TextButton({
                        runCatching { indentJson(value) }
                            .onSuccess { apply(TextFieldValue(it)) }
                            .onFailure { issue = "Check JSON brackets and quotes." }
                    }) {
                        Text("Format")
                    }
            }
        }
        if (searching) {
            OutlinedTextField(
                find,
                { find = it },
                Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Find on page · $count matches") },
                trailingIcon = { TextButton(::next, enabled = count > 0) { Text("Next") } },
            )
            if (!locked)
                OutlinedTextField(
                    replacement,
                    { replacement = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Replace with") },
                    trailingIcon = {
                        TextButton(
                            { apply(TextFieldValue(value.replace(find, replacement))) },
                            enabled = count > 0,
                        ) {
                            Text("Replace all")
                        }
                    },
                )
        }
        if (issue.isNotBlank()) Text(issue, color = MaterialTheme.colorScheme.error)
        val query = if (searching) find else ""
        OutlinedTextField(
            field,
            { apply(it) },
            Modifier.fillMaxWidth()
                .then(if (full) Modifier.weight(1f) else Modifier)
                .focusRequester(focus),
            readOnly = locked,
            keyboardOptions =
                androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false),
            shape = RoundedCornerShape(16.dp),
            textStyle =
                MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = font.sp,
                    lineHeight = (font + 7).sp,
                ),
            visualTransformation = remember(code, query) { Highlight(code, query) },
            minLines = 7,
            maxLines = if (full) Int.MAX_VALUE else 18,
            colors =
                OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = Ink,
                    focusedContainerColor = Ink,
                ),
        )
        if (code && !locked)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (key in
                    listOf("⇥", "{", "}", "[", "]", "\"", ":", ",", "<", ">", "/", "=", "&")) {
                    TextButton(
                        {
                            val insert = if (key == "⇥") "    " else key
                            val range = field.selection
                            apply(
                                TextFieldValue(
                                    value.replaceRange(range.min, range.max, insert),
                                    TextRange(range.min + insert.length),
                                )
                            )
                            focus.requestFocus()
                        },
                        modifier = Modifier.width(42.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(key, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        val cursor = field.selection.end
        val current = lines.binarySearch(cursor).let { if (it < 0) -it - 2 else it }
        Text(
            (if (locked) "Read only   ·   " else "") +
                "Ln ${current+1}/${lines.size}   Col ${cursor-lines[current]+1}    ·    ${value.length} characters",
            modifier = Modifier.clickable { jump = true }.padding(vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall,
            color = Muted,
        )
    }
    if (full)
        Dialog(
            { full = false },
            properties =
                DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Column(
                Modifier.fillMaxSize()
                    .background(Ink)
                    .safeDrawingPadding()
                    .imePadding()
                    .padding(horizontal = 10.dp),
                content = editor,
            )
        }
    else Column(Modifier.fillMaxWidth(), content = editor)
}
