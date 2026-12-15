package dev.idev

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import org.json.JSONTokener

// Edit just the scalar span, preserving other fields, object order and numeric spelling.
data class Property(
    val key: String,
    val kind: String,
    val value: String,
    val span: IntRange,
    val plist: Boolean,
) {
    fun replace(source: String, input: String): String {
        val raw =
            when (kind) {
                "boolean" -> {
                    require(input == "true" || input == "false")
                    if (plist) "<$input/>" else input
                }
                "integer" ->
                    input.also { require(it.toLongOrNull() != null || it.toULongOrNull() != null) }
                "real",
                "number" -> input.also { require(it.toDoubleOrNull()?.isFinite() == true) }
                "data" -> input.also { decodeData(input) }
                "date" -> input.also { java.time.Instant.parse(input) }
                "string" ->
                    if (plist) input.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    else JSONObject.quote(input)
                else -> error("Unsupported field")
            }
        val emptyTag =
            plist && kind in listOf("string", "data") && source.substring(span).startsWith("<$kind")
        return source.replaceRange(span, if (emptyTag) "<$kind>$raw</$kind>" else raw)
    }
}

private val xmlField =
    Regex(
        """</?(?:array|dict)\s*/?>|<(key|string|integer|real|date|data)>([^<]*)</\1>|<(true|false|string|data)\s*/>"""
    )

private class Branch(
    val name: String,
    val array: Boolean,
    var key: String? = null,
    var index: Int = 0,
) {
    fun next(): String = if (array) "[${index++}]" else key?.also { key = null } ?: "Value"
}

private fun plistProperties(source: String): List<Property> = buildList {
    val stack = mutableListOf(Branch("", false))
    for (m in xmlField.findAll(source)) {
        val v = m.value
        val top = stack.last()
        if (v.startsWith("</")) {
            if (stack.size > 1) stack.removeAt(stack.lastIndex)
            continue
        }
        val type = m.groups[1]?.value ?: m.groupValues[3]
        val body = m.groups[2]
        if (type == "key") {
            top.key = xmlText(body!!.value)
            continue
        }
        val name = top.next()
        if (type.isEmpty()) {
            if (!v.endsWith("/>"))
                stack.add(
                    Branch(
                        if (stack.size == 1 && name == "Value") "" else name,
                        v.startsWith("<array"),
                    )
                )
            continue
        }
        val path = (stack.map { it.name }.filter { it.isNotBlank() } + name).joinToString(" › ")
        val flag = type == "true" || type == "false"
        add(
            Property(
                path,
                if (flag) "boolean" else type,
                if (flag) type else xmlText(body?.value.orEmpty()),
                body?.range ?: m.range,
                true,
            )
        )
    }
}

private val jsonToken =
    Regex(""""(?:[^"\\]++|\\.)*+"|true|false|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?|\S""")

private fun xmlText(s: String) =
    s.replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

fun properties(source: String, plist: Boolean): List<Property> = buildList {
    if (plist) {
        addAll(plistProperties(source))
    } else {
        val tokens = jsonToken.findAll(source).toList()
        for (i in 2 until tokens.size) {
            if (tokens[i - 1].value != ":" || !tokens[i - 2].value.startsWith('"')) continue
            val key = JSONTokener(tokens[i - 2].value).nextValue().toString()
            val v = tokens[i]
            val kind =
                when {
                    v.value.startsWith('"') -> "string"
                    v.value == "true" || v.value == "false" -> "boolean"
                    v.value.first() in "-0123456789" -> "number"
                    else -> continue
                }
            add(
                Property(
                    key,
                    kind,
                    if (kind == "string") JSONTokener(v.value).nextValue().toString() else v.value,
                    v.range,
                    false,
                )
            )
        }
    }
}

