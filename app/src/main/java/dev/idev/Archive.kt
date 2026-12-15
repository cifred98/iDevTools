package dev.idev

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*
import org.json.*

suspend fun DbCopy.fileMetadata(hash: String): JSONObject =
    withContext(Dispatchers.IO) {
        val record =
            db.rawQuery(
                    "SELECT file FROM Files WHERE fileID=? AND length(file)<=524288",
                    arrayOf(hash),
                )
                .use { if (it.moveToFirst()) it.getBlob(0) else null }
                ?: return@withContext JSONObject()
        Link().call("fileMetadata", "", record.b64()) as JSONObject
    }

@Composable
fun FileFacts(index: DbCopy?, file: BackupFile, data: File) {
    val meta by
        produceState(JSONObject(), index, file) {
            if (index != null)
                value = runCatching { index.fileMetadata(file.hash) }.getOrDefault(JSONObject())
        }
    fun date(key: String) =
        meta
            .optLong(key)
            .takeIf { it in 1..253402300799L }
            ?.let {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(it * 1000))
            }
    val modified = date("LastModified")
    val created = date("Birth")
    val declared = meta.optLong("Size", -1)
    if (declared >= 0 && declared != data.length())
        Text(
            "Manifest size differs from the stored file. Check the contents before editing.",
            color = MaterialTheme.colorScheme.tertiary,
            style = MaterialTheme.typography.bodySmall,
        )
    Fold("File information", listOfNotNull(bytes(data.length()), modified).joinToString(" · ")) {
        Detail("Size", "%,d bytes".format(data.length()))
        if (declared >= 0 && declared != data.length())
            Detail("Manifest size", "%,d bytes".format(declared))
        Detail("Modified", modified)
        Detail("Created", created)
        Detail("Domain", file.domain)
        Detail("Folder", file.path.substringBeforeLast('/', "/"))
    }
}

suspend fun inspectArchive(source: File, offset: Int) =
    Link().call("inspectArchive", source.path, offset.toString()) as JSONObject

@Composable
fun ArchiveViewer(source: File, initial: JSONObject) {
    var offset by remember(source) { mutableIntStateOf(0) }
    val count = initial.optInt("count")
    val result by
        produceState<JSONObject?>(initial, offset) {
            value =
                if (offset == 0) initial
                else
                    withContext(Dispatchers.IO) {
                        runCatching { inspectArchive(source, offset) }.getOrNull()
                    }
        }
    Text("Keyed archive · Read only", color = Mint)
    initial.optJSONObject("top")?.let { ReportFields(it) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ offset -= 16 }, enabled = offset > 0) { Text("Previous") }
        Text("${offset+1}–${minOf(offset+16,count)} of $count", Modifier.weight(1f))
        TextButton({ offset += 16 }, enabled = offset + 16 < count) { Text("Next") }
    }
    val list = result?.optJSONArray("objects")
    if (list == null) Text("Unable to read these objects.")
    else
        for (i in 0 until list.length()) {
            val obj = list.getJSONObject(i)
            val raw = obj.opt("value")
            val title =
                "#" +
                    obj.optInt("index") +
                    "  " +
                    if (!obj.isNull("class")) obj.optString("class")
                    else
                        when (raw) {
                            is JSONObject -> "Dictionary"
                            is JSONArray -> "Array"
                            else -> "Value"
                        }
            Fold(
                title,
                if (raw is JSONObject || raw is JSONArray) "" else raw.toString().take(60),
            ) {
                if (raw is JSONObject || raw is JSONArray) ReportFields(raw)
                else Text(raw.toString())
            }
        }
    Text(
        "Preview shows up to 64 fields per object. Long strings are shortened.",
        color = Muted,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
fun BlobDialog(db: DbCopy, table: String, id: Long, column: String, close: () -> Unit) {
    var header by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var hex by remember { mutableStateOf("") }
    var raw by remember { mutableStateOf(false) }
    LaunchedEffect(db, table, id, column) {
        runCatching {
                val (length, b) = withContext(Dispatchers.IO) { db.blobPreview(table, id, column) }
                val kind = dataType(b)
                header = "$kind · " + bytes(length)
                hex =
                    b.take(512).chunked(8).joinToString("\n") { row ->
                        row.joinToString(" ") { "%02X".format(it) }
                    }
                text =
                    when (kind) {
                        "UTF-8",
                        "XML" -> b.decodeToString().take(4096)
                        "Binary plist" ->
                            if (b.size.toLong() == length)
                                runCatching { plistConvert(b, false).decodeToString().take(4096) }
                                    .getOrDefault("")
                            else ""
                        else -> ""
                    }
            }
            .onFailure { header = "Cannot read this value" }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(column) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(header, color = Mint)
                if (text.isNotEmpty())
                    Row {
                        FilterChip(!raw, { raw = false }, { Text("Decoded") })
                        FilterChip(raw, { raw = true }, { Text("Hex") })
                    }
                Text(
                    if (raw || text.isEmpty()) "Hex preview · first 512 bytes"
                    else "Text preview · up to 4,096 characters",
                    color = Muted,
                    style = MaterialTheme.typography.labelSmall,
                )
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        if (raw || text.isEmpty()) hex else text,
                        Modifier.verticalScroll(rememberScrollState()),
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = { TextButton(close) { Text("Done") } },
    )
}

data class Inventory(
    val present: Int,
    val missing: Int,
    val stored: Long,
    val different: Int,
    val unknown: Int,
)

suspend fun inspectInventory(dir: File): Inventory =
    withContext(Dispatchers.IO) {
        var present = 0
        var missing = 0
        var total = 0L
        var different = 0
        var unknown = 0
        DbCopy.readIndex(File(dir, "Manifest.db")).use { index ->
            index.db.rawQuery("SELECT fileID FROM Files WHERE flags=1", null).use { c ->
                while (c.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val hash = c.getString(0)
                    val entry = dir.backupEntry(hash)
                    if (!entry.isFile) {
                        missing++
                        continue
                    }
                    present++
                    val size = entry.length()
                    total += size
                    val expected =
                        runCatching { index.fileMetadata(hash).optLong("Size", -1L) }
                            .getOrDefault(-1L)
                    if (expected < 0) unknown++ else if (size != expected) different++
                }
            }
        }
        Inventory(present, missing, total, different, unknown)
    }

@Composable
fun CacheCheck(dir: File, close: () -> Unit) {
    var data by remember(dir) { mutableStateOf<Inventory?>(null) }
    var error by remember(dir) { mutableStateOf(false) }
    LaunchedEffect(dir) {
        runCatching { inspectInventory(dir) }.onSuccess { data = it }.onFailure { error = true }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Cache check") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val info = data
                when {
                    error ->
                        Text("Cannot read the manifest.", color = MaterialTheme.colorScheme.error)
                    info == null -> Text("Comparing the file list and sizes…")
                    else -> {
                        PairStats(
                            "Present",
                            "%,d".format(info.present),
                            "Stored",
                            bytes(info.stored),
                        )
                        Detail("Missing", info.missing)
                        Detail("Different size", info.different)
                        Detail("No size information", info.unknown)
                        Text(
                            "This compares files with the manifest. A size difference alone does not establish corruption.",
                            color = Muted,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(close) { Text("Close") } },
    )
}
