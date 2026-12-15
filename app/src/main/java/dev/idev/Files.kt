package dev.idev

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONObject

fun parentPath(path: String) = path.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" }

fun childPath(dir: String, name: String) = dir.trimEnd('/') + "/" + name

@Composable
fun Files(t: Tools, s: State) {
    var backup by remember { mutableStateOf(s.workspace != null || s.task == "backup") }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilterChip(!backup, { backup = false }, { Text("On iPhone") })
        FilterChip(backup, { backup = true }, { Text("Backups") })
    }
    if (backup) {
        Backups(t)
        return
    }
    val folder = s.reports["browse"] as? JSONObject
    val path = folder?.optString("path") ?: "/"
    val listing = folder?.optJSONArray("entries")
    val isFile = folder?.has("size") == true
    val dir = if (isFile) parentPath(path) else path
    fun open(p: String) {
        t.command("browse", p)
    }
    var grid by remember { mutableStateOf(t.prefs.getBoolean("grid", false)) }
    var reverse by remember { mutableStateOf(false) }
    var byType by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var onlyMedia by remember { mutableStateOf(false) }
    val history = remember { mutableStateMapOf<String, LazyGridState>() }
    val queries = remember { mutableStateMapOf<String, String>() }
    val query = queries[dir].orEmpty()
    BackHandler(path != "/") { open(parentPath(path)) }
    val upload =
        rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null)
                t.scope.launch {
                    runCatching {
                            withContext(Dispatchers.IO) {
                                val tmp = t.scratch()
                                t.contentResolver.openInputStream(uri)!!.use { input ->
                                    tmp.outputStream().use { input.copyTo(it) }
                                }
                                tmp.path
                            }
                        }
                        .onSuccess { if (t.state.value.uid == s.uid) t.command("push", dir, it) }
                        .onFailure { t.message("Cannot read selected file.") }
                }
        }
    val save =
        rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
            val data = s.file
            if (uri != null && data != null)
                t.scope.launch(Dispatchers.IO) {
                    runCatching {
                            t.contentResolver.openOutputStream(uri)!!.use { out ->
                                data.inputStream().use { it.copyTo(out) }
                            }
                        }
                        .onFailure { t.message("Save failed") }
                }
        }
    val crumbs = rememberScrollState()
    LaunchedEffect(dir, crumbs.maxValue) { crumbs.scrollTo(crumbs.maxValue) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(crumbs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton({ open("/") }) {
            Icon(Icons.Rounded.PhoneIphone, null)
            Text("iPhone")
        }
        val parts = dir.split('/').filter { it.isNotBlank() }
        parts.forEachIndexed { i, name ->
            Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
            Crumb(name, i == parts.lastIndex) { open("/" + parts.take(i + 1).joinToString("/")) }
        }
    }
    LaunchedEffect(path, s.busy) {
        if (isFile && s.uid != null && !s.busy && s.file == null && !s.status.startsWith("Unable"))
            t.command("pull", path)
    }
    if (isFile && folder != null) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(path.substringAfterLast('/'), style = MaterialTheme.typography.titleLarge)
            val payload = s.file
            if (payload != null) {
                if (media(path)) {
                    val image by
                        produceState<android.graphics.Bitmap?>(null, payload) {
                            value =
                                withContext(Dispatchers.Default) {
                                    val opts =
                                        BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeFile(payload.path, opts)
                                    opts.inJustDecodeBounds = false
                                    while (
                                        maxOf(opts.outWidth, opts.outHeight) /
                                            opts.inSampleSize.coerceAtLeast(1) > 1600
                                    ) opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
                                    BitmapFactory.decodeFile(payload.path, opts)
                                }
                        }
                    image?.let {
                        Image(
                            it.asImageBitmap(),
                            "Preview",
                            Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        )
                    }
                }
                DocumentEditor(t, path, payload, true)
                Button({ save.launch(path.substringAfterLast('/')) }) {
                    Icon(Icons.Rounded.Download, null)
                    Text("Export original")
                }
            } else if (!s.busy && s.status.startsWith("Unable"))
                Action("Load file") { t.command("pull", path) }
            Detail("Size", bytes(folder.optLong("size")))
            Detail("Modified", folder.opt("modified"))
        }
        return
    }
    val entries =
        remember(listing, query, reverse, onlyMedia, byType) {
            if (listing == null) emptyList()
            else
                (0 until listing.length())
                    .map { listing.getString(it) }
                    .filter {
                        it != "." &&
                            it != ".." &&
                            it.isNotBlank() &&
                            it.contains(query, true) &&
                            (!onlyMedia || media(it))
                    }
                    .sortedWith(
                        compareBy<String> { it.contains('.') }
                            .then(
                                compareBy<String> {
                                        if (byType) it.substringAfterLast('.', "").lowercase()
                                        else ""
                                    }
                                    .thenBy { it.lowercase() }
                                    .let { if (reverse) it.reversed() else it }
                            )
                    )
        }
    OutlinedTextField(
        query,
        { queries[dir] = it },
        Modifier.fillMaxWidth(),
        singleLine = true,
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        placeholder = { Text("Search this folder") },
        shape = RoundedCornerShape(18.dp),
        trailingIcon = {
            if (query.isNotEmpty())
                IconButton({ queries.remove(dir) }) { Icon(Icons.Rounded.Close, "Clear search") }
        },
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${entries.size} items", Modifier.weight(1f), color = Muted)
        IconToggleButton(onlyMedia, { onlyMedia = it }) {
            Icon(Icons.Rounded.PermMedia, "Media only")
        }
        Box {
            IconButton({ sortMenu = true }) { Icon(Icons.Rounded.Sort, "Sort files") }
            DropdownMenu(sortMenu, { sortMenu = false }) {
                listOf("Name · A to Z", "Name · Z to A", "File type").forEachIndexed { i, label ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        leadingIcon = {
                            if (i == if (byType) 2 else if (reverse) 1 else 0)
                                Icon(Icons.Rounded.Check, null)
                        },
                        onClick = {
                            reverse = i == 1
                            byType = i == 2
                            sortMenu = false
                        },
                    )
                }
            }
        }
        IconButton({
            grid = !grid
            t.prefs.edit().putBoolean("grid", grid).apply()
        }) {
            Icon(if (grid) Icons.Rounded.ViewList else Icons.Rounded.GridView, "Switch layout")
        }
        IconButton({ open(dir) }) { Icon(Icons.Rounded.Refresh, "Refresh folder") }
        IconButton({ upload.launch(arrayOf("*/*")) }, enabled = folder != null && !s.busy) {
            Icon(Icons.Rounded.Upload, "Upload here", tint = Mint)
        }
    }
    val scroll = remember(dir) { history.getOrPut(dir) { LazyGridState() } }
    if (entries.isEmpty())
        Text(
            when {
                listing == null ->
                    if (s.uid == null) "Connect an iPhone to browse files."
                    else "Opening media folder…"
                listing.length() <= 2 && query.isEmpty() && !onlyMedia -> "Empty folder"
                else -> "No matching items"
            },
            color = Muted,
        )
    LazyVerticalGrid(
        if (grid) GridCells.Adaptive(104.dp) else GridCells.Fixed(1),
        Modifier.fillMaxSize(),
        state = scroll,
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        items(entries, key = { it }) { name ->
            val style = fileStyle(name, !name.contains('.'))
            val item =
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { open(childPath(dir, name)) }
                    .padding(10.dp)
            if (grid)
                Column(item, horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(style.icon, null, tint = style.tone, modifier = Modifier.size(52.dp))
                    Text(
                        name,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                    )
                }
            else
                Row(
                    item,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    BadgeIcon(style.icon, style.tone)
                    Column(Modifier.weight(1f)) {
                        Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (name.contains('.'))
                            Text(
                                style.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = Muted,
                            )
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                }
        }
    }
}

