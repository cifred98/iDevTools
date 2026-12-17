package dev.idev

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

@Composable
fun BrowserCrumbs(dir: String, open: (String) -> Unit) {
    val crumbs = rememberScrollState()
    LaunchedEffect(dir, crumbs.maxValue) { crumbs.scrollTo(crumbs.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(crumbs), verticalAlignment = Alignment.CenterVertically) {
        TextButton({ open("/") }) {
            Icon(Icons.Rounded.PhoneIphone, null)
            Text("iPhone")
        }
        val parts = dir.split('/').filter { it.isNotEmpty() }
        parts.forEachIndexed { i, name ->
            Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
            Crumb(name, i == parts.lastIndex) { open("/" + parts.take(i + 1).joinToString("/")) }
        }
    }
}

internal fun JSONObject?.browserNames(): List<String> {
    val array = this?.optJSONArray("entries") ?: return emptyList()
    return List(array.length()) { array.optString(it) }
}

@Composable
fun BrowserPrompt(
    operation: String, dir: String, initial: String, names: List<String>,
    enabled: Boolean, dismiss: () -> Unit, confirm: (String) -> Unit,
) {
    val delete = operation == "delete"
    var name by rememberSaveable(operation, initial) { mutableStateOf(initial) }
    val error = remember(name, names) { browserNameError(name, names) }
    val title = when (operation) {
        "mkdir" -> "New folder"
        "create" -> "New file"
        "rename" -> "Rename"
        "push" -> "Upload"
        else -> "Delete permanently?"
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (delete || operation == "rename") childPath(dir, initial) else dir)
                if (delete) Text("This cannot be undone. Only files and empty folders can be deleted.")
                else OutlinedTextField(
                    name, { name = it }, Modifier.testTag("browser.name"),
                    singleLine = true, label = { Text("Name") },
                    isError = error != null && name.isNotEmpty() && name != initial,
                    supportingText = {
                        if (error != null && name.isNotEmpty() && (operation != "rename" || name != initial))
                            Text(error)
                        else if (operation == "create") Text("Include the extension, e.g. notes.txt")
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                { confirm(if (delete) "" else name) }, Modifier.testTag("browser.confirm"),
                enabled = enabled && (delete || error == null)
            ) {
                if (delete) Text("Delete", color = MaterialTheme.colorScheme.error)
                else Text(if (operation in listOf("mkdir", "create")) "Create" else title)
            }
        },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } },
    )
}

