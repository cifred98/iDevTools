package dev.idev

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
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

/** Cache one page of syntax styling; moving the caret or typing a query does not retokenize it. */
internal class DocumentSyntax(private val code: Boolean) {
    private var input: AnnotatedString? = null
    private var styled: AnnotatedString? = null

    fun style(text: AnnotatedString): AnnotatedString {
        if (!code) return text
        if (input == text) return checkNotNull(styled)
        val result = buildAnnotatedString {
            append(text)
            for (match in tokens.findAll(text.text)) {
                val token = match.value
                val color = when {
                    token.startsWith("<") -> Color(0xff9ec8ff)
                    token.endsWith(":") -> Mint
                    token.startsWith('"') -> Color(0xfff0ce99)
                    else -> Color(0xffdbadff)
                }
                addStyle(SpanStyle(color = color), match.range.first, match.range.last + 1)
            }
        }
        input = text
        styled = result
        return result
    }
}

internal class Highlight(
    private val syntax: DocumentSyntax,
    private val search: DocumentSearch?,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val styled = syntax.style(text)
        val rendered = if (search == null || search.query.isEmpty()) styled else {
            // Normally this is the same index used for navigation and replacement.
            val matches = if (search.text == text.text) search else DocumentSearch(text.text, search.query)
            if (matches.matches.isEmpty()) styled else buildAnnotatedString {
                append(styled)
                for (offset in matches.matches)
                    addStyle(
                        SpanStyle(background = Color(0xff795619), color = Color.White),
                        offset, offset + matches.query.length,
                    )
            }
        }
        return TransformedText(rendered, OffsetMapping.Identity)
    }
}

class DocumentHistory {
    internal val undo = mutableStateListOf<TextFieldValue>()
    internal val redo = mutableStateListOf<TextFieldValue>()
}

