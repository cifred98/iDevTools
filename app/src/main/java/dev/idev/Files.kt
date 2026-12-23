package dev.idev

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.saveable.rememberSaveable
import android.provider.OpenableColumns
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import org.json.JSONObject

fun parentPath(path: String) = path.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" }

fun childPath(dir: String, name: String) = dir.trimEnd('/') + "/" + name

// Keep the editor mounted during a transport drop. Only the original device
// may regain write access, and folder listings must be fetched again.
internal fun State.retainOpenFile(nextUid: String?): State {
    val metadata = reports["browse"]
    return if (file != null && fileOwner != null && metadata != null &&
        (nextUid == null || nextUid == fileOwner)
    ) copy(reports = mapOf("browse" to metadata))
    else copy(reports = emptyMap(), file = null, fileOwner = null)
}

@Composable
fun Files(t: Tools, s: State) {
    val guarded = LocalDocumentGuard.current
    var backup by rememberSaveable { mutableStateOf(s.workspace != null || s.task == "backup") }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilterChip(!backup, { guarded { backup = false } }, { Text("On iPhone") })
        FilterChip(backup, { guarded { backup = true } }, { Text("Backups") })
    }
    if (backup) {
        Backups(t)
        return
    }
    key(s.fileOwner ?: s.uid) { DeviceFiles(t, s) }
}

@Composable
private fun DeviceFiles(t: Tools, s: State) {
    val guarded = LocalDocumentGuard.current
    val folder = s.reports["browse"] as? JSONObject
    val path = folder?.optString("path") ?: "/"
    val isFile = folder?.has("size") == true
    val dir = if (isFile) parentPath(path) else path
    fun open(p: String) {
        if (!s.busy) guarded {
            if (t.state.value.uid != null) t.command("browse", p)
            else {
                t.clearResult()
                t.state.update { it.copy(reports = it.reports - "browse") }
            }
        }
    }
    var preparing by remember { mutableStateOf(false) }
    var picked by remember(dir) { mutableStateOf<android.net.Uri?>(null) }
    var suggested by remember(dir) { mutableStateOf("") }
    var destination by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val upload = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        val requestedDir = destination
        destination = ""
        if (uri != null) {
            fun matchesDestination(state: State): Boolean {
                val listing = state.reports["browse"] as? JSONObject ?: return false
                return state.uid == s.uid && !state.busy &&
                    listing.optString("path", "/") == requestedDir &&
                    listing.optJSONArray("entries") != null
            }
            if (!matchesDestination(t.state.value)) {
                t.message("Unable to upload: the destination folder changed. Select the file again.")
            } else scope.launch {
                val displayName = withContext(Dispatchers.IO) {
                    runCatching {
                        t.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) it.getString(0) else null }
                    }.getOrNull() ?: "upload.bin"
                }
                if (matchesDestination(t.state.value)) {
                    suggested = displayName
                    picked = uri
                } else {
                    t.message("Unable to upload: the destination folder changed. Select the file again.")
                }
            }
        }
    }
    picked?.let { uri ->
        BrowserPrompt("push", dir, suggested, folder.browserNames(), !s.busy, { picked = null }) { name ->
            picked = null
            preparing = true
            scope.launch {
                var tmp: java.io.File? = null
                try {
                    val file = t.scratch()
                    tmp = file
                    withContext(Dispatchers.IO) {
                        requireNotNull(t.contentResolver.openInputStream(uri)).use { input ->
                            file.outputStream().use { input.copyTo(it) }
                        }
                    }
                    val current = t.state.value
                    if (current.uid == s.uid && !current.busy && current.reports["browse"] === folder) {
                        t.browserAction("push", dir, "", name, file)
                        tmp = null
                    } else t.message("Folder changed. Select the file again.")
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    t.message("Cannot read selected file.")
                } finally {
                    tmp?.delete()
                    preparing = false
                }
            }
        }
    }
    if (picked != null) return
    if (preparing) LinearProgressIndicator(Modifier.fillMaxWidth())
    BrowserPane(
        folder, s.busy || preparing, s.uid != null, ::open,
        { destination = dir; upload.launch(arrayOf("*/*")) },
        { op, target, source, name -> t.browserAction(op, target, source, name) },
        t.prefs.getBoolean("grid", false),
        { t.prefs.edit().putBoolean("grid", it).apply() },
        inspect = t::visibleKinds,
    )
    if (!isFile || folder == null) return
    BackHandler { open(dir) }
    if (s.uid == null) {
        Text("Offline · Export a copy or reconnect to save to iPhone.", color = Muted)
        TextButton({ open(dir) }) { Text("Close file") }
    } else BrowserCrumbs(dir, ::open)
    var exportPath by rememberSaveable { mutableStateOf<String?>(null) }
    var exportFile by rememberSaveable { mutableStateOf<String?>(null) }
    val save =
        rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
            val requestedPath = exportPath
            val requestedFile = exportFile
            exportPath = null
            exportFile = null
            if (uri != null) {
                val current = t.state.value
                val data = current.file
                val currentPath = (current.reports["browse"] as? JSONObject)?.optString("path")
                if (requestedPath == null || requestedFile == null || current.uid != s.uid ||
                    requestedPath != currentPath || data?.absolutePath != requestedFile
                ) {
                    t.message("Unable to export: the file changed while choosing a destination. Export it again.")
                } else {
                    t.scope.launch(Dispatchers.IO) {
                        runCatching {
                            requireNotNull(data).inputStream().use { input ->
                                requireNotNull(t.contentResolver.openOutputStream(uri)).use { out ->
                                    input.copyTo(out)
                                }
                            }
                        }
                            .onSuccess { t.message("File exported") }
                            .onFailure { t.message("Export failed") }
                    }
                }
            }
        }
    LaunchedEffect(path, s.busy) {
        if (isFile && s.uid != null && !s.busy && s.file == null && !s.status.startsWith("Unable"))
            t.command("pull", path)
    }
    key(path) {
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
                Button({
                    exportPath = path
                    exportFile = payload.absolutePath
                    save.launch(path.substringAfterLast('/'))
                }, enabled = !s.busy && exportFile == null) {
                    Icon(Icons.Rounded.Download, null)
                    Text("Export saved file")
                }
            } else if (!s.busy && s.status.startsWith("Unable"))
                Action("Load file") { t.command("pull", path) }
            Detail("Size", bytes(folder.optLong("size")))
            Detail("Modified", folder.opt("modified"))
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