@Composable
fun BrowserPane(
    folder: JSONObject?, busy: Boolean, connected: Boolean,
    open: (String) -> Unit, upload: () -> Unit,
    action: (String, String, String, String) -> Unit,
    initialGrid: Boolean = false, setGrid: (Boolean) -> Unit = {},
    inspect: (suspend (String, List<String>) -> Map<String, Boolean>)? = null,
) {
    var grid by rememberSaveable { mutableStateOf(initialGrid) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var moving by rememberSaveable { mutableStateOf("") }
    val history = remember { mutableMapOf<String, LazyGridState>() }
    // AFC returns names, not types. Resolve visible entries lazily without blocking the list.
    val knownFolders = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(folder) {
        folder?.let {
            val current = it.optString("path")
            if (it.has("size")) knownFolders.remove(current)
            else if (it.has("entries")) knownFolders[current] = true
        }
    }
    val queries = remember { mutableStateMapOf<String, String>() }
    val filters = remember { mutableStateMapOf<String, Boolean>() }
    if (folder?.has("size") == true) return
    val dir = folder?.optString("path", "/") ?: "/"
    val names = remember(folder) { folder.browserNames() }
    val ready = connected && !busy && folder?.optJSONArray("entries") != null
    val query = queries[dir].orEmpty()
    val mediaOnly = filters[dir] == true
    val entries = remember(names, sort, query, mediaOnly) { browserEntries(names, query, sort, mediaOnly) }
    val scroll = remember(dir) { history.getOrPut(dir) { LazyGridState() } }
    LaunchedEffect(folder, ready, scroll) {
        if (ready && inspect != null) {
            val inspected = mutableSetOf<String>()
            snapshotFlow { scroll.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } }
                .collectLatest { visible ->
                    delay(240)
                    for (batch in visible.filterNot(inspected::contains).chunked(24)) {
                        try {
                            inspect(dir, batch).forEach { (name, isDir) ->
                                knownFolders[childPath(dir, name)] = isDir
                            }
                            inspected.addAll(batch)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            // Individual entries remain browsable even if metadata is unavailable.
                            break
                        }
                    }
                }
        }
    }
    var menu by remember(dir) { mutableStateOf("") }
    var selected by remember(dir) { mutableStateOf("") }
    var operation by remember(dir) { mutableStateOf("") }
    fun clear() { queries.remove(dir); filters.remove(dir) }
    BackHandler(busy || query.isNotEmpty() || mediaOnly || dir != "/" || moving.isNotEmpty()) {
        when {
            busy -> Unit
            query.isNotEmpty() || mediaOnly -> clear()
            dir != "/" -> open(parentPath(dir))
            else -> moving = ""
        }
    }
    if (connected) BrowserCrumbs(dir) { if (!busy) open(it) }
    if (folder?.optJSONArray("entries") == null) {
        Text(when {
            !connected -> "Connect an iPhone to browse files."
            busy -> "Opening media folder…"
            else -> "Could not open this folder."
        }, color = Muted)
        if (connected && !busy) TextButton({ open(dir) }) { Text("Retry") }
        return
    }
    if (moving.isNotEmpty()) {
        val leaf = moving.substringAfterLast('/')
        val collision = browserNameError(leaf, names)
        val same = parentPath(moving) == dir
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(leaf, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (same) "Choose another folder" else collision ?: "Ready to move",
                    style = MaterialTheme.typography.bodySmall, color = Muted)
            }
            TextButton({
                knownFolders.remove(moving)
                action("rename", dir, moving, leaf)
                moving = ""
                clear()
            }, enabled = ready && !same && collision == null && dir != moving && !dir.startsWith(moving + "/")) {
                Text("Move here")
            }
            IconButton({ moving = "" }) { Icon(Icons.Rounded.Close, "Cancel move") }
        }
    }
    OutlinedTextField(
        query, { queries[dir] = it }, Modifier.fillMaxWidth().testTag("browser.search"),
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
        Text("${entries.size} items", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted)
        IconToggleButton(mediaOnly, { filters[dir] = it }) {
            Icon(Icons.Rounded.PermMedia, "Media only")
        }
        Box {
            IconButton({ menu = "sort" }) { Icon(Icons.Rounded.Sort, "Sort files") }
            DropdownMenu(menu == "sort", { menu = "" }) {
                listOf("Name · A to Z", "Name · Z to A", "File type").forEachIndexed { i, label ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        leadingIcon = { if (i == sort) Icon(Icons.Rounded.Check, null) },
                        onClick = { sort = i; menu = "" },
                    )
                }
            }
        }
        IconButton({ grid = !grid; setGrid(grid) }) {
            Icon(if (grid) Icons.Rounded.ViewList else Icons.Rounded.GridView, "Switch layout")
        }
        IconButton({ open(dir) }, enabled = ready) { Icon(Icons.Rounded.Refresh, "Refresh folder") }
        Box {
            FilledIconButton({ menu = "add" }, Modifier.testTag("browser.add"), enabled = ready) {
                Icon(Icons.Rounded.Add, "Add to folder")
            }
            DropdownMenu(menu == "add", { menu = "" }) {
                DropdownMenuItem({ Text("New folder") }, { menu = ""; selected = ""; operation = "mkdir" })
                DropdownMenuItem({ Text("New file") }, { menu = ""; selected = ""; operation = "create" })
                DropdownMenuItem({ Text("Upload here") }, { menu = ""; upload() })
            }
        }
    }
    if (operation.isNotEmpty()) BrowserPrompt(operation, dir, selected, names,
        ready && (selected.isEmpty() || selected in names), { operation = "" }) { name ->
        val source = if (selected.isEmpty()) "" else childPath(dir, selected)
        if (source.isNotEmpty()) knownFolders.remove(source)
        action(operation, dir, source, name)
        operation = ""
        clear()
    }
    if (entries.isEmpty()) {
        val filtered = query.isNotEmpty() || mediaOnly
        Text(if (filtered) "No matching items" else "Empty folder", color = Muted)
        if (filtered) TextButton({ clear() }) { Text("Clear filters") }
    }
    LazyVerticalGrid(
        if (grid) GridCells.Adaptive(124.dp) else GridCells.Fixed(1),
        Modifier.fillMaxSize(), state = scroll,
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        items(entries, key = { it }) { name ->
            val path = childPath(dir, name)
            val style = fileStyle(name, knownFolders[path] == true)
            val item = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(if (path == moving) Mint.copy(alpha = .14f) else androidx.compose.ui.graphics.Color.Transparent)
                .clickable(enabled = ready && path != moving) { open(path) }
                .testTag("browser.item.$name").padding(start = 8.dp, top = 6.dp, bottom = 6.dp)
            val actions: @Composable () -> Unit = {
                Box {
                    IconButton({ selected = name; menu = "item" }, Modifier.testTag("browser.actions.$name"),
                        enabled = ready && moving.isEmpty()) {
                        Icon(Icons.Rounded.MoreVert, "Actions for $name")
                    }
                    DropdownMenu(menu == "item" && selected == name, { menu = "" }) {
                        DropdownMenuItem({ Text("Rename") }, { menu = ""; operation = "rename" })
                        DropdownMenuItem({ Text("Move") }, { menu = ""; moving = path; clear() })
                        DropdownMenuItem({ Text("Delete", color = MaterialTheme.colorScheme.error) },
                            { menu = ""; operation = "delete" })
                    }
                }
            }
            if (grid) Column(item, horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(style.icon, null, tint = style.tone, modifier = Modifier.size(40.dp))
                    actions()
                }
                Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            } else Row(item, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BadgeIcon(style.icon, style.tone)
                Column(Modifier.weight(1f)) {
                    Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (knownFolders[path] == true || name.contains('.')) Text(style.label, style = MaterialTheme.typography.bodySmall, color = Muted)
                }
                actions()
            }
        }
    }
}
