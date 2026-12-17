package dev.idev

import android.net.Uri
import android.provider.DocumentsContract as Docs
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.*

data class BackupFile(val hash: String, val domain: String, val path: String)

enum class FileGroup(val title: String, val suffixes: List<String>) {
    Any("All files", emptyList()),
    Plists("Plists", listOf(".plist")),
    Databases("SQLite", listOf(".db", ".sqlite", ".sqlite3", ".sqlitedb")),
    Documents("JSON", listOf(".json")),
    Text("Text", listOf(".txt", ".log", ".strings", ".csv", ".xml", ".md")),
}

fun DbCopy.findFiles(query: String, page: Int, group: FileGroup = FileGroup.Any): List<BackupFile> {
    val extra =
        if (group.suffixes.isEmpty()) ""
        else group.suffixes.joinToString(" OR ", " AND (", ")") { "relativePath LIKE ?" }
    val params = listOf(query, query) + group.suffixes.map { "%$it" }
    return db.rawQuery(
            "SELECT fileID,domain,relativePath FROM Files WHERE flags=1 AND (instr(lower(relativePath),lower(?))>0 OR instr(lower(domain),lower(?))>0)$extra ORDER BY domain,relativePath LIMIT 51 OFFSET ${page*50}",
            params.toTypedArray(),
        )
        .use { c ->
            buildList {
                while (c.moveToNext()) add(
                    BackupFile(c.getString(0), c.getString(1), c.getString(2))
                )
            }
        }
}

suspend fun snapshotLabel(dir: File): String =
    withContext(Dispatchers.IO) {
        val status = File(dir, "Status.plist")
        val kind =
            runCatching {
                    val fields =
                        properties(plistConvert(status.readBytes(), false).decodeToString(), true)
                    when (fields.firstOrNull { it.key == "IsFullBackup" }?.value) {
                        "true" -> "Full snapshot"
                        "false" -> "Incremental snapshot"
                        else -> "Saved snapshot"
                    }
                }
                .getOrDefault("Saved snapshot")
        val count =
            runCatching {
                    DbCopy.readIndex(File(dir, "Manifest.db")).use {
                        android.database.DatabaseUtils.longForQuery(
                            it.db,
                            "SELECT COUNT(*) FROM Files WHERE flags=1",
                            null,
                        )
                    }
                }
                .getOrNull()
        kind + (count?.let { " · %,d files".format(it) } ?: "")
    }

class BackupTree(val t: Tools, val tree: Uri) {
    private val root = Docs.getTreeDocumentId(tree)

