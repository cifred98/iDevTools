package dev.idev

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import org.json.*

private val blue = Color(0xff91baff)
private val peach = Color(0xffffb994)
private val lilac = Color(0xffc7adff)
private val icons =
    with(Icons.Rounded) {
        listOf(
            PhoneIphone,
            BatteryChargingFull,
            DeveloperMode,
            BugReport,
            Apps,
            ShowChart,
            Map,
            ScreenShare,
            Folder,
            PowerSettingsNew,
        )
    }
private val tones = listOf(blue, Mint, lilac, peach, blue, peach, Mint, lilac, blue, peach)

@Composable
fun Hero(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .background(
                Brush.linearGradient(listOf(Color(0xff283a29), Color(0xff19251f))),
                RoundedCornerShape(26.dp),
            )
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
fun BadgeIcon(icon: ImageVector, tone: Color) {
    Box(
        Modifier.size(42.dp).background(tone.copy(alpha = .14f), RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tone)
    }
}

@Composable
fun ToolGrid(state: State = State(), go: (Int) -> Unit) {
    val reports = state.reports
    fun summary(index: Int): String? =
        when (index) {
            0 ->
                (reports["info"] as? JSONObject)
                    ?.optString("ProductVersion")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { "iOS $it · ${state.transport}" }
            1 ->
                (reports["battery"] as? JSONObject)
                    ?.let { it.optJSONObject("IORegistry") ?: it }
                    ?.let { b ->
                        b.optInt("CurrentCapacity", -1)
                            .takeIf { it in 0..100 }
                            ?.let {
                                "${it}% · " +
                                    when {
                                        b.optBoolean("FullyCharged") -> "Fully charged"
                                        b.optBoolean("IsCharging") -> "Charging"
                                        b.optBoolean("ExternalConnected") -> "Connected"
                                        else -> "On battery"
                                    }
                            }
                    }
            2 -> (reports["services"] as? JSONArray)?.let { "${it.length()} services detected" }
            3 ->
                if (state.task == "logs") "Live logs · ${state.recentLogs.size} lines"
                else (reports["crashes"] as? JSONArray)?.let { "${it.length()} report entries" }
            4 -> (reports["apps"] as? JSONArray)?.let { "${it.length()} installed" }
            5 ->
                (reports["processes"] as? JSONArray)?.let {
                    "Last sample · ${it.length()} processes"
                }
            6 ->
                if (state.task == "gps") if (state.paused) "Route paused" else "Route in progress"
                else null
            8 ->
                if (state.task == "backup") state.backupStatus
                else if (state.workspace != null) "Return to backup" else null
            9 -> if (state.uid == null) "Requires a connection" else null
            else -> null
        }
    for ((name, group) in
        listOf(
            "Interactive tools" to listOf(6, 7, 8),
            "Device health" to listOf(0, 1, 5),
            "Management" to listOf(4, 3, 2, 9),
        )) {
        Text(name, style = MaterialTheme.typography.titleMedium, color = Muted)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Panel)) {
            for (j in group) Row(
                Modifier.fillMaxWidth()
                    .clickable { go(j) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                BadgeIcon(icons[j], tones[j])
                Column(Modifier.weight(1f)) {
                    Text(toolNames[j], fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(
                        summary(j) ?: hints[j],
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = Muted,
                    )
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
            }
        }
    }
}

@Composable
fun Detail(label: String, value: Any?) {
    if (value == null || value == JSONObject.NULL) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), color = Muted)
        androidx.compose.foundation.text.selection.SelectionContainer(Modifier.weight(1f)) {
            Text(
                value.toString(),
                Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
        }
    }
}

