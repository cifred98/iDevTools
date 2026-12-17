package dev.idev

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.*

private val sky = Color(0xff97c6ff)
private val amber = Color(0xffffb994)

fun String.friendly() =
    trimStart('_').replace(Regex("([a-z])([A-Z])"), "$1 $2").replace('_', ' ').replaceFirstChar {
        it.uppercase()
    }

@Composable
fun Fold(title: String, sub: String = "", body: @Composable ColumnScope.() -> Unit) {
    var expanded by remember(title) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth()
            .background(Ink.copy(alpha = .6f), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                if (sub.isNotBlank())
                    Text(sub, color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                if (expanded) "Collapse" else "Expand",
                tint = Mint,
            )
        }
        if (expanded) body()
    }
}

@Composable
fun PairStats(a: String, av: String, b: String, bv: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value) in listOf(a to av, b to bv)) {
            Column(Modifier.weight(1f).background(Ink, RoundedCornerShape(16.dp)).padding(12.dp)) {
                Text(label, color = Muted, style = MaterialTheme.typography.labelMedium)
                Text(
                    value,
                    color = if (label == a) Mint else sky,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

@Composable
fun SplitBar(
    first: String,
    a: Long,
    second: String,
    b: Long,
    format: (Long) -> String = { "%,d".format(it) },
) {
    if (a < 0 || b < 0 || a + b <= 0) return
    Row(Modifier.fillMaxWidth().height(9.dp).background(sky, RoundedCornerShape(9.dp))) {
        Box(
            Modifier.fillMaxHeight()
                .fillMaxWidth((a.toDouble() / (a + b)).toFloat())
                .background(Mint, RoundedCornerShape(9.dp))
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            "$first · " + format(a),
            Modifier.weight(1f),
            color = Mint,
            style = MaterialTheme.typography.labelMedium,
        )
        Text("$second · " + format(b), color = sky, style = MaterialTheme.typography.labelMedium)
    }
}

private data class ReportRow(val path: List<String>, val value: Any, val depth: Int)

private fun reportEntries(value: Any): List<Pair<String, Any>> {
    val entries = when (value) {
        is JSONObject -> value.keys().asSequence().sorted().map { it to value.opt(it) }.toList()
        is JSONArray -> (0 until value.length()).map { "Item ${it + 1}" to value.opt(it) }
        else -> emptyList()
    }
    return entries.mapNotNull { (key, entry) ->
        if (entry == null || entry == JSONObject.NULL) null else key to entry
    }
}

private fun reportPathKey(path: List<String>): String =
    path.joinToString(separator = "") { "${it.length}:$it" }

@Composable
fun ReportFields(value: Any, depth: Int = 0) {
    var expanded by remember(value, depth) { mutableStateOf(setOf<List<String>>()) }
    val rows = remember(value, depth, expanded) {
        buildList {
            fun addEntries(parent: Any, path: List<String>, level: Int) {
                reportEntries(parent).forEach { (key, child) ->
                    val childPath = path + key
                    add(ReportRow(childPath, child, level))
                    if (level < 6 && childPath in expanded && (child is JSONObject || child is JSONArray))
                        addEntries(child, childPath, level + 1)
                }
            }
            addEntries(value, emptyList(), depth)
        }
    }
    if (rows.isEmpty()) return
    // ReportFields is also used inside vertically scrolling pages. A bounded viewport
    // gives the one lazy list finite constraints even when its parent has none.
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
        items(rows, key = { reportPathKey(it.path) }) { row ->
            val key = row.path.last()
            val name = key.friendly()
            val v = row.value
            val open = row.path in expanded
            val toggle = {
                expanded = if (open) expanded - setOf(row.path) else expanded + setOf(row.path)
            }
            Column(Modifier.padding(start = (row.path.size - 1).coerceAtMost(4).times(12).dp)) {
                when (v) {
                    is JSONObject, is JSONArray -> {
                        val n = if (v is JSONObject) v.length() else (v as JSONArray).length()
                        if (row.depth >= 6 || n == 0) Detail(name, "$n entries")
                        else ReportToggle(name, "$n entries", open, toggle)
                    }
                    is Boolean -> Detail(name, if (v) "Yes" else "No")
                    is Number ->
                        Detail(
                            name,
                            when {
                                key.contains("Bytes") || key.endsWith("DiskUsage") -> bytes(v.toLong())
                                v is Double -> "%.2f".format(v)
                                else -> "%,d".format(v.toLong())
                            },
                        )
                    else ->
                        if (v.toString().length > 72) {
                            ReportToggle(name, "View value", open, toggle)
                            if (open) SelectionContainer { Text(v.toString()) }
                        } else Detail(name, v)
                }
            }
        }
    }
}

@Composable
private fun ReportToggle(name: String, detail: String, open: Boolean, toggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = if (open) "Collapse" else "Expand", onClick = toggle)
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, fontWeight = FontWeight.SemiBold)
            Text(detail, color = Muted, style = MaterialTheme.typography.bodySmall)
        }
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Mint)
    }
}

@Composable
fun SystemChecks(root: JSONObject) {
    val groups = root.keys().asSequence().toList()
    for (name in groups) {
        val d = root.optJSONObject(name) ?: continue
        val title =
            when (name) {
                "GasGauge" -> "Battery controller"
                "NAND" -> "Flash storage"
                "WiFi" -> "Wi-Fi"
                else -> name.friendly()
            }
        val status = d.optString("Status", "Unknown")
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val ok = status.lowercase() in listOf("success", "ok", "passed")
            BadgeIcon(
                if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Info,
                if (ok) Mint else sky,
            )
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold)
                val detail =
                    listOfNotNull(
                            d.opt("Connection")?.toString(),
                            d.opt("CycleCount")?.let { "$it cycles" },
                            d.opt("FullChargeCapacity")?.let { "$it mAh" },
                        )
                        .joinToString(" · ")
                if (detail.isNotBlank())
                    Text(detail, color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            Text(status, color = if (ok) Mint else Muted)
        }
    }
    Fold("Diagnostic readings") { ReportFields(root) }
}