data class FileStyle(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val tone: androidx.compose.ui.graphics.Color,
    val label: String,
)

fun fileStyle(name: String, folder: Boolean): FileStyle {
    val icons = Icons.Rounded
    val blue = androidx.compose.ui.graphics.Color(0xff9ec8ff)
    val violet = androidx.compose.ui.graphics.Color(0xffc7afff)
    val gold = androidx.compose.ui.graphics.Color(0xffffcc83)
    val ext = name.substringAfterLast('.', "").lowercase()
    return when {
        folder -> FileStyle(if (name == "DCIM") icons.CameraAlt else icons.Folder, blue, "Folder")
        ext in setOf("db", "sqlite", "sqlite3") ->
            FileStyle(icons.Storage, violet, "SQLite database")
        ext == "plist" -> FileStyle(icons.ListAlt, gold, "Property list")
        ext in setOf("json", "xml", "html", "gpx") ->
            FileStyle(icons.Code, Mint, ext.uppercase() + " document")
        ext in setOf("zip", "tar", "gz", "7z") -> FileStyle(icons.Archive, gold, "Archive")
        media(name) -> FileStyle(icons.PermMedia, violet, ext.uppercase() + " media")
        ext in setOf("txt", "log", "md", "csv") -> FileStyle(icons.Notes, Mint, "Text document")
        else ->
            FileStyle(
                icons.Description,
                Muted,
                if (ext.isEmpty()) "File" else ext.uppercase() + " file",
            )
    }
}

@Composable
fun Crumb(title: String, active: Boolean, open: () -> Unit) {
    Surface(
        onClick = open,
        shape = RoundedCornerShape(14.dp),
        color =
            if (active) Mint.copy(alpha = .14f) else androidx.compose.ui.graphics.Color.Transparent,
    ) {
        Text(
            title,
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            color = if (active) Mint else Muted,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}