@Composable
fun Gauge(label: String, value: Double, tone: Color = Mint) {
    Text(label, color = Muted)
    Text(
        "%.1f%%".format(value),
        style = MaterialTheme.typography.headlineMedium,
        color = tone,
        fontWeight = FontWeight.Bold,
    )
    LinearProgressIndicator(
        progress = { (value / 100).toFloat().coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(9.dp),
        color = tone,
        trackColor = Ink,
    )
}

fun bytes(v: Long) =
    when {
        v >= 1000000000 -> "%.1f GB".format(v / 1e9)
        v >= 1000000 -> "%.1f MB".format(v / 1e6)
        v >= 1000 -> "%.1f KB".format(v / 1e3)
        else -> "$v B"
    }

@Composable
fun Device(d: JSONObject?) {
    if (d == null) {
        Text("Connect an iPhone to view storage and hardware.")
        return
    }
    Text(d.optString("DeviceName", "iPhone"), style = MaterialTheme.typography.headlineSmall)
    val total = d.optLong("TotalDiskCapacity")
    val free = d.optLong("TotalDataAvailable", -1)
    if (total > 0 && free in 0..total) {
        Gauge("Storage used", 100.0 * (total - free) / total, blue)
        Detail("Available", bytes(free))
        Detail("Used / total", bytes(total - free) + " / " + bytes(total))
    } else Text("Storage unavailable", color = Muted)
    d.optJSONObject("Storage")?.let { disk ->
        SplitBar(
            "Data",
            disk.optLong("TotalDataCapacity", -1),
            "System",
            disk.optLong("TotalSystemCapacity", -1),
            ::bytes,
        )
        Fold("Storage breakdown", "Device-reported capacity and reserves") {
            disk.keys().asSequence().sorted().forEach { k ->
                Detail(k.friendly(), bytes(disk.getLong(k)))
            }
        }
    }
    HorizontalDivider()
    for ((key, name) in
        mapOf(
            "ProductVersion" to "iOS",
            "BuildVersion" to "Build",
            "ProductType" to "Model identifier",
            "HardwareModel" to "Hardware",
            "CPUArchitecture" to "Architecture",
            "ModelNumber" to "Model number",
            "RegionInfo" to "Region",
            "TimeZone" to "Time zone",
            "ActivationState" to "Activation",
        )) Detail(name, d.opt(key))
    Fold("Connectivity") {
        Detail("Wi-Fi address", d.opt("WiFiAddress"))
        Detail("Bluetooth address", d.opt("BluetoothAddress"))
        if (d.has("TelephonyCapability"))
            Detail(
                "Cellular",
                if (d.optBoolean("TelephonyCapability")) "Supported" else "Unavailable",
            )
    }
}

@Composable
fun Battery(root: JSONObject) {
    val d = root.optJSONObject("IORegistry") ?: root
    fun read(k: String) = d.opt(k) ?: d.optJSONObject("BatteryData")?.opt(k)
    fun num(k: String) = read(k)?.toString()?.toDoubleOrNull()
    val charging =
        when {
            read("FullyCharged") == true -> "Fully charged"
            read("IsCharging") == true -> "Charging"
            read("ExternalConnected") == true -> "Connected · idle"
            read("IsCharging") == false -> "On battery"
            else -> "Charge"
        }
    val charge = num("CurrentCapacity")
    if (charge != null && charge in 0.0..100.0) Gauge(charging, charge)
    else Text("$charging · level unavailable")
    val nominal = num("NominalChargeCapacity")
    val design = num("DesignCapacity")
    if (nominal != null && design != null && design > 0)
        Gauge("Estimated health · relative to design", 100 * nominal / design, blue)
    else Text("Health estimate unavailable", color = Muted)
    val volts = num("Voltage")?.div(1000)
    val amps = num("Amperage")?.toLong()?.toInt()
    if (volts != null && amps != null)
        PairStats(
            "Battery power",
            "%.2f W".format(volts * kotlin.math.abs(amps.toDouble()) / 1000),
            "Current",
            "$amps mA",
        )
    val remaining = num("TimeRemaining")?.toInt()
    if (remaining != null && remaining in 1..1439)
        Detail("Estimated time remaining", "${remaining/60}h ${remaining%60}m")
    val remainingCapacity = num("RemainingCapacity") ?: num("AppleRawCurrentCapacity")
    if (remainingCapacity != null && nominal != null && remainingCapacity in 0.0..nominal)
        SplitBar(
            "Stored",
            remainingCapacity.toLong(),
            "To full",
            (nominal - remainingCapacity).toLong(),
        ) {
            "$it mAh"
        }
    Detail("Cycle count", read("CycleCount"))
    Detail("Temperature", num("Temperature")?.let { "%.1f °C".format(it / 100) })
    Detail("Voltage", num("Voltage")?.let { "%.2f V".format(it / 1000) })

    Detail("Full capacity", nominal?.let { "${it.toInt()} mAh" })
    Detail("Design capacity", design?.let { "${it.toInt()} mAh" })
    d.optJSONObject("AdapterDetails")?.let { adapter ->
        if (d.optBoolean("ExternalConnected")) {
            val watts = adapter.optInt("Watts")
            PairStats(
                "Connection",
                if (adapter.optBoolean("IsWireless")) "Wireless" else "Wired",
                "Adapter rating",
                if (watts > 0) "$watts W" else "Unknown",
            )
        }
    }
    Fold("Battery & charging details", "Telemetry, controller and adapter") { ReportFields(d) }
}

@Composable
fun Performance(d: JSONObject) {
    val cpu = d.optJSONObject("CPU")
    val values =
        cpu?.keys()
            ?.asSequence()
            ?.mapNotNull { k ->
                cpu.optDouble(k).takeIf { it.isFinite() && it >= 0 }?.let { k to it }
            }
            ?.toMap()
            .orEmpty()
    val total =
        values["CPU_TotalLoad"]
            ?: values
                .filterKeys { it.contains("user", true) || it.contains("system", true) }
                .values
                .sum()
    if (values.isNotEmpty()) {
        var history by remember { mutableStateOf(emptyList<Double>()) }
        LaunchedEffect(d) { history = (history + total).takeLast(48) }
        Text("CPU load · all cores", color = Muted)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                "%.1f%%".format(total),
                Modifier.weight(1f),
                style = MaterialTheme.typography.displaySmall,
                color = Mint,
                fontWeight = FontWeight.Bold,
            )
            Text("Peak  %.1f%%".format(history.maxOrNull() ?: total), color = Muted)
        }
        Canvas(
            Modifier.fillMaxWidth()
                .height(104.dp)
                .background(Ink, RoundedCornerShape(18.dp))
                .padding(12.dp)
        ) {
            val peak = maxOf(1.0, history.maxOrNull() ?: total)
            val step = size.width / 48
            repeat(48) { i ->
                val fraction = ((history.getOrNull(i) ?: 0.0) / peak).toFloat()
                drawLine(
                    if (i < history.size) Mint else Panel,
                    androidx.compose.ui.geometry.Offset(step * (i + .5f), size.height),
                    androidx.compose.ui.geometry.Offset(
                        step * (i + .5f),
                        size.height * (1 - fraction.coerceAtLeast(.02f)),
                    ),
                    step * .58f,
                    StrokeCap.Round,
                )
            }
        }
        if (history.size > 1)
            PairStats(
                "Average load",
                "%.1f%%".format(history.average()),
                "Samples",
                history.size.toString(),
            )
        for (k in listOf("CPU_UserLoad", "CPU_SystemLoad")) values[k]?.let {
            Detail(if (k.contains("User")) "User" else "System", "%.1f".format(it))
        }
    }
    val used = d.optLong("vmUsedCount", -1)
    val free = d.optLong("vmFreeCount", -1)
    if (used >= 0 && free >= 0 && used + free > 0) {
        HorizontalDivider()
        Gauge("Memory pages in use", 100.0 * used / (used + free), blue)
        Detail("Free pages", "%,d".format(free))
        Detail("Wired pages", d.opt("vmWireCount"))
    }
    SplitBar("Active", d.optLong("vmActiveCount", -1), "Inactive", d.optLong("vmInactiveCount", -1))
    Detail("Threads", d.opt("threadCount"))
    var last by remember { mutableStateOf<Pair<Long, JSONObject>?>(null) }
    var rates by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(d) {
        val now = android.os.SystemClock.elapsedRealtime()
        last?.let { (stamp, old) ->
            if (now > stamp)
                rates =
                    listOf("netBytesIn", "netBytesOut", "diskBytesRead", "diskBytesWritten")
                        .mapNotNull { key ->
                            val diff = d.optLong(key, -1) - old.optLong(key, -1)
                            if (diff < 0 || !d.has(key) || !old.has(key)) null
                            else key to (bytes((diff * 1000.0 / (now - stamp)).toLong()) + "/s")
                        }
                        .toMap()
        }
        last = now to d
    }
    for ((title, fields) in
        listOf(
            "Network" to listOf("netBytesIn", "netBytesOut"),
            "Disk" to listOf("diskBytesRead", "diskBytesWritten"),
        )) {
        if (fields.any { d.has(it) }) {
            HorizontalDivider()
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (fields.all { rates[it] != null })
                PairStats(
                    if (title == "Network") "Download" else "Read",
                    rates.getValue(fields[0]),
                    if (title == "Network") "Upload" else "Write",
                    rates.getValue(fields[1]),
                )
            fields.forEachIndexed { i, k ->
                if (d.has(k))
                    Detail(
                        (if (title == "Network") listOf("Received", "Sent")
                        else listOf("Read", "Written"))[i],
                        bytes(d.optLong(k)),
                    )
            }
        }
    }
    Fold("All performance counters") { ReportFields(d) }
}