    private fun child(parent: String, name: String): String {
        val uri = Docs.buildChildDocumentsUriUsingTree(tree, parent)
        t.contentResolver
            .query(
                uri,
                arrayOf(Docs.Document.COLUMN_DISPLAY_NAME, Docs.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null,
            )
            ?.use { c -> while (c.moveToNext()) if (c.getString(0) == name) return c.getString(1) }
        error("Missing $name")
    }

    fun read(hash: String? = null): File {
        val id =
            if (hash == null) child(root, "Manifest.db")
            else {
                require(hash.matches(Regex("[a-fA-F0-9]{40}")))
                child(child(root, hash.take(2)), hash)
            }
        val out = t.scratch()
        t.contentResolver.openInputStream(Docs.buildDocumentUriUsingTree(tree, id))!!.use { input ->
            out.outputStream().use { input.copyTo(it) }
        }
        return out
    }
}

@Composable
fun Backups(t: Tools) {
    var root by remember { mutableStateOf<Uri?>(null) }
    val choose = rememberLauncherForActivityResult(OpenDocumentTree()) { if (it != null) root = it }
    val state by t.state.collectAsState()
    val local = state.workspace
    var skip by remember { mutableStateOf(true) }
    var keep by remember { mutableStateOf(false) }
    var confirm by remember(local, state.uid) { mutableStateOf(false) }
    var remove by remember(local) { mutableStateOf(false) }
    val cached = local != null && local.parentFile?.parentFile?.parentFile == t.savedBackups
    val canStart = state.uid != null && !state.busy && state.task.isEmpty()
    if (local != null) LaunchedEffect(local) { root = null }
    if (remove)
        Confirm(
            "Delete cached files?",
            "This removes the local copy. The next backup will start from scratch.",
            "Delete",
            { remove = false },
        ) {
            t.clearWorkspace()
        }
    if (confirm)
        Confirm(
            if (cached) "Update this cache?"
            else if (keep) "Keep a full copy on Android?" else "Read backup data?",
            when {
                cached ->
                    "iOS can reuse the previous backup or request a full transfer. An interrupted update can invalidate and remove this cache."
                keep ->
                    "This stores unencrypted private app data and media inside iDevTools until you delete it. The first download may be large."
                else ->
                    "iOS may send a full backup including private data. Filtering saves Android storage after transfer."
            },
            if (cached) "Update" else "Start",
            { confirm = false },
        ) {
            confirm = false
            root = null
            t.collectBackup(skip && !keep && !cached, keep || cached, local)
        }
    if (state.task == "backup") {
        TransferCard(state.backupStatus, state.meter) { t.stop() }
        return
    }
    key(root, local) {
        var selected by remember { mutableStateOf<BackupFile?>(null) }
        var db by remember { mutableStateOf<DbCopy?>(null) }

        var payload by remember(selected) { mutableStateOf<File?>(null) }
        var notice by remember { mutableStateOf("") }
        val tree = remember { root?.let { BackupTree(t, it) } }
        LaunchedEffect(tree) {
            if (tree != null || local != null)
                try {
                    notice = "Opening index…"
                    db =
                        withContext(Dispatchers.IO) {
                            val index =
                                if (local != null) File(local, "Manifest.db") else tree!!.read()
                            try {
                                if (local != null) DbCopy.readIndex(index)
                                else DbCopy(t.scratchDir(), index)
                            } finally {
                                if (local == null) index.delete()
                            }
                        }
                    notice = ""
                } catch (e: Exception) {
                    notice = "Select an unencrypted backup folder containing Manifest.db."
                }
        }
        DisposableEffect(tree) { onDispose { db?.close() } }
        LaunchedEffect(db, state.uid) {
            if (db != null && state.uid != null && "apps" !in state.reports && state.task.isEmpty())
                t.refreshPanel(4)
        }
        val file = selected
        if (file == null) {
            if (state.backupStatus.isNotEmpty()) Text(state.backupStatus, color = Mint)
            if (local == null) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (root == null) {
                        val saved = remember {
                            t.savedBackups
                                .listFiles()
                                .orEmpty()
                                .mapNotNull { it.cachedDevice() }
                                .sortedByDescending { File(it, "Manifest.db").lastModified() }
                        }
                        if (saved.isNotEmpty())
                            Text(
                                "On this Android device",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        for (dir in saved) {
                            val label by produceState("", dir) { value = snapshotLabel(dir) }
                            ListItem(
                                headlineContent = {
                                    Text(
                                        state.saved[dir.name] ?: "iPhone · " + dir.name.takeLast(6)
                                    )
                                },
                                supportingContent = {
                                    Column {
                                        if (label.isNotBlank()) Text(label, color = Mint)
                                        Text(
                                            java.text.DateFormat.getDateTimeInstance()
                                                .format(
                                                    java.util.Date(
                                                        File(dir.parentFile!!.parentFile!!, "ready")
                                                            .lastModified()
                                                    )
                                                )
                                        )
                                    }
                                },
                                leadingContent = { BadgeIcon(Icons.Rounded.Storage, Mint) },
                                trailingContent = { Icon(Icons.Rounded.ChevronRight, null) },
                                modifier = Modifier.clickable { t.openCache(dir) },
                            )
                        }
                        Text("Read app data", style = MaterialTheme.typography.headlineSmall)
                        val existing = saved.any { it.name == state.uid }
                        if (existing) Text("Open the saved copy above to update it.", color = Mint)
                        if (!existing) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Keep for incremental updates", Modifier.weight(1f))
                                Switch(keep, { keep = it })
                            }
                        }
                        if (!keep || existing) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Skip media and camera roll", Modifier.weight(1f))
                                Switch(skip, { skip = it })
                            }
                        }
                        Text(
                            if (keep && !existing)
                                "Full cache including media · " +
                                    bytes(t.noBackupFilesDir.usableSpace) +
                                    " free"
                            else
                                "Temporary workspace · Filtering saves storage, not transfer time.",
                            color = Muted,
                        )
                        Button(
                            {
                                if (existing) keep = false
                                confirm = true
                            },
                            Modifier.fillMaxWidth(),
                            enabled = canStart,
                        ) {
                            Text(if (keep && !existing) "Create cache" else "Read from iPhone")
                        }
                    }
                    Row {
                        TextButton({ choose.launch(null) }) {
                            Text(if (root == null) "Open existing backup" else "Change folder")
                        }
                        if (root != null) TextButton({ root = null }) { Text("Close") }
                    }
                }
            } else if (cached) {
                var inspecting by remember { mutableStateOf(false) }
                if (inspecting) CacheCheck(local) { inspecting = false }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        { confirm = true },
                        enabled = canStart && state.uid == local.name,
                    ) {
                        Text("Update cache")
                    }
                    TextButton({ t.clearWorkspace(false) }) { Text("Close") }
                    Spacer(Modifier.width(8.dp))
                    IconButton({ inspecting = true }) {
                        Icon(Icons.Rounded.FactCheck, "Check cache")
                    }
                    IconButton({ remove = true }) {
                        Icon(Icons.Rounded.DeleteOutline, "Delete cache")
                    }
                }
                if (local.name != state.uid)
                    Text("Offline copy · Connect the matching iPhone to update.", color = Muted)
            } else TextButton({ t.clearWorkspace() }) { Text("Clear temporary files") }
            if (notice != "") Text(notice)
        }
        db?.let {
            Library(it, state.reports["apps"] as? org.json.JSONArray, file == null) { entry ->
                selected = entry
            }
        }
        if (file != null) {
            val guarded = LocalDocumentGuard.current
            val leave: () -> Unit = {
                guarded {
                    selected = null
                    notice = ""
                }
            }
            BackHandler(onBack = leave)
            LaunchedEffect(file) {
                try {
                    payload =
                        withContext(Dispatchers.IO) {
                            local?.backupEntry(file.hash)?.also { check(it.isFile) }
                                ?: tree!!.read(file.hash)
                        }
                } catch (e: Exception) {
                    notice = "Cannot read the selected file."
                }
            }
            TextButton(leave) {
                Text(
                    "‹  " + file.path.substringBeforeLast('/', file.domain).substringAfterLast('/')
                )
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(file.path.substringAfterLast('/'), style = MaterialTheme.typography.titleLarge)
                Text(
                    file.domain + " / " + file.path,
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (notice != "") Text(notice)
                if (payload == null && notice.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                payload?.let { data ->
                    DisposableEffect(data) { onDispose { if (local == null) data.delete() } }
                    FileFacts(db, file, data)
                    DocumentEditor(t, file.path, data, false, file.domain, local?.name)
                    val scope = rememberCoroutineScope()
                    val save =
                        rememberLauncherForActivityResult(
                            CreateDocument("application/octet-stream")
                        ) { uri ->
                            if (uri != null)
                                scope.launch {
                                    runCatching {
                                            withContext(Dispatchers.IO) {
                                                t.contentResolver.openOutputStream(uri)!!.use { out
                                                    ->
                                                    data.inputStream().use { it.copyTo(out) }
                                                }
                                            }
                                        }
                                        .onFailure { notice = "Export failed" }
                                }
                        }
                    TextButton({ save.launch(file.path.substringAfterLast('/')) }) {
                        Text("Export original")
                    }
                }
            }
        }
    }
}

