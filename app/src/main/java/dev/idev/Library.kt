package dev.idev

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONArray

data class Folder(val domain: String = "", val path: String = "") {
    val parent
        get() = if (path.isEmpty()) Folder() else Folder(domain, path.substringBeforeLast('/', ""))

    val prefix
        get() = if (path.isEmpty()) "" else "$path/"
}

data class Entry(val folder: Folder, val count: Int, val file: BackupFile? = null)

fun String.appId() = takeIf { startsWith("AppDomain-") }?.removePrefix("AppDomain-")

fun String.title(names: Map<String, String>): String {
    val id = appId()
    if (id != null) return names[id] ?: id.substringAfterLast('.')
    return removePrefix("AppDomainGroup-")
        .removePrefix("AppDomainPlugin-")
        .removeSuffix("Domain")
        .replace(Regex("([a-z])([A-Z])"), "$1 $2")
}

fun DbCopy.children(at: Folder): List<Entry> {
    if (at.domain.isEmpty())
        return db.rawQuery("SELECT domain,count(*) FROM Files WHERE flags=1 GROUP BY domain", null)
            .use { c ->
                buildList { while (c.moveToNext()) add(Entry(Folder(c.getString(0)), c.getInt(1))) }
            }
    val prefix = at.prefix
    return db.rawQuery(
            """WITH scoped AS (
        SELECT fileID,substr(relativePath,length(?)+1) AS tail FROM Files
        WHERE flags=1 AND domain=? AND substr(relativePath,1,length(?))=?
    ) SELECT CASE WHEN instr(tail,'/')>0 THEN substr(tail,1,instr(tail,'/')-1) ELSE tail END AS child,
    instr(tail,'/')>0 AS folder,count(*),min(fileID) FROM scoped WHERE tail!=''
    GROUP BY child,folder ORDER BY folder DESC,child COLLATE NOCASE""",
            arrayOf(prefix, at.domain, prefix, prefix),
        )
        .use { c ->
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(0)
                    if (name.isEmpty() || name == "." || name == "..") continue
                    val child = Folder(at.domain, prefix + name)
                    add(
                        Entry(
                            child,
                            c.getInt(2),
                            if (c.getInt(1) == 0) BackupFile(c.getString(3), at.domain, child.path)
                            else null,
                        )
                    )
                }
            }
        }
}

