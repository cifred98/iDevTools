package dev.idev

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject

suspend fun plistConvert(data: ByteArray, binary: Boolean) =
    (Link().call("plist", if (binary) "binary" else "xml", data.b64()) as String).bytes64()

fun quoteName(name: String) = "\"" + name.replace("\"", "\"\"") + "\""

class DbCopy
private constructor(
    dir: File,
    initialize: (File) -> Unit,
    private val originalIndex: File? = null,
) : AutoCloseable {
    constructor(dir: File, data: ByteArray) : this(dir, { it.writeBytes(data) })

    constructor(dir: File, source: File) : this(dir, { source.copyTo(it, true) })

    companion object {
        // The large device manifest is only queried. Never copy or delete it on close.
        fun readIndex(source: File) = DbCopy(source.parentFile!!, {}, source)
    }

    private val file = originalIndex ?: File.createTempFile("working-", ".sqlite", dir)
    val db: SQLiteDatabase

    init {
        try {
            initialize(file)
            db =
                SQLiteDatabase.openDatabase(
                    file.path,
                    null,
                    (if (originalIndex == null) SQLiteDatabase.OPEN_READWRITE
                    else SQLiteDatabase.OPEN_READONLY) or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                    android.database.DatabaseErrorHandler {
                        throw android.database.sqlite.SQLiteDatabaseCorruptException(
                            "Invalid database"
                        )
                    },
                )
            db.execSQL("PRAGMA trusted_schema=OFF")
        } catch (e: Exception) {
            closeFiles()
            throw e
        }
    }

    fun tables() =
        db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND sql NOT LIKE 'CREATE VIRTUAL%' ORDER BY name",
                null,
            )
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    data class Cell(val name: String, val kind: Int, val value: String)

    data class Record(val id: Long, val fields: List<Cell>)

    fun columns(table: String): List<String> =
        db.rawQuery("SELECT * FROM ${quoteName(table)} LIMIT 0", null).use { it.columnNames.toList() }

    fun rows(
        table: String,
        page: Int,
        query: String = "",
        sort: String? = null,
        descending: Boolean = false,
    ): List<Record> {
        val columns = columns(table)
        require(sort == null || sort in columns)
        val filter =
            if (query.isEmpty()) ""
            else
                " WHERE " +
                    columns.joinToString(" OR ") {
                        "(typeof(${quoteName(it)}) != 'blob' AND instr(lower(CAST(${quoteName(it)} AS TEXT)),lower(?))>0)"
                    }
        // Preserve the SQLite field type but leave large payloads outside CursorWindow.
        val projection =
            columns.joinToString(",") { name ->
                val col = quoteName(name)
                "CASE WHEN typeof($col)='blob' THEN CAST(length($col) AS BLOB) ELSE $col END AS $col"
            }
        val order = sort?.let { "${quoteName(table)}.${quoteName(it)}" } ?: "_rowid_"
        return db.rawQuery(
                "SELECT _rowid_,$projection FROM ${quoteName(table)}$filter ORDER BY $order ${if(descending)"DESC" else "ASC"},_rowid_ LIMIT 11 OFFSET ${page*10}",
                if (query.isEmpty()) null else Array(columns.size) { query },
            )
            .use { c ->
                require(c.columnNames.drop(1).none { it.equals("_rowid_", true) })
                buildList {
                    while (c.moveToNext()) add(
                        Record(
                            c.getLong(0),
                            (1 until c.columnCount).map { i ->
                                Cell(
                                    c.getColumnName(i),
                                    c.getType(i),
                                    when (c.getType(i)) {
                                        Cursor.FIELD_TYPE_BLOB ->
                                            "Binary · ${bytes(c.getBlob(i).decodeToString().toLong())}"
                                        Cursor.FIELD_TYPE_NULL -> "NULL"
                                        else -> c.getString(i)
                                    },
                                )
                            },
                        )
                    )
                }
            }
    }

    fun quickCheck() =
        db.rawQuery("PRAGMA quick_check(1)", null).use {
            it.moveToFirst() && it.getString(0) == "ok"
        }

    fun blobPreview(table: String, id: Long, column: String): Pair<Long, ByteArray> {
        val col = quoteName(column)
        return db.rawQuery(
                "SELECT length($col), substr($col,1,65536) FROM ${quoteName(table)} WHERE _rowid_=? AND typeof($col)='blob'",
                arrayOf(id.toString()),
            )
            .use {
                check(it.moveToFirst())
                it.getLong(0) to (it.getBlob(1) ?: byteArrayOf())
            }
    }

    fun schema(table: String): List<Pair<String, String>> =
        db.rawQuery("PRAGMA table_info(" + quoteName(table) + ")", null).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    c.getString(1) to
                        (c.getString(2).ifBlank { "Any" } +
                            if (c.getInt(5) > 0) " · Key"
                            else if (c.getInt(3) > 0) " · Required" else "")
                )
            }
        }

    fun update(table: String, id: Long, cell: Cell, value: String) {
        val v = ContentValues()
        val key = quoteName(cell.name)
        when (cell.kind) {
            Cursor.FIELD_TYPE_INTEGER -> v.put(key, value.toLong())
            Cursor.FIELD_TYPE_FLOAT -> v.put(key, value.toDouble().also { require(it.isFinite()) })
            Cursor.FIELD_TYPE_STRING -> v.put(key, value)
            else -> error("Unsupported field")
        }
        check(db.update(quoteName(table), v, "_rowid_=?", arrayOf(id.toString())) == 1)
    }

    fun snapshot() = checkpoint().readBytes()

    fun checkpoint(): File {
        check(originalIndex == null)
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use {
            check(it.moveToFirst() && it.getInt(0) == 0)
        }
        return file
    }

    private fun closeFiles() {
        if (originalIndex == null) SQLiteDatabase.deleteDatabase(file)
    }

    override fun close() {
        db.close()
        closeFiles()
    }
}