@Composable
fun TransferCard(status: String, meter: BackupMeter?, stop: () -> Unit) {
    var sample by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var speed by remember { mutableStateOf("") }
    LaunchedEffect(meter?.done) {
        val t = android.os.SystemClock.elapsedRealtime()
        if (meter != null) {
            sample?.let { (stamp, n) ->
                if (t > stamp && meter.done > n)
                    speed = bytes(((meter.done - n) * 1000.0 / (t - stamp)).toLong()) + "/s"
            }
            sample = t to meter.done
        }
    }
    Surface(shape = RoundedCornerShape(24.dp), color = Panel) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BadgeIcon(Icons.Rounded.PhoneIphone, Mint)
                Text(status, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                meter?.fraction?.let {
                    Text(
                        "${(it*100).toInt()}%",
                        color = Mint,
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
            if (meter?.fraction != null)
                LinearProgressIndicator(
                    progress = { meter.fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = Mint,
                )
            else LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint)
            if (meter != null)
                Text(
                    bytes(meter.done) +
                        if (meter.estimate > 0) " of about " + bytes(meter.estimate)
                        else " transferred",
                    color = Muted,
                )
            else if (status.startsWith("iPhone"))
                Text(
                    "Keep the iPhone unlocked and approve any prompts. The first files can take a few minutes.",
                    color = Muted,
                )
            if (meter?.fraction == .99f) Text("Finishing the snapshot on iPhone…", color = Muted)
            else if (meter != null && speed.isNotEmpty()) Text(speed, color = Mint)
            TextButton(stop, enabled = !status.startsWith("Stopping")) { Text("Stop transfer") }
        }
    }
}