@Composable
fun Library(index: DbCopy, apps: JSONArray?, active: Boolean, open: (BackupFile) -> Unit) {
    var at by remember { mutableStateOf(Folder()) }
    val history = remember { mutableStateMapOf<Folder, LazyListState>() }
    val filters = remember { mutableStateMapOf<Folder, String>() }
    var paths by remember { mutableStateOf(false) }
    var group by remember { mutableStateOf<FileGroup?>(null) }
    val queryKey = if (at.domain.isEmpty() && paths) Folder("", "search") else at
    val query = filters[queryKey].orEmpty()
    var page by remember(query, group) { mutableIntStateOf(0) }
    val resultScroll = remember(query, group, page) { LazyListState() }
    if (!active) return
    val names =
        remember(apps) {
            buildMap {
                if (apps != null)
                    for (i in 0 until apps.length()) {
                        val app = apps.optJSONObject(i) ?: continue
                        val name = app.optString("name")
                        if (name.isNotBlank()) put(app.optString("id"), name)
                    }
            }
        }
    val top = at.domain.isEmpty()
    BackHandler(!top || query.isNotEmpty() || paths) {
        if (query.isNotEmpty()) filters.remove(queryKey)
        else if (top) {
            paths = false
            group = null
        } else at = at.parent
    }
    val crumbs = rememberScrollState()
    LaunchedEffect(at, crumbs.maxValue) { crumbs.scrollTo(crumbs.maxValue) }
    Row(Modifier.horizontalScroll(crumbs), verticalAlignment = Alignment.CenterVertically) {
        Crumb("Library", top) {
            at = Folder()
            paths = false
            group = null
        }
        if (!top) {
            Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
            Crumb(at.domain.title(names), at.path.isEmpty()) { at = Folder(at.domain) }
            val parts = at.path.split('/').filter { it.isNotBlank() }
            parts.forEachIndexed { i, p ->
                Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                Crumb(p, i == parts.lastIndex) {
                    at = Folder(at.domain, parts.take(i + 1).joinToString("/"))
                }
            }
        }
    }
    PanelSearch(
        query,
        if (paths) "Search file paths"
        else if (top) "Find app or domain" else "Search this folder",
    ) {
        if (it.isEmpty()) filters.remove(queryKey) else filters[queryKey] = it
    }
    if (top) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                !paths,
                {
                    paths = false
                    group = null
                },
                { Text("Apps & domains") },
            )
            FileGroup.entries.forEach { item ->
                FilterChip(
                    group == item,
                    {
                        if (!paths) filters[Folder("", "search")] = query
                        group = item
                        paths = true
                    },
                    { Text(item.title) },
                )
            }
        }
        if (paths) {
            val matches by
                produceState<Result<List<BackupFile>>?>(null, index, query, page, group) {
                    value = null
                    delay(180)
                    value =
                        try {
                            Result.success(withContext(Dispatchers.IO) {
                                index.findFiles(query, page, group ?: FileGroup.Any)
                            })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                }
            val results = matches?.getOrNull().orEmpty()
            when {
                matches == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                matches?.isFailure == true -> Text("Could not search this backup index.")
                results.isEmpty() -> Text("No files match this search and category.", color = Muted)
                else -> Text("Page ${page + 1} · ${minOf(results.size, 50)} files", color = Muted)
            }
            if (page > 0 || results.size > 50)
                Row {
                    TextButton({ page-- }, enabled = page > 0) { Text("Previous") }
                    TextButton({ page++ }, enabled = results.size > 50) { Text("Next 50") }
                }
            LazyColumn(state = resultScroll) {
                items(results.take(50)) { f ->
                    Column(
                        Modifier.fillMaxWidth().clickable { open(f) }.padding(vertical = 10.dp)
                    ) {
                        Text(f.path.substringAfterLast('/'), fontWeight = FontWeight.Bold)
                        Text(
                            f.domain.title(names) + " / " + f.path,
                            color = Muted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            return
        }
    }
    key(index, at) {
        var items by remember { mutableStateOf<List<Entry>?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(index, at) {
            try {
                items = withContext(Dispatchers.IO) { index.children(at) }
            } catch (e: Exception) {
                failed = true
            }
        }
        val list = items
        if (failed) Text("This backup index could not be read.")
        if (!failed && list == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (list != null) {
            val visible =
                remember(list, names, query) {
                    val matches =
                        list.filter {
                            if (top)
                                it.folder.domain.title(names).contains(query, true) ||
                                    it.folder.domain.contains(query, true)
                            else it.folder.path.substringAfterLast('/').contains(query, true)
                        }
                    if (top)
                        matches.sortedWith(
                            compareBy<Entry> { it.folder.domain.appId() == null }
                                .thenBy { it.folder.domain.title(names).lowercase() }
                        )
                    else matches
                }
            if (visible.isEmpty()) Text("No matching items", Modifier.padding(16.dp), color = Muted)
            val scroll = remember(query) {
                if (query.isEmpty()) history.getOrPut(at) { LazyListState() } else LazyListState()
            }
            LazyColumn(state = scroll, contentPadding = PaddingValues(bottom = 32.dp)) {
                itemsIndexed(visible) { i, item ->
                    val f = item.folder
                    val title = if (top) f.domain.title(names) else f.path.substringAfterLast('/')
                    val app = top && f.domain.appId() != null
                    if (top && (i == 0 || app != (visible[i - 1].folder.domain.appId() != null)))
                        Text(
                            if (app) "Applications" else "Shared & system domains",
                            Modifier.padding(vertical = 12.dp),
                            fontWeight = FontWeight.Bold,
                            color = Mint,
                        )
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { if (item.file != null) open(item.file) else at = f }
                            .padding(vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (app)
                            Box(
                                Modifier.size(42.dp)
                                    .background(Color(0xff304633), RoundedCornerShape(13.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    title.take(1).uppercase(),
                                    fontWeight = FontWeight.Bold,
                                    color = Mint,
                                )
                            }
                        else fileStyle(title, item.file == null).let { BadgeIcon(it.icon, it.tone) }
                        Column(Modifier.weight(1f)) {
                            Text(
                                title,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Medium,
                            )
                            if (item.file != null)
                                Text(
                                    fileStyle(title, false).label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Muted,
                                )
                            if (top)
                                Text(
                                    f.domain.removePrefix("AppDomain-"),
                                    color = Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontSize = 12.sp,
                                )
                        }
                        if (item.file == null) Text(item.count.toString(), color = Muted)
                        Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                    }
                    HorizontalDivider(color = Panel)
                }
            }
        }
    }
}