@Composable
private fun SqlPanel(db: DbCopy, changed: () -> Unit) {
    var table by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    var query by remember(table) { mutableStateOf("") }
    var sort by remember(table) { mutableStateOf<String?>(null) }
    var descending by remember(table) { mutableStateOf(false) }
    var edit by remember(table, query, sort, descending) { mutableStateOf<Pair<Long, DbCopy.Cell>?>(null) }
    val tables = remember(db) { runCatching { db.tables() }.getOrDefault(emptyList()) }
    var search by remember { mutableStateOf("") }
    val coreData = "Z_METADATA" in tables || "Z_PRIMARYKEY" in tables
    if (table.isEmpty()) {
        PairStats(
            "Database",
            if (coreData) "Core Data" else "SQLite",
            "Tables",
            tables.size.toString(),
        )
        var status by remember(db, version) { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        TextButton(
            {
                status = "Checking…"
                scope.launch {
                    val ok =
                        withContext(Dispatchers.IO) { runCatching { db.quickCheck() }.getOrNull() }
                    status =
                        when (ok) {
                            true -> "SQLite quick check passed"
                            false -> "SQLite reported a problem"
                            null -> "Check unavailable"
                        }
                }
            },
            enabled = status != "Checking…",
        ) {
            Text(status.ifEmpty { "Check database integrity" })
        }
        OutlinedTextField(
            search,
            { search = it },
            Modifier.fillMaxWidth(),
            label = { Text("Find table · ${tables.size}") },
            singleLine = true,
        )
        val matches = remember(tables, search) {
            tables.filter { it.contains(search, true) }.sortedBy { coreData && it.startsWith("Z_") }
        }
        if (matches.isEmpty()) Text("No matching tables", color = Muted)
        else androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
            items(matches, key = { it }) { name ->
                Row(
                    Modifier.fillMaxWidth().clickable { table = name }.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Rounded.TableChart, null, tint = Mint)
                    Column(Modifier.weight(1f)) {
                        Text(name)
                        if (coreData)
                            Text(
                                if (name.startsWith("Z_")) "Core Data metadata" else "Entity table",
                                color = Muted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                }
            }
        }
        return
    }
    BackHandler { table = "" }
    TextButton({ table = "" }) { Text("‹  Tables    /    $table") }
    OutlinedTextField(
        query,
        { query = it },
        Modifier.fillMaxWidth(),
        label = { Text("Search values") },
        singleLine = true,
    )
    val schema = remember(table, db) { runCatching { db.schema(table) }.getOrDefault(emptyList()) }
    Fold("Columns", "${schema.size} fields") {
        schema.forEach { (column, type) -> Detail(column, type) }
    }
    val columns = remember(table, db) { runCatching { db.columns(table) }.getOrDefault(emptyList()) }
    val horizontal = rememberScrollState()
    val batchSize = 10
    val selectedTable = table
    val searchQuery = query
    val sortColumn = sort
    val sortDescending = descending
    val sourceKey = listOf(db, selectedTable, version, searchQuery, sortColumn, sortDescending)
    val rowsScroll = key(db, selectedTable, searchQuery, sortColumn, sortDescending) {
        androidx.compose.foundation.lazy.rememberLazyListState()
    }
    Column(Modifier.horizontalScroll(horizontal).background(Panel, RoundedCornerShape(14.dp))) {
        Row(Modifier.background(Mint.copy(alpha = .12f))) {
            Text("ID", Modifier.width(72.dp).padding(10.dp), color = Mint)
            for (name in columns) Text(
                name + if (sort == name) if (descending) " ↓" else " ↑" else "",
                Modifier.width(155.dp)
                    .clickable {
                        descending = sort == name && !descending
                        sort = name
                    }
                    .padding(10.dp),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ContinuousChunkList(
            sourceKey = sourceKey,
            chunkSize = batchSize,
            modifier = Modifier.width((72 + columns.size * 155).dp).heightIn(max = 420.dp),
            state = rowsScroll,
            emptyText = "No matching rows",
            load = { page ->
                if (page == 0 && searchQuery.isNotEmpty()) delay(250)
                val data = withContext(Dispatchers.IO) {
                    db.rows(selectedTable, page, searchQuery, sortColumn, sortDescending)
                }
                ScrollChunk(data.take(batchSize), data.size > batchSize)
            },
        ) { record ->
            Row(Modifier.background(if (record.id % 2 == 0L) Ink.copy(alpha = .4f) else Panel)) {
                Text(record.id.toString(), Modifier.width(72.dp).padding(10.dp), color = Muted)
                for (c in record.fields) Text(
                    c.value,
                    Modifier.width(155.dp)
                        .clickable(enabled = c.kind in 1..4) { edit = record.id to c }
                        .padding(10.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = if (c.kind in 1..3) androidx.compose.ui.graphics.Color.White else Muted,
                )
            }
        }
    }
    Text("Tap a heading to sort, a value to edit or binary data to inspect.", color = Muted)
    edit?.let { (id, field) ->
        if (field.kind == Cursor.FIELD_TYPE_BLOB) {
            BlobDialog(db, table, id, field.name) { edit = null }
            return@let
        }
        var value by remember { mutableStateOf(field.value) }
        var failed by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text(field.name) },
            text = {
                OutlinedTextField(
                    value,
                    { value = it },
                    isError = failed,
                    maxLines = 8,
                    supportingText = { if (failed) Text("Invalid value or database constraint") },
                )
            },
            confirmButton = {
                TextButton({
                    runCatching { db.update(table, id, field, value) }
                        .onSuccess {
                            changed()
                            version++
                            edit = null
                        }
                        .onFailure { failed = true }
                }) {
                    Text("Apply to copy")
                }
            },
            dismissButton = { TextButton({ edit = null }) { Text("Cancel") } },
        )
    }
}

// Allow extensionless and custom text formats without treating arbitrary binary as text.
fun editableDocument(path: String, source: File): Boolean = runCatching {
    val prefix = source.inputStream().use { it.readNBytes(4096) }
    val head = prefix.decodeToString()
    when {
        head.startsWith("SQLite format 3") || head.startsWith("bplist") -> true
        path.endsWith(".plist", ignoreCase = true) -> true
        head.any { it.code < 32 && it !in "\t\r\n\u000C" } -> false
        else -> {
            // Validate the first complete page, never a truncated multibyte character.
            Pages(source).read(0)
            true
        }
    }
}.getOrDefault(false)

@Composable
fun DocumentEditor(
    t: Tools,
    path: String,
    source: File,
    live: Boolean,
    domain: String? = null,
    origin: String? = null,
) {
    val ext = path.substringAfterLast('.', "").lowercase()
    val head = remember(source) {
        runCatching { source.inputStream().use { it.readNBytes(16).decodeToString() } }.getOrDefault("")
    }
    val sql = head.startsWith("SQLite format 3")
    val binary = head.startsWith("bplist")
    val plist = binary || ext == "plist" || head.startsWith("<plist")
    val json =
        ext == "json" ||
            head.trimStart().let { it.startsWith("[") || it.startsWith("{") } &&
                !plist &&
                ext.isEmpty()
    if (!remember(path, source) { editableDocument(path, source) }) return
    key(path, source) {
        var db by remember { mutableStateOf<DbCopy?>(null) }
        var content by remember { mutableStateOf<String?>(null) }
        var dirty by remember { mutableStateOf(false) }
        var note by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf(false) }
        val state by t.state.collectAsState()
        val device = remember { if (live) state.fileOwner else state.uid }
        val baseline = remember { mutableStateOf(source) }
        var saving by remember { mutableStateOf(false) }
        var processing by remember { mutableStateOf(false) }
        val busy = saving || processing
        val app = domain?.appId()
        val writable =
            (origin == null || origin == device) &&
                (live || app != null) &&
                device != null &&
                state.uid == device
        val scope = rememberCoroutineScope()
        var pages by remember { mutableStateOf<Pages?>(null) }
        var number by remember { mutableIntStateOf(0) }
        var archive by remember { mutableStateOf<JSONObject?>(null) }
        val xml = remember { if (plist) t.scratch() else source }
        LaunchedEffect(source) {
            runCatching {
                    if (sql) db = withContext(Dispatchers.IO) { DbCopy(t.scratchDir(), source) }
                    else {
                        if (plist)
                            try {
                                convertFile(source, xml, false)
                            } catch (e: Exception) {
                                if (!binary || e is CancellationException) throw e
                                archive = inspectArchive(source, 0)
                                return@runCatching
                            }
                        val doc = Pages(xml)
                        content = doc.read(0)
                        pages = doc
                    }
                }
                .onFailure {
                    note =
                        "Cannot open this document. Check the encoding, file format and free space."
                }
        }
        DisposableEffect(source) {
            onDispose {
                if (baseline.value != source) baseline.value.delete()
                db?.close()
                if (plist) xml.delete()
            }
        }
        suspend fun output(): File =
            withContext(Dispatchers.IO) {
                db?.let {
                    return@withContext it.checkpoint()
                }
                val text = t.scratch()
                try {
                    pages!!.write(text)
                } catch (e: Exception) {
                    text.delete()
                    throw e
                }
                if (json)
                    try {
                        Link().call("validateJson", text.path)
                    } catch (e: Exception) {
                        text.delete()
                        throw e
                    }
                if (!plist) return@withContext text
                val out = t.scratch()
                try {
                    convertFile(text, out, binary)
                    out
                } catch (e: Exception) {
                    out.delete()
                    throw e
                } finally {
                    text.delete()
                }
            }
        val export =
            rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
                if (uri != null)
                    scope.launch {
                        processing = true
                        runCatching {
                                val data = output()
                                try {
                                    withContext(Dispatchers.IO) {
                                        t.contentResolver.openOutputStream(uri, "wt")!!.use { out ->
                                            data.inputStream().use { it.copyTo(out) }
                                        }
                                    }
                                } finally {
                                    if (!sql) data.delete()
                                }
                            }
                            .onSuccess { note = "Copy saved" }
                            .onFailure { note = "Could not save. Check the document format." }
                        processing = false
                    }
            }
        val exportCopy = { export.launch(path.substringAfterLast('/')) }
        GuardEdits(path, dirty, busy, exportCopy)
        archive?.let { ArchiveViewer(source, it) }
        if (archive == null)
            Text(
                when {
                    sql -> "SQLite · Working copy"
                    binary -> "Binary plist · XML view"
                    plist -> "XML property list"
                    json -> "JSON"
                    else -> "UTF-8 text"
                },
                color = Mint,
            )
        if (note.isNotEmpty()) Text(note)
        if (!live && app == null)
            Text("Export only · This domain has no direct app file service.", color = Muted)
        if (archive == null && !live && app != null)
            Text(
                "Direct save requires iOS access to ${app}. The backup stays unchanged.",
                color = Muted,
            )
        if (content != null || db != null)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (writable)
                    Button({ confirm = true }, enabled = dirty && !busy && !state.busy) {
                        Text(if (saving) "Saving…" else "Save to iPhone")
                    }
                OutlinedButton(exportCopy, enabled = !busy) {
                    Text("Export copy")
                }
                if (json || plist)
                    TextButton({
                        processing = true
                        scope.launch {
                            runCatching { output().delete() }
                                .onSuccess {
                                    note = if (json) "Valid JSON" else "Valid property list"
                                }
                                .onFailure { note = it.message ?: "Invalid document" }
                            processing = false
                        }
                    }, enabled = !busy) {
                        Text("Validate")
                    }
            }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (dirty) Text("Unsaved changes", color = MaterialTheme.colorScheme.primary)
        if (confirm)
            Confirm(
                "Replace file on ${state.name}?",
                listOfNotNull(
                        app,
                        path,
                        if (sql)
                            "Close the app on the iPhone first. Active database files cannot be safely replaced."
                        else null,
                    )
                    .joinToString("\n"),
                "Replace",
                { confirm = false },
            ) {
                confirm = false
                saving = true
                scope.launch {
                    runCatching {
                            val data = output()
                            val update =
                                if (sql)
                                    withContext(Dispatchers.IO) { data.copyTo(t.scratch(), true) }
                                else data
                            if (live) t.replaceDocument(path, source, update)
                            else {
                                try {
                                    t.saveAppDocument(
                                        domain!!,
                                        path,
                                        baseline.value,
                                        update,
                                        device!!,
                                    )
                                } catch (e: Exception) {
                                    update.delete()
                                    throw e
                                }
                                if (baseline.value != source) baseline.value.delete()
                                baseline.value = update
                            }
                        }
                        .onSuccess {
                            note = "Saved to iPhone"
                            pages?.markSaved()
                            dirty = false
                        }
                        .onFailure {
                            note =
                                it.message ?: "Unable to replace this file. Export a copy instead."
                        }
                    saving = false
                }
            }
        var overview by remember { mutableStateOf(true) }
        // Keep per-page undo across validation, export and overview switches.
        val history = remember(number) { DocumentHistory() }
        val multi = plist && (number > 0 || pages?.hasNext == true)
        if (multi && !busy)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(overview, { overview = true }, { Text("Original overview") })
                FilterChip(!overview, { overview = false }, { Text("Edit pages") })
            }
        if (!busy && multi && overview) PlistOverview(xml)
        else if (!busy) {
            pages?.let { doc ->
                if (number > 0 || doc.hasNext)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        fun move(i: Int) {
                            runCatching { doc.read(i) }
                                .onSuccess {
                                    content = it
                                    number = i
                                }
                                .onFailure { note = "Invalid UTF-8 on this page" }
                        }
                        TextButton({ move(number - 1) }, enabled = number > 0) { Text("Previous") }
                        Text("Page ${number+1}")
                        TextButton({ move(number + 1) }, enabled = doc.hasNext) { Text("Next") }
                    }
            }
            content?.let { text ->
                key(number) {
                    SourceEditor(
                        text,
                        plist || json || ext in setOf("xml", "html", "gpx"),
                        json && number == 0 && pages?.hasNext == false,
                        plist,
                        history,
                    ) {
                        pages?.change(it)
                        content = it
                        dirty = pages?.dirty == true
                        note = ""
                    }
                }
            }
            db?.let { SqlPanel(it) { dirty = true } }
        }
    }
}
