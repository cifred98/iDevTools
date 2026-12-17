package dev.idev

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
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
    if (operation == "delete") {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("Delete permanently?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(childPath(dir, initial))
                    Text("This cannot be undone. Only files and empty folders can be deleted.")
                }
            },
            confirmButton = {
                TextButton({ confirm("") }, Modifier.testTag("browser.confirm"), enabled = enabled) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(dismiss) { Text("Cancel") } },
        )
        return
    }

    // Keep input in the activity window: popup dismissal must not steal keyboard focus.
    BackHandler(onBack = dismiss)
    var name by rememberSaveable(operation, initial) { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    val error = remember(name, names) { browserNameError(name, names) }
    val canSubmit = enabled && error == null
    val showError = name.isNotEmpty() && error != null && (operation != "rename" || name != initial)
    val title = when (operation) {
        "mkdir" -> "New folder"
        "create" -> "New file"
        "rename" -> "Rename"
        else -> "Upload"
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(if (operation == "rename") childPath(dir, initial) else dir,
            color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        OutlinedTextField(
            name, { name = it }, Modifier.fillMaxWidth().focusRequester(focus).testTag("browser.name"),
            singleLine = true, label = { Text("Name") }, isError = showError,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { if (canSubmit) confirm(name) }),
            supportingText = {
                if (showError) Text(error.orEmpty())
                else if (operation == "create") Text("Include the extension, e.g. notes.txt")
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(dismiss) { Text("Cancel") }
            Button({ confirm(name) }, Modifier.testTag("browser.confirm"), enabled = canSubmit) {
                Text(if (operation in listOf("mkdir", "create")) "Create" else title)
            }
        }
    }
    LaunchedEffect(focus) { focus.requestFocus() }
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
    val listing = remember(names, sort) { BrowserListing(names, sort) }
    val entries = remember(listing, query, mediaOnly) { listing.matching(query, mediaOnly) }
    val searchFocus = LocalFocusManager.current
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
    if (operation.isNotEmpty()) BrowserPrompt(operation, dir, selected, names,
        ready && (selected.isEmpty() || selected in names), { operation = "" }) { name ->
        val source = if (selected.isEmpty()) "" else childPath(dir, selected)
        if (source.isNotEmpty()) knownFolders.remove(source)
        // Preserve the filtered view while this request is pending and if it fails.
        action(operation, dir, source, name)
        operation = ""
    }
    if (operation.isNotEmpty() && operation != "delete") return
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
        label = { Text("Search this folder") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onSearch = { searchFocus.clearFocus() }),
        shape = RoundedCornerShape(18.dp),
        trailingIcon = {
            if (query.isNotEmpty())
                IconButton({ queries.remove(dir) }) { Icon(Icons.Rounded.Close, "Clear search text") }
        },
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (entries.size == 1) "1 item" else "${entries.size} items",
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = Muted,
        )
        IconToggleButton(mediaOnly, { filters[dir] = it }) {
            Icon(Icons.Rounded.PermMedia, "Media only")
        }
        Box {
            val sortLabels = listOf("Name · A to Z", "Name · Z to A", "File type")
            IconButton(
                { menu = "sort" },
                Modifier.semantics { stateDescription = sortLabels[sort] },
            ) { Icon(Icons.Rounded.Sort, "Sort files") }
            DropdownMenu(menu == "sort", { menu = "" }) {
                sortLabels.forEachIndexed { i, label ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        modifier = Modifier.semantics { this.selected = i == sort },
                        leadingIcon = { if (i == sort) Icon(Icons.Rounded.Check, null) },
                        onClick = { sort = i; menu = "" },
                    )
                }
            }
        }
        IconButton({ grid = !grid; setGrid(grid) }) {
            Icon(if (grid) Icons.Rounded.ViewList else Icons.Rounded.GridView, if (grid) "Switch to list view" else "Switch to grid view")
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
    if (entries.isEmpty()) {
        val hasFiles = listing.matching("", false).isNotEmpty()
        val title = when {
            busy -> "Updating folder…"
            !hasFiles -> "This folder is empty"
            query.isNotEmpty() -> "No matching items"
            else -> "No media in this folder"
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium)
            if (!busy) {
                val hint = when {
                    !hasFiles -> "Create a file here, or tap + to upload one."
                    query.isNotEmpty() && mediaOnly -> "Try another name, or clear the search and media filter."
                    query.isNotEmpty() -> "Try another name, or clear the search to see every item."
                    else -> "Turn off the media filter to see every item."
                }
                Text(hint, color = Muted)
                if (hasFiles) {
                    OutlinedButton({ clear() }, enabled = ready) {
                        Text(if (mediaOnly) "Clear filters" else "Clear search")
                    }
                } else if (moving.isEmpty()) {
                    FilledTonalButton(
                        { selected = ""; operation = "create" },
                        enabled = ready,
                    ) { Text("Create a file") }
                }
            }
        }
        return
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
                        DropdownMenuItem({ Text("Move") }, { menu = ""; moving = path })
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