@Composable
fun SourceEditor(
    value: String,
    code: Boolean,
    format: Boolean,
    plist: Boolean,
    historyState: DocumentHistory = remember { DocumentHistory() },
    change: (String) -> Unit,
) {
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    var searching by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var font by remember { mutableIntStateOf(14) }
    val undo = historyState.undo
    val redo = historyState.redo
    var issue by remember { mutableStateOf("") }
    fun apply(v: TextFieldValue, record: Boolean = true) {
        if (v.text != field.text) {
            if (record) {
                while (undo.isNotEmpty() &&
                    (undo.size >= 40 || undo.sumOf { it.text.length.toLong() } + field.text.length > 2_000_000)
                ) undo.removeAt(0)
                undo.add(field.copy(composition = null))
                redo.clear()
            }
            change(v.text)
        }
        field = v
        issue = ""
    }
    // Keep the query for reopening, but do not rescan the document while search is closed.
    val search = if (searching) remember(value, find) { DocumentSearch(value, find) } else null
    val syntax = remember(code) { DocumentSyntax(code) }
    val count = search?.matches?.size ?: 0
    val selected = field.selection
    val match = if (search != null && selected.length == find.length)
        search.matches.binarySearch(selected.min) else -1
    val focus = remember { FocusRequester() }
    val findFocus = remember { FocusRequester() }
    fun navigate(back: Boolean = false) {
        if (search == null) return
        val at = if (back) search.previous(selected.min) else search.next(selected.max)
        if (at < 0) return
        focus.requestFocus()
        field = TextFieldValue(value, TextRange(at, at + find.length))
    }
    fun replaceOne() {
        if (search == null) return
        val at = if (match >= 0) selected.min else search.next(selected.max)
        if (at < 0) return
        val updated = value.replaceRange(at, at + find.length, replacement)
        val end = at + replacement.length
        val next = DocumentSearch(updated, find).next(end)
        val range = if (next >= 0) TextRange(next, next + find.length) else TextRange(end)
        focus.requestFocus()
        apply(TextFieldValue(updated, range))
    }
    fun history(forward: Boolean) {
        val from = if (forward) redo else undo
        val to = if (forward) undo else redo
        if (from.isNotEmpty()) {
            to.add(field.copy(composition = null))
            apply(from.removeAt(from.lastIndex), false)
        }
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
    var jumpTarget by remember { mutableStateOf<Int?>(null) }
    var structured by remember { mutableStateOf(plist) }
    if (fields.isNotEmpty() && !full && !locked) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!structured, { structured = false }, { Text("Source") })
            FilterChip(structured, { structured = true }, { Text("Fields · ${fields.size}") })
            if (structured) {
                IconButton({ history(false) }, enabled = undo.isNotEmpty()) {
                    Icon(Icons.Rounded.Undo, "Undo field edit")
                }
                IconButton({ history(true) }, enabled = redo.isNotEmpty()) {
                    Icon(Icons.Rounded.Redo, "Redo field edit")
                }
            }
        }
        if (structured) {
            PropertyList(fields, value) { apply(TextFieldValue(it)) }
            return
        }
    }
    val editor: @Composable ColumnScope.() -> Unit = {
        LaunchedEffect(jumpTarget) {
            jumpTarget?.let { offset ->
                field = field.copy(selection = TextRange(offset), composition = null)
                focus.requestFocus()
                jumpTarget = null
            }
        }
        // Keep input in the editor window. A nested window can steal focus from the IME.
        if (jump) {
            var line by remember { mutableStateOf("") }
            val offset = line.toIntOrNull()?.let { lines.getOrNull(it - 1) }
            val inputFocus = remember { FocusRequester() }
            fun go() {
                if (offset == null) return
                jumpTarget = offset
                jump = false
            }
            BackHandler { jump = false }
            Column(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Go to line", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    line,
                    { line = it.filter { c -> c in '0'..'9' }.take(10) },
                    Modifier.fillMaxWidth().focusRequester(inputFocus).testTag("documentLineInput"),
                    singleLine = true,
                    label = { Text("Line number") },
                    supportingText = { Text("Enter 1 to ${lines.size} on this page") },
                    isError = line.isNotEmpty() && offset == null,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { go() }),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton({ jump = false }) { Text("Cancel") }
                    TextButton(::go, enabled = offset != null) { Text("Go") }
                }
            }
            LaunchedEffect(Unit) { inputFocus.requestFocus() }
        }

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
                IconButton({ history(false) }, enabled = !locked && undo.isNotEmpty()) {
                    Icon(Icons.Rounded.Undo, "Undo")
                }
                IconButton({ history(true) }, enabled = !locked && redo.isNotEmpty()) {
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
        if (search != null) {
            val position = when {
                find.isEmpty() -> "Enter text to find"
                match >= 0 -> "Match ${match + 1} of $count"
                count == 0 -> "No matches"
                else -> if (count == 1) "1 match on page" else "$count matches on page"
            }
            LaunchedEffect(Unit) { findFocus.requestFocus() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    find,
                    { find = it },
                    Modifier.weight(1f).testTag("documentFind").focusRequester(findFocus),
                    singleLine = true,
                    label = { Text("Find on page") },
                    trailingIcon = if (find.isNotEmpty()) {
                        {
                            IconButton({
                                find = ""
                                findFocus.requestFocus()
                            }) { Icon(Icons.Rounded.Clear, "Clear search") }
                        }
                    } else null,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                        onSearch = { navigate() }
                    ),
                )
                IconButton({ navigate(true) }, enabled = count > 0) {
                    Icon(Icons.Rounded.KeyboardArrowUp, "Previous match")
                }
                IconButton({ navigate() }, enabled = count > 0) {
                    Icon(Icons.Rounded.KeyboardArrowDown, "Next match")
                }
                IconButton({ searching = false }) {
                    Icon(Icons.Rounded.Close, "Close search")
                }
            }
            Text(
                position,
                Modifier.testTag("documentFindStatus").semantics {
                    liveRegion = LiveRegionMode.Polite
                },
                style = MaterialTheme.typography.labelMedium,
            )
            if (!locked) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        replacement,
                        { replacement = it },
                        Modifier.width(142.dp).testTag("documentReplacement"),
                        singleLine = true,
                        label = { Text("Replace with") },
                    )
                    Row {
                        TextButton({ replaceOne() }, enabled = count > 0) { Text("Replace") }
                        TextButton({
                            try {
                                apply(TextFieldValue(search.replaceAll(replacement)))
                            } catch (e: IllegalArgumentException) {
                                issue = e.message ?: "Replacement is too large."
                            }
                        }, enabled = count > 0) { Text("Replace all") }
                    }
                }
            }
        }
        if (issue.isNotBlank()) Text(issue, color = MaterialTheme.colorScheme.error)
        OutlinedTextField(
            field,
            { apply(it) },
            Modifier.fillMaxWidth()
                .then(if (full) Modifier.weight(1f) else Modifier)
                .testTag("documentSource")
                .semantics { contentDescription = "Document source" }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || !event.isCtrlPressed)
                        return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.F -> if (searching) findFocus.requestFocus() else searching = true
                        Key.G -> jump = true
                        Key.Z -> if (!locked) history(event.isShiftPressed)
                        Key.Y -> if (!locked) history(true)
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                }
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
            visualTransformation = remember(syntax, search, searching) {
                Highlight(syntax, search.takeIf { searching })
            },
            minLines = if (full) 1 else 7,
            maxLines = if (full) Int.MAX_VALUE else 18,
            colors =
                OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = Ink,
                    focusedContainerColor = Ink,
                ),
        )
        if (code && !locked && !(full && searching))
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