@Composable
fun Directory(items: JSONArray, kind: String, open: (String, String) -> Unit) {
    var query by rememberSaveable(kind) { mutableStateOf("") }
    var filter by rememberSaveable(kind) { mutableStateOf(false) }
    var largest by rememberSaveable(kind) { mutableStateOf(false) }
    var selected by remember(kind) { mutableStateOf<JSONObject?>(null) }
    if (kind == "apps" || kind == "processes") {
        val count =
            remember(items, kind) {
                (0 until items.length()).count {
                    val item = items.optJSONObject(it)
                    if (kind == "apps") item?.optString("type") == "User"
                    else item?.optBoolean("app") == true
                }
            }
        SplitBar("Apps", count.toLong(), "Other", items.length().toLong() - count)
    }
    val rows =
        remember(items, query, filter, largest, kind) {
            (0 until items.length())
                .map { items.get(it) }
                .filter {
                    it != "." &&
                        it != ".." &&
                        it.toString().contains(query, true) &&
                        (!filter ||
                            when (kind) {
                                "apps" -> (it as JSONObject).optString("type") == "User"
                                "processes" -> (it as JSONObject).optBoolean("app")
                                else -> media(it.toString())
                            })
                }
                .let { matches ->
                    if (largest) matches.sortedByDescending { (it as JSONObject).appBytes() }
                    else matches
                }
        }
    selected?.let { item ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(item.optString("name").ifBlank { item.optString("id") }) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(item.optString("id"), color = Muted)
                    Detail("Version", item.opt("version"))
                    Detail("Build", item.opt("build"))
                    Detail("Minimum iOS", item.opt("minimum"))
                    Detail("Type", item.opt("type"))
                    if (!item.isNull("sharing"))
                        Detail(
                            "File sharing",
                            if (item.optBoolean("sharing") || item.optInt("sharing") == 1) "Enabled"
                            else "Off",
                        )
                    if (item.appBytes() > 0) {
                        SplitBar(
                            "App",
                            item.optLong("binary"),
                            "Data",
                            item.optLong("data"),
                            ::bytes,
                        )
                        Detail("Reported size", bytes(item.appBytes()))
                    } else Text("Size unavailable", color = Muted)
                }
            },
            confirmButton = {
                TextButton({
                    selected = null
                    open(item.optString("id"), item.optString("name"))
                }) {
                    Text("Launch")
                }
            },
            dismissButton = { TextButton({ selected = null }) { Text("Close") } },
        )
    }
    PanelSearch(query, "Search $kind") { query = it }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                items.length() == 0 -> "No $kind available"
                rows.isEmpty() -> "No matches"
                else -> "${rows.size} results"
            },
            Modifier.weight(1f),
            color = Muted,
        )
        if (kind != "crashes" && kind != "services")
            FilterChip(
                filter,
                { filter = !filter },
                {
                    Text(
                        when (kind) {
                            "apps" -> "User apps"
                            "processes" -> "Apps only"
                            else -> "Media only"
                        }
                    )
                },
            )
    }
    if (kind == "apps")
        TextButton({ largest = !largest }) {
            Text(if (largest) "Sort by name" else "Largest reported sizes first")
        }
    val listState = key(kind, query, filter, largest) { rememberLazyListState() }
    // A cached snapshot may refresh while this screen is visible. Anchor on the
    // item identity, not its index, and disambiguate duplicate rows.
    val rowKeys = remember(rows, kind) {
        val occurrences = mutableMapOf<String, Int>()
        rows.map { value ->
            val obj = value as? JSONObject
            val id = when (kind) {
                "apps" -> obj?.optString("id")
                "processes" -> obj?.optString("pid")
                else -> obj?.optString("name")
            }.orEmpty().ifBlank { value.toString() }
            val occurrence = occurrences.getOrDefault(id, 0)
            occurrences[id] = occurrence + 1
            "$occurrence:$id"
        }
    }
    if (rows.isEmpty()) return
    // Directory lives inside a vertically scrolling tool panel, so bound the
    // nested viewport while letting short lists take only the height they need.
    val height = LocalWindowInfo.current.containerSize.height
    val maxHeight = with(LocalDensity.current) { (height / 2).toDp().coerceIn(144.dp, 480.dp) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxHeight), state = listState) {
        itemsIndexed(rows, key = { index, _ -> rowKeys[index] }) { _, v ->
            val obj = v as? JSONObject
            val title = obj?.optString("name")?.ifBlank { obj.optString("id") } ?: v.toString()
            val label =
                when (kind) {
                    "services" ->
                        title
                            .removeSuffix(".shim.remote")
                            .removeSuffix(".remote")
                            .substringAfterLast(".")
                            .friendly()
                    "crashes" ->
                        title
                            .substringBeforeLast(".")
                            .replace(Regex("-[0-9]{4}-[0-9]{2}-[0-9]{2}.*"), "")
                    else -> title
                }
            val id =
                when (kind) {
                    "apps" -> obj!!.getString("id")
                    "processes" -> obj!!.getString("pid")
                    else -> title
                }
            val canOpen = kind != "services" && (kind != "processes" || obj!!.optBoolean("app"))
            val sub =
                when (kind) {
                    "services",
                    "crashes" -> if (label != title) title else ""
                    "apps" ->
                        listOf(
                                obj!!.optString("version"),
                                if (obj.appBytes() > 0) bytes(obj.appBytes()) else "",
                                id,
                            )
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                    "processes" ->
                        "PID $id" + if (obj?.optBoolean("app") == true) " · App" else " · System"
                    else -> ""
                }
            HorizontalDivider(color = Muted.copy(alpha = .15f))
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = canOpen) {
                        if (kind == "apps") selected = obj else open(id, title)
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (kind) {
                    "apps" ->
                        Box(
                            Modifier.size(40.dp)
                                .background(lilac.copy(alpha = .16f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(title.take(1).uppercase(), color = lilac, fontWeight = FontWeight.Bold)
                        }
                    "processes" -> BadgeIcon(Icons.Rounded.Memory, blue)
                    "services" ->
                        BadgeIcon(
                            when {
                                title.contains("display", true) -> Icons.Rounded.ScreenShare
                                title.contains("location", true) -> Icons.Rounded.Place
                                title.contains("file", true) -> Icons.Rounded.Folder
                                else -> Icons.Rounded.Settings
                            },
                            blue,
                        )
                    "crashes" -> BadgeIcon(Icons.Rounded.BugReport, peach)
                    else ->
                        BadgeIcon(
                            when {
                                media(title) -> Icons.Rounded.PermMedia
                                title.contains('.') -> Icons.Rounded.Description
                                else -> Icons.Rounded.Folder
                            },
                            blue,
                        )
                }
                Column(Modifier.weight(1f)) {
                    Text(label, fontWeight = FontWeight.SemiBold)
                    if (sub.isNotEmpty()) Text(sub, color = Muted, fontSize = 12.sp, lineHeight = 16.sp)
                }
                if (canOpen)
                    when (kind) {
                        "apps" -> Icon(Icons.Rounded.Info, "App details", tint = Mint)
                        "processes" -> Icon(Icons.Rounded.Close, "Close", tint = peach)
                        else -> Icon(Icons.Rounded.ChevronRight, "Open", tint = Muted)
                    }
            }
        }
    }
}

fun media(name: String) =
    name.substringAfterLast('.', "").lowercase() in
        setOf(
            "jpg",
            "jpeg",
            "png",
            "heic",
            "mov",
            "mp4",
            "m4a",
            "mp3",
            "gif",
            "webp",
            "dng",
            "heif",
        )

fun JSONObject.appBytes() = optLong("binary").coerceAtLeast(0) + optLong("data").coerceAtLeast(0)