@Composable
fun DeveloperChecks(reports: Map<String, Any>) {
    val services = reports["services"] as? JSONArray
    val enabled = (reports["mode"] as? JSONObject)?.optBoolean("Developer Mode")
    val installed = (reports["ddi"] as? JSONObject)?.optBoolean("Installed")
    val available =
        remember(services) { services?.let { a -> (0 until a.length()).map { a.optString(it) } } }
    Hero {
        Text("Developer access", style = MaterialTheme.typography.titleLarge)
        for ((title, ready) in
            listOf(
                "Developer Mode" to enabled,
                "Developer image" to installed,
                "Screen sharing" to available?.any { it.contains("displayservice") },
                "Developer tools" to available?.any { it.contains("dtservicehub") },
            )) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    if (ready == true) Icons.Rounded.CheckCircle
                    else Icons.Rounded.RadioButtonUnchecked,
                    null,
                    tint =
                        when (ready) {
                            true -> Mint
                            false -> amber
                            null -> Muted
                        },
                )
                Text(title, Modifier.weight(1f))
                Text(
                    when (ready) {
                        true -> "Ready"
                        false -> "Unavailable"
                        null -> "Checking"
                    },
                    color = Muted,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
    if (enabled == false)
        Text(
            "On the unlocked iPhone, open Settings → Privacy & Security → Developer Mode. Enable it and confirm after restart."
        )
    (reports["images"] as? JSONArray)?.let { images ->
        for (i in 0 until images.length()) {
            val image = images.optJSONObject(i) ?: continue
            Fold(
                image.optString(
                    "PersonalizedImageType",
                    image.optString("DiskImageType", "Developer image"),
                ),
                listOfNotNull(
                        if (image.optBoolean("IsMounted")) "Mounted" else "Unmounted",
                        image.opt("FilesystemType")?.toString(),
                        if (image.optBoolean("IsReadOnly")) "Read only" else null,
                    )
                    .joinToString(" · "),
            ) {
                ReportFields(image)
            }
        }
    }
}

fun crashHeader(raw: String) =
    runCatching { JSONObject(raw.lineSequence().first { it.isNotBlank() }) }.getOrNull()

@Composable
fun CrashSummary(raw: String) {
    val header = remember(raw) { crashHeader(raw) }
    val body by
        produceState<JSONObject?>(null, raw) {
            value =
                withContext(Dispatchers.Default) {
                    runCatching { JSONObject(raw.substringAfter('\n', "")) }.getOrNull()
                }
        }
    Hero {
        Text(
            header?.optString("app_name")?.takeIf { it.isNotBlank() }
                ?: body?.optString("procName")?.takeIf { it.isNotBlank() }
                ?: "Incident report",
            style = MaterialTheme.typography.titleLarge,
        )
        Detail("Recorded", header?.opt("timestamp"))
        Detail("System", header?.opt("os_version"))
        Detail("Report type", header?.opt("bug_type"))
        Detail("Version", header?.opt("app_version"))
        Detail("Exception", body?.optJSONObject("exception")?.opt("type"))
        Detail("Termination", body?.optJSONObject("termination")?.opt("indicator"))
        Detail("Thread", body?.opt("faultingThread"))
    }
    if (header != null) Fold("Report metadata") { ReportFields(header) }
    body?.let { Fold("Incident details") { ReportFields(it) } }
    Fold("Source report") {
        var count by remember(raw) { mutableIntStateOf(3000) }
        SelectionContainer { Text(raw.take(count), style = MaterialTheme.typography.bodySmall) }
        if (raw.length > count) TextButton({ count += 3000 }) { Text("More") }
    }
}

@Composable
fun LogConsole(lines: List<String>) {
    var search by remember { mutableStateOf("") }
    var issues by remember { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<List<String>?>(null) }
    val issue = remember { Regex("(?i)\\b(error|fault|critical|failed|warning)\\b") }
    val rows =
        remember(lines, search, issues, frozen) {
            (frozen ?: lines).asReversed().filter {
                it.contains(search, true) && (!issues || issue.containsMatchIn(it))
            }
        }
    PanelSearch(search, "Filter by process or message") { search = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(issues, { issues = !issues }, { Text("Issues only") })
        FilterChip(
            frozen != null,
            { frozen = if (frozen == null) lines else null },
            { Text(if (frozen == null) "Freeze" else "Resume") },
        )
    }
    Text(
        when {
            frozen != null -> "Paused · ${rows.size} matching · newest first"
            lines.isEmpty() -> "Waiting for log messages…"
            rows.isEmpty() -> "No matches. Clear the search or change the filter."
            else -> "${rows.size} matching · newest first"
        },
        color = Muted,
    )
    var visible by remember(search, issues) { mutableIntStateOf(40) }
    rows.take(visible).forEach { line ->
        val source = line.substringBefore(": ", "")
        if (source.isNotEmpty())
            Text(
                source,
                color = if (issue.containsMatchIn(line)) amber else Mint,
                style = MaterialTheme.typography.labelMedium,
            )
        SelectionContainer {
            Text(line.substringAfter(": "), style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider(color = Ink)
    }
    if (rows.size > visible)
        TextButton({ visible += 40 }) { Text("Older messages · ${rows.size-visible} left") }
}