@Composable
fun PropertyList(fields: List<Property>, source: String, change: (String) -> Unit) {
    var search by remember { mutableStateOf("") }
    var edit by remember(source) { mutableStateOf<Property?>(null) }
    var decodedEdit by remember(source) { mutableStateOf(false) }
    var count by remember(search) { mutableIntStateOf(30) }
    val filtered =
        fields.filter { it.key.contains(search, true) || it.value.contains(search, true) }
    OutlinedTextField(
        search,
        { search = it },
        Modifier.fillMaxWidth(),
        label = { Text("Find key or value · ${filtered.size}") },
        singleLine = true,
    )
    filtered.take(count).forEach { field ->
        if (field.kind == "data" || remember(field) { field.encodedString() }) {
            DataField(field) {
                decodedEdit = it
                edit = field
            }
            HorizontalDivider(color = Panel)
            return@forEach
        }
        Row(
            Modifier.fillMaxWidth().clickable { edit = field }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(field.key, color = Mint)
                Text(field.kind, style = MaterialTheme.typography.labelSmall, color = Muted)
            }
            if (field.kind == "boolean")
                Switch(field.value == "true", { change(field.replace(source, it.toString())) })
            else
                Text(
                    field.value.ifEmpty { "(empty)" },
                    Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
        }
        HorizontalDivider(color = Panel)
    }
    if (filtered.size > count) TextButton({ count += 30 }) { Text("More fields") }
    edit?.let { field ->
        val asText = decodedEdit && (field.kind == "data" || field.encodedString())
        var input by
            remember(field) {
                mutableStateOf(
                    if (asText) decodeData(field.value).decodeToString() else field.value
                )
            }
        var failed by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text(field.key) },
            text = {
                OutlinedTextField(
                    input,
                    { input = it },
                    label = {
                        Text(
                            if (asText) "UTF-8 · saved as Base64"
                            else if (field.kind == "data") "Base64" else field.kind
                        )
                    },
                    supportingText = { if (failed) Text("Invalid ${field.kind} value") },
                    maxLines = 8,
                    isError = failed,
                )
            },
            confirmButton = {
                TextButton({
                    runCatching { field.replace(source, if (asText) encodeData(input) else input) }
                        .onSuccess {
                            change(it)
                            edit = null
                        }
                        .onFailure { failed = true }
                }) {
                    Text("Apply")
                }
            },
            dismissButton = { TextButton({ edit = null }) { Text("Cancel") } },
        )
    }
}

fun encodeData(text: String): String =
    java.util.Base64.getEncoder().encodeToString(text.encodeToByteArray())

// Keep ordinary strings in place unless a canonical Base64 value decodes to a known format.
fun Property.encodedString(): Boolean {
    if (
        kind != "string" ||
            value.length < 8 ||
            value.length % 4 != 0 ||
            (!value.endsWith("=") && value.length < 24)
    )
        return false
    return runCatching {
            val raw = decodeData(value)
            java.util.Base64.getEncoder().encodeToString(raw) == value &&
                dataType(raw) !in listOf("Binary", "Empty data")
        }
        .getOrDefault(false)
}

fun decodeData(input: String): ByteArray =
    java.util.Base64.getDecoder().decode(input.filterNot(Char::isWhitespace))

fun dataType(b: ByteArray): String {
    val prefix = b.take(24).toByteArray().decodeToString()
    return when {
        prefix.startsWith("bplist") -> "Binary plist"
        prefix.startsWith("SQLite format 3") -> "SQLite"
        prefix.startsWith("PK\u0003\u0004") -> "ZIP"
        prefix.startsWith("<?xml") || prefix.startsWith("<plist") -> "XML"
        b.isEmpty() -> "Empty data"
        runCatching {
                b.decodeToString(throwOnInvalidSequence = true).none {
                    it.isISOControl() && !it.isWhitespace()
                }
            }
            .getOrDefault(false) -> "UTF-8"
        else -> "Binary"
    }
}

@Composable
fun DataField(field: Property, edit: (Boolean) -> Unit) {
    val data = remember(field) { runCatching { decodeData(field.value) }.getOrNull() }
    val kind = remember(data) { data?.let(::dataType) ?: "Invalid Base64" }
    var expanded by remember(field) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(field.key, color = Mint)
                Text(
                    (if (field.kind == "string") "Base64 string · " else "") +
                        kind +
                        (data?.let { " · " + bytes(it.size.toLong()) } ?: ""),
                    color = Muted,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide" else "Inspect") }
        }
        if (expanded) {
            if (data != null) {
                var hex by remember {
                    mutableStateOf(kind !in listOf("UTF-8", "XML", "Binary plist"))
                }
                var decoded by remember { mutableStateOf("") }
                LaunchedEffect(data) {
                    decoded =
                        if (kind == "Binary plist")
                            runCatching { plistConvert(data, false).decodeToString() }
                                .getOrDefault("Unable to decode embedded plist")
                        else if (kind in listOf("UTF-8", "XML")) data.decodeToString() else ""
                }
                if (decoded.isNotEmpty())
                    Row {
                        FilterChip(
                            !hex,
                            { hex = false },
                            { Text(if (kind == "Binary plist") "Plist" else "Text") },
                        )
                        FilterChip(hex, { hex = true }, { Text("Hex") })
                    }
                val preview =
                    remember(hex, decoded, data) {
                        if (hex)
                            data.take(512).chunked(8).joinToString("\n") { row ->
                                row.joinToString(" ") { "%02X".format(it) }
                            }
                        else decoded.take(4096)
                    }
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        preview,
                        Modifier.fillMaxWidth()
                            .heightIn(max = 232.dp)
                            .verticalScroll(rememberScrollState())
                            .background(Ink)
                            .padding(10.dp),
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (if (hex) data.size > 512 else decoded.length > 4096)
                    Text("Preview truncated", color = Muted)
            }
            Row {
                if (kind == "UTF-8" || kind == "XML")
                    TextButton({ edit(true) }) { Text("Edit text") }
                TextButton({ edit(false) }) {
                    Text(if (field.kind == "string") "Edit string" else "Edit Base64")
                }
            }
        }
    }
}

// For documents spanning text pages, scan the normalized XML as a single tree.
// Store only a short preview of each value and no Base64 payload in the index.
data class PlistItem(val path: String, val type: String, val preview: String)

fun plistOutline(file: java.io.File): List<PlistItem> =
    file.inputStream().buffered().use { input ->
        val parser = android.util.Xml.newPullParser()
        parser.setInput(input, "UTF-8")
        val stack = mutableListOf(Branch("", false))
        buildList {
            while (true) {
                when (parser.next()) {
                    org.xmlpull.v1.XmlPullParser.END_DOCUMENT -> break
                    org.xmlpull.v1.XmlPullParser.END_TAG ->
                        if (parser.name in listOf("dict", "array") && stack.size > 1)
                            stack.removeAt(stack.lastIndex)
                    org.xmlpull.v1.XmlPullParser.START_TAG -> {
                        val tag = parser.name
                        if (tag == "plist") continue
                        val top = stack.last()
                        if (tag == "key") {
                            top.key = parser.nextText()
                            continue
                        }
                        val name = top.next()
                        if (tag == "dict" || tag == "array") {
                            stack.add(Branch(if (stack.size == 1) "" else name, tag == "array"))
                            continue
                        }
                        val path =
                            (stack.map { it.name }.filter { it.isNotBlank() } + name).joinToString(
                                " › "
                            )
                        val text = parser.nextText()
                        val preview =
                            when (tag) {
                                "true",
                                "false" -> tag
                                "data" -> {
                                    val prefix =
                                        text
                                            .asSequence()
                                            .filterNot(Char::isWhitespace)
                                            .take(96)
                                            .joinToString("")
                                    val size =
                                        text.count { !it.isWhitespace() } * 3L / 4 -
                                            text.takeLast(16).count { it == '=' }
                                    val raw = decodeData(prefix)
                                    val kind = dataType(raw)
                                    bytes(size) +
                                        " · " +
                                        kind +
                                        "\n" +
                                        if (kind == "UTF-8") raw.decodeToString()
                                        else raw.take(16).joinToString(" ") { "%02X".format(it) }
                                }
                                else -> text.take(200)
                            }
                        add(PlistItem(path, tag, preview))
                    }
                }
            }
        }
    }

@Composable
fun PlistOverview(xml: java.io.File) {
    val items by
        produceState<List<PlistItem>?>(null, xml) {
            value =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { plistOutline(xml) }.getOrDefault(emptyList())
                }
        }
    val list = items ?: return
    var query by remember { mutableStateOf("") }
    var binary by remember { mutableStateOf(false) }
    var count by remember(query, binary) { mutableIntStateOf(30) }
    val results =
        remember(list, query, binary) {
            list.filter {
                (!binary || it.type == "data") &&
                    (it.path.contains(query, true) || it.preview.contains(query, true))
            }
        }
    OutlinedTextField(
        query,
        { query = it },
        Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("Search original · ${results.size} values") },
    )
    FilterChip(binary, { binary = !binary }, { Text("Data only") })
    results.take(count).forEach {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text(it.path, color = Mint)
            Text(it.preview, style = MaterialTheme.typography.bodyMedium)
        }
        HorizontalDivider(color = Panel)
    }
    if (results.size > count) TextButton({ count += 30 }) { Text("More values") }
}
