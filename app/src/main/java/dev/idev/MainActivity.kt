package dev.idev

import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import org.json.*

class MainActivity : ComponentActivity() {
    val tools
        get() = application as Tools

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme =
                    darkColorScheme(
                        primary = Mint,
                        onPrimary = Ink,
                        secondary = Mint,
                        secondaryContainer = Color(0xff24453e),
                        onSecondaryContainer = Mint,
                        surfaceContainer = Panel,
                        primaryContainer = Color(0xff294630),
                        onPrimaryContainer = Mint,
                        onSurfaceVariant = Muted,
                        outline = Color(0xff87958b),
                        outlineVariant = Color(0xff404b44),
                        background = Ink,
                        surface = Panel,
                        onSurface = Color.White,
                    )
            ) {
                Surface(Modifier.fillMaxSize(), color = Ink) { DocumentGuard { Console(tools) } }
            }
        }
        if (
            savedInstanceState == null &&
                tools.state.value.uid == null &&
                tools.state.value.saved.isEmpty() &&
                getSystemService(android.hardware.usb.UsbManager::class.java)!!
                    .deviceList
                    .values
                    .any { it.vendorId == 1452 }
        )
            tools.scan()
    }
}

val Mint = Color(0xffadf681)
val Ink = Color(0xff101311)
val Panel = Color(0xff1d231f)
val Muted = Color(0xffb0bcb2)
val toolNames =
    listOf(
        "Device",
        "Battery",
        "Developer Mode",
        "Diagnostics",
        "Applications",
        "Performance",
        "GPS simulator",
        "Screen control",
        "Files & media",
        "Power",
    )
val hints =
    listOf(
        "Model and storage",
        "Charge and health",
        "Setup and images",
        "Logs and crashes",
        "List, launch, close",
        "CPU and memory",
        "Routes and points",
        "View and interact",
        "Browse and transfer",
        "Restart and shut down",
    )

@Composable
fun CardBox(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
fun Action(label: String, doIt: () -> Unit) {
    FilledTonalButton(
        onClick = doIt,
        colors =
            ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = Mint,
            ),
    ) {
        Text(label)
    }
}

@Composable
fun Confirm(title: String, text: String, positive: String, cancel: () -> Unit, accept: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(title) },
        text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(accept) { Text(positive) } },
        dismissButton = { TextButton(cancel) { Text("Cancel") } },
    )
}

@Composable
fun Console(t: Tools) {
    val s by t.state.collectAsState()
    val initialStatus = remember { State().status }
    var page by rememberSaveable { mutableIntStateOf(-1) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var confirm by remember(s.uid, s.transport) { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val guarded = LocalDocumentGuard.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun go(index: Int) {
        if (index == page) return
        guarded {
            // Keep the editor focused if navigation is canceled. Once it is accepted,
            // do not carry the old tool’s focus or keyboard into the next destination.
            focus.clearFocus(force = true)
            keyboard?.hide()
            if (t.state.value.task == "screen") t.stop()
            page = index
            t.clearResult()
        }
    }
    BackHandler(page >= 0) { go(-1) }
    val localPermission =
        rememberLauncherForActivityResult(RequestPermission()) { allowed ->
            if (allowed) t.startDiscovery()
            else t.message("Wi-Fi discovery needs local network access. USB remains available.")
        }
    val permission = rememberLauncherForActivityResult(RequestPermission()) {}
    LaunchedEffect(s.uid, s.reconnecting) {
        if ((s.uid != null || s.reconnecting) && !t.prefs.getBoolean("askedNotifications", false)) {
            t.prefs.edit().putBoolean("askedNotifications", true).apply()
            if (t.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED)
                permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(visible) {
        if (visible && android.os.Build.VERSION.SDK_INT >= 37) {
            val access = "android.permission.ACCESS_LOCAL_NETWORK"
            if (
                t.checkSelfPermission(access) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            )
                t.startDiscovery()
            else if (!t.prefs.getBoolean("askedLocal", false)) {
                t.prefs.edit().putBoolean("askedLocal", true).apply()
                localPermission.launch(access)
            }
        }
    }
    val owner = LocalActivity.current as ComponentActivity
    DisposableEffect(owner) {
        val observer =
            androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) visible = false
                if (event == androidx.lifecycle.Lifecycle.Event.ON_START) visible = true
            }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(page, s.uid, s.transport, s.task, visible) {
        if (visible && s.uid != null && s.task.isEmpty()) t.refreshPanel(page)
    }
    // Keep the dashboard position when returning from a tool.
    val homeScroll = rememberScrollState()
    val scroll = if (page < 0) homeScroll else key(page) { rememberScrollState() }
    var full by remember(page, s.task) { mutableStateOf(false) }
    BackHandler(full) { full = false }
    val window = owner.window
    DisposableEffect(full) {
        val controller = window.insetsController
        val bars = android.view.WindowInsets.Type.systemBars()
        val previous = controller?.systemBarsBehavior
        if (full) {
            controller?.systemBarsBehavior =
                android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(bars)
        }
        onDispose {
            if (full) {
                controller?.show(bars)
                if (previous != null) controller?.systemBarsBehavior = previous
            }
        }
    }
    ShellFrame(page, !full && s.task != "screen", ::go) { compactNavigation ->
        Column(
            if (full) Modifier.fillMaxSize().background(Color.Black)
            else
                Modifier.weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                        )
                    )
                    .imePadding()
                    .padding(horizontal = 16.dp)
        ) {
            if (!full) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (page >= 0)
                        IconButton({
                            owner.onBackPressedDispatcher.onBackPressed()
                        }) {
                            Icon(Icons.Rounded.ArrowBack, "Back")
                        }
                    Text(
                        if (page < 0) "iDevTools" else toolNames[page],
                        fontSize = if (page < 0) 30.sp else 21.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).semantics { heading() },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val connected = s.uid != null
                    val connectionLabel = when {
                        s.reconnecting -> "Reconnecting to iPhone"
                        !connected -> "iPhone disconnected"
                        s.transport.isBlank() -> "iPhone connected"
                        else -> "iPhone connected via ${s.transport}"
                    }
                    Text(
                        if (connected) s.transport.ifBlank { "CONNECTED" } else "OFFLINE",
                        modifier = Modifier.clearAndSetSemantics {
                            contentDescription = connectionLabel
                            liveRegion = LiveRegionMode.Polite
                        },
                        fontSize = 12.sp,
                        color = if (connected) Mint else Muted,
                        letterSpacing = 1.sp,
                        maxLines = 1,
                    )
                    if (compactNavigation) ShellDestinationMenu(page, ::go)
                }
                if (
                    page >= 0 &&
                        (s.status.startsWith("Unable") ||
                            s.status.contains("failed", true) ||
                            s.status.contains("unconfirmed") ||
                            s.status.startsWith("Choose ") ||
                            s.status.startsWith("Connect your") ||
                            s.status.startsWith("DisplayService"))
                )
                    ShellNotice(s.status, MaterialTheme.colorScheme.error)
                else if (
                    page >= 0 &&
                        (s.busy && !s.status.startsWith("Requesting") ||
                            s.status in
                                listOf(
                                    "Folder created", "File created", "File exported", "Uploaded", "Renamed", "Moved", "Deleted",
                                    "Change saved. Refresh the folder to see it.",

                                    "Real location restored",
                                    "Close requested",
                                    "Restart requested",
                                    "Shutdown requested",
                                ))
                )
                    ShellNotice(s.status, Mint)
                if (
                    s.task !in listOf("", "pull") &&
                        !(page == 6 && s.task == "gps") &&
                        !(page == 8 && s.task == "backup")
                )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val target =
                            mapOf("gps" to 6, "logs" to 3, "backup" to 8, "screen" to 7)[s.task]
                        Text(
                            if (s.task == "backup") s.backupStatus
                            else "Active · " + (target?.let { toolNames[it] } ?: s.task),
                            Modifier.weight(1f),
                            color = Mint,
                        )
                        if (target != null && page != target) {
                            IconButton(onClick = { go(target) }) {
                                Icon(
                                    Icons.Rounded.ChevronRight,
                                    contentDescription = "Open ${toolNames[target]}",
                                )
                            }
                        }
                        Action("Stop") { t.stop() }
                    }
            }
            if (page == 6) {
                LocationPanel(t, s)
                return@Column
            }
            if (page == 8) {
                Files(t, s)
                return@Column
            }
            if (page == 7 && s.task == "screen") {
                LiveDisplay(t, s, full, { full = !full })
                return@Column
            }
            Column(
                Modifier.align(Alignment.CenterHorizontally)
                    .widthIn(max = 920.dp)
                    .fillMaxWidth()
                    .verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (page < 0) {
                    Hero {
                        Text(
                            if (s.uid == null) "CONNECT YOUR IPHONE" else "ACTIVE DEVICE",
                            color = Mint,
                            letterSpacing = 1.5.sp,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (s.uid == null) {
                                if (s.saved.isEmpty()) "Start with USB" else "Reconnect iPhone"
                            } else s.name,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 24.sp,
                        )
                        if ((s.uid == null && s.status != initialStatus) || s.setup != null ||
                            s.status.startsWith("Unable") || s.status.startsWith("Reconnected to "))
                            Text(s.status, color = Muted)
                        if (s.reconnecting) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            TextButton(t::cancelPairedRetry) { Text("Stop reconnecting") }
                        } else if (s.uid != null && s.transport != "USB") {
                            TextButton(t::disconnect) { Text("Disconnect and stop Wi-Fi monitoring") }
                        } else if (s.canRetryPaired) {
                            OutlinedButton(t::retryPaired) { Text("Retry paired iPhone") }
                        }
                        if (s.uid != null) {
                            val info = s.reports["info"] as? JSONObject
                            val battery = s.reports["battery"] as? JSONObject
                            val charge =
                                (battery?.optJSONObject("IORegistry") ?: battery)?.optInt(
                                    "CurrentCapacity",
                                    -1,
                                )
                            if (info != null) {
                                val free = info.optLong("TotalDataAvailable", -1)
                                Text(
                                    "iOS " +
                                        info.optString("ProductVersion") +
                                        "   ·   " +
                                        info.optString("ProductType"),
                                    color = Muted,
                                )
                                val total = info.optLong("TotalDiskCapacity")
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    listOf("Battery", "Free space").forEachIndexed { i, title ->
                                        val ratio =
                                            if (i == 0) (charge ?: -1) / 100f
                                            else if (total > 0) free.toFloat() / total else -1f
                                        Column(
                                            Modifier.weight(1f)
                                                .background(
                                                    Ink.copy(alpha = .48f),
                                                    RoundedCornerShape(18.dp),
                                                )
                                                .clickable { go(if (i == 0) 1 else 0) }
                                                .padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                if (i == 0) Icons.Rounded.BatteryFull
                                                else Icons.Rounded.Storage,
                                                null,
                                                tint = if (i == 0) Mint else Color(0xffa6c5ff),
                                            )
                                            Text(
                                                if (ratio !in 0f..1f) "—"
                                                else if (i == 0) "$charge%" else bytes(free),
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 20.sp,
                                            )
                                            Text(title, color = Muted, fontSize = 12.sp)
                                            if (ratio in 0f..1f)
                                                LinearProgressIndicator(
                                                    progress = { ratio },
                                                    modifier = Modifier.fillMaxWidth(),
                                                    color = if (i == 0) Mint else Color(0xffa6c5ff),
                                                    trackColor = Panel,
                                                )
                                        }
                                    }
                                }
                            }
                        }
                        if (s.uid == null && s.saved.isEmpty()) ConnectionSteps()
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (s.uid == null || s.setup != null)
                                Button({ if (s.uid == null) t.scan() else t.checkSetup() }) {
                                    Text(if (s.uid == null) "Connect USB" else "Check setup")
                                }
                            TextButton({ advanced = !advanced }) {
                                Text(if (advanced) "Hide options" else "Advanced")
                            }
                        }
                    }
                    if (s.connectionDiagnostic != null || (advanced && s.developerDiagnostic != null)) {
                        CardBox {
                            Text("Connection diagnostics", fontWeight = FontWeight.Bold)
                            Text("Read-only details for the last connection. Nothing is sent outside the app.", color = Muted, style = MaterialTheme.typography.bodySmall)
                            s.connectionNetwork?.let { Text("Android default network: $it") }
                            s.connectionDiagnostic?.let { ConnectionReport("Basic connection", it) }
                            s.developerDiagnostic?.let { ConnectionReport("Developer service", it) }
                        }
                    }
                    if (s.setup != null) {
                        CardBox {
                            Text("Setup needs attention", fontWeight = FontWeight.Bold)
                            Text(s.setup!!, color = Muted)
                            Action("Troubleshoot now") { go(2) }
                            TextButton({ t.state.update { it.copy(setup = null) } }) {
                                Text("Continue with available tools")
                            }
                        }
                    }
                    if (advanced || (s.uid == null && s.saved.isNotEmpty())) {
                        CardBox {
                            Text("Devices", fontWeight = FontWeight.Bold)
                            Text("Modern wireless · RemotePairing", fontWeight = FontWeight.Medium)
                            Text(WirelessTransportPolicy.modernStatus, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(WirelessTransportPolicy.modernReason, color = Muted, style = MaterialTheme.typography.bodySmall)
                            Text(WirelessTransportPolicy.legacyStatus, color = Muted, style = MaterialTheme.typography.bodySmall)
                            s.saved.forEach { (uid, name) ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("$name · ${uid.takeLast(4)}", Modifier.weight(1f))
                                    TextButton({
                                        confirm =
                                            "Forget $name and remove its local pairing record?" to
                                                {
                                                    t.forget(uid)
                                                }
                                    }) {
                                        Text("Forget")
                                    }
                                }
                                DeviceIp(t, uid, name, s.customIps[uid], s.uid == uid && s.transport == "USB")
                                s.nearby.values.distinct().filterNot { it == s.customIps[uid] }.forEach { ip ->
                                    if (uid != s.uid || (s.transport != "USB" && !t.isConnectedTo(uid, ip)))
                                        Action("Legacy Wi-Fi · $name via $ip") { t.wifi(ip, uid) }
                                }
                            }
                            if (advanced) {
                                if (
                                    android.os.Build.VERSION.SDK_INT >= 37 &&
                                        t.checkSelfPermission(
                                            "android.permission.ACCESS_LOCAL_NETWORK"
                                        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                )
                                    Action("Allow local network") {
                                        localPermission.launch(
                                            "android.permission.ACCESS_LOCAL_NETWORK"
                                        )
                                    }
                                Action("Check USB cable") { t.scan() }
                                if (s.transport == "USB") TextButton(t::disconnect) { Text("Disconnect") }
                                Action("Enable Wi-Fi pairing") { t.command("wireless") }
                                Text("Disconnect USB after ${s.idle} idle minutes", color = Muted)
                                Slider(
                                    s.idle.toFloat(),
                                    { v ->
                                        t.state.update { it.copy(idle = v.toInt()) }
                                        t.prefs.edit().putInt("idle", v.toInt()).apply()
                                    },
                                    valueRange = 1f..60f,
                                    steps = 58,
                                    modifier = Modifier.semantics {
                                        contentDescription = "Disconnect after inactivity"
                                        stateDescription = "${s.idle} minutes"
                                    },
                                )
                            }
                        }
                    }
                    StudioCard(t, s)
                    ToolGrid(s, ::go)
                } else {

                    key(page, s.uid) {
                        ToolPage(page, t, s) { label, action -> confirm = label to action }
                    }
                }
                val sectionKeys =
                    when (page) {
                        0 -> listOf("info")
                        1 -> listOf("battery")
                        2 -> listOf("mode", "ddi", "images", "services")
                        3 -> listOf("diagnostics", "crashes")
                        4 -> listOf("apps", "processes")
                        5 -> listOf("monitor")
                        else -> emptyList()
                    }
                if (sectionKeys.any { s.reports.containsKey(it) }) {
                    var raw by remember(page, s.uid) { mutableStateOf(false) }
                    val report =
                        remember(raw, page, s.reports) {
                            if (!raw) ""
                            else
                                sectionKeys
                                    .mapNotNull { k ->
                                        s.reports[k]?.let { k.friendly() + "\n" + it.toString() }
                                    }
                                    .joinToString("\n\n")
                        }
                    val save =
                        rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
                            if (uri != null)
                                t.scope.launch(Dispatchers.IO) {
                                    runCatching {
                                            t.contentResolver.openOutputStream(uri)!!.use {
                                                it.write(report.toByteArray())
                                            }
                                        }
                                        .onFailure { t.message("Export failed") }
                                }
                        }
                    Column {
                        TextButton({ raw = !raw }) {
                            Text(if (raw) "Hide details" else "Technical details")
                        }
                        if (raw && report.length > 12000)
                            Text("Preview · Save for the complete report", color = Muted)
                        if (raw) Action("Save report") { save.launch("idevtools.txt") }
                        if (raw)
                            SelectionContainer {
                                Text(
                                    report.take(12000),
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
    s.switchTo?.let {
        Confirm(
            "Switch to $it?",
            "Stop ${s.task.ifEmpty{"current tasks"}} on ${s.name} and switch devices?",
            "Switch",
            t::cancelSwitch,
            { guarded { if (t.state.value.switchTo == it) t.switch() } },
        )
    }
    confirm?.let { (label, fn) ->
        Confirm("Confirm action", label, "Continue", { confirm = null }) {
            confirm = null
            fn()
        }
    }
}

@Composable
fun ToolPage(page: Int, t: Tools, s: State, ask: (String, () -> Unit) -> Unit) {
    fun run(c: String, a: String = "") = t.command(c, a)
    val reports = s.reports
    if (page == 6) {
        Column(Modifier.height(640.dp)) { LocationPanel(t, s) }
        return
    }
    CardBox {
        if (s.uid == null && page in 0..5) {
            BadgeIcon(Icons.Rounded.PhoneIphone, Mint)
            Text("Connect an iPhone", style = MaterialTheme.typography.titleLarge)
            Text(
                "Unlock a paired iPhone on the same Wi-Fi network or attach it by USB.",
                color = Muted,
            )
        } else
            when (page) {
                0 -> {
                    Device(reports["info"] as? JSONObject)
                    Action("Refresh") { run("info") }
                }
                1 -> {
                    (reports["battery"] as? JSONObject)?.let { Battery(it) }
                    Action("Refresh battery") { run("battery") }
                }
                2 -> {
                    DeveloperChecks(reports)
                    if ("mode" !in reports) Action("Check Developer Mode") { run("mode") }
                    if ((reports["mode"] as? JSONObject)?.optBoolean("Developer Mode") != true)
                        Action("Reveal Developer Mode on iPhone") { run("reveal") }
                    if ("images" !in reports) Action("Check mounted images") { run("images") }
                    if ("ddi" !in reports) Action("Check installed developer image") { run("ddi") }
                    if ((reports["ddi"] as? JSONObject)?.optBoolean("Installed") != true)
                        Action("Prepare developer image") {
                            ask(
                                "Download the Cryptex image from doronz88/DeveloperDiskImage, cache it and request Apple personalization for ${s.name}?"
                            ) {
                                run("install")
                            }
                        }
                    if ("services" !in reports) Action("Discover services") { run("services") }
                    (reports["services"] as? JSONArray)?.let {
                        Directory(it, "services") { _, _ -> }
                    }
                    if (s.setup != null) Action("Retry setup") { t.checkSetup() }
                }
                3 -> {
                    var section by rememberSaveable {
                        mutableStateOf(if (s.task == "logs") "Logs" else "System")
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (item in listOf("System", "Crashes", "Logs")) FilterChip(
                            section == item,
                            { section = item },
                            { Text(item) },
                        )
                    }
                    when (section) {
                        "System" -> {
                            (reports["diagnostics"] as? JSONObject)?.let { SystemChecks(it) }
                            TextButton({ run("diagnostics") }) { Text("Refresh diagnostics") }
                        }
                        "Crashes" -> {
                            if ("crashes" !in reports) Action("Load reports") { run("crashes") }
                            var selected by remember { mutableStateOf<String?>(null) }
                            if (selected != null) {
                                BackHandler { selected = null }
                                TextButton({ selected = null }) { Text("‹ All reports") }
                                Text(selected!!, color = Muted)
                                if (!s.busy)
                                    (reports["report"] as? String)?.let { CrashSummary(it) }
                            } else
                                (reports["crashes"] as? JSONArray)?.let {
                                    Directory(it, "crashes") { id, _ ->
                                        if (!s.busy) {
                                            selected = id
                                            run("report", id)
                                        }
                                    }
                                }
                        }
                        else -> {
                            if (s.task != "logs")
                                Button(
                                    { t.loop("logs") },
                                    enabled = s.uid != null && s.task.isEmpty(),
                                ) {
                                    Text("Start live logs")
                                }
                            if (s.recentLogs.isNotEmpty()) LogConsole(s.recentLogs)
                        }
                    }
                }
                4 -> {
                    var kind by rememberSaveable { mutableStateOf("apps") }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (option in listOf("apps", "processes")) FilterChip(
                            kind == option,
                            {
                                kind = option
                                run(option)
                            },
                            { Text(if (option == "apps") "Installed" else "Running") },
                        )
                        TextButton({ run(kind) }) { Text("Refresh") }
                    }
                    (reports[kind] as? JSONArray)?.let {
                        Directory(it, kind) { id, title ->
                            if (kind == "apps") run("launch", id)
                            else ask("Close $title on ${s.name}?") { run("close", id) }
                        }
                    }
                }
                5 -> {

                    (reports["monitor"] as? JSONObject)?.let { Performance(it) }
                        ?: Text(
                            "CPU and memory samples appear here while this screen is open.",
                            color = Muted,
                        )
                    Text("Processes", style = MaterialTheme.typography.titleLarge)
                    (reports["processes"] as? JSONArray)?.let {
                        Directory(it, "processes") { id, name ->
                            ask("Close $name?") { run("close", id) }
                        }
                    }
                }

                7 -> ScreenPanel(t, s)
                9 -> {
                    BadgeIcon(Icons.Rounded.PowerSettingsNew, Color(0xffffb994))
                    Text(
                        s.name.ifBlank { "Power controls" },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        "Save your work first. Either action will disconnect this session.",
                        color = Muted,
                    )
                    PairStats(
                        "Connection",
                        s.transport.ifBlank { "Offline" },
                        "Active task",
                        s.task.ifBlank { "None" },
                    )
                    if (s.task.isNotEmpty())
                        Text(
                            "Stop the active task before restarting or shutting down.",
                            color = Muted,
                        )
                    if (s.uid == null || s.task.isNotEmpty() || s.busy) return@CardBox
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            { ask("Restart ${s.name} now?") { run("restart") } },
                        ) {
                            Icon(Icons.Rounded.RestartAlt, null)
                            Text(" Restart")
                        }
                        OutlinedButton(
                            {
                                ask(
                                    "Shut down ${s.name}? Turn it on again using the iPhone's side button."
                                ) {
                                    run("shutdown")
                                }
                            },
                        ) {
                            Text("Shut down", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
    }
}

@Composable
private fun ConnectionReport(label: String, diagnostic: ConnectionDiagnostic) {
    Text(label, fontWeight = FontWeight.Medium)
    Text(diagnostic.brief, color = if (diagnostic.outcome == "ok") Muted else MaterialTheme.colorScheme.error)
    diagnostic.endpoint?.let { Text("Last endpoint: $it", color = Muted) }
    diagnostic.localEndpoint?.let { Text("Socket source: $it", color = Muted) }
    if (diagnostic.elapsedMs > 0) Text("Elapsed: ${diagnostic.elapsedMs} ms", color = Muted)
    diagnostic.heartbeatLabel?.let { Text(it, color = Muted) }
    diagnostic.guidance?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun DeviceIp(t: Tools, uid: String, name: String, saved: String?, usb: Boolean) {
    var editing by rememberSaveable(uid) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (saved != null && !usb) {
            OutlinedButton({ t.wifi(saved, uid) }, Modifier.weight(1f)) { Text("Legacy IP · $saved") }
        }
        TextButton({ editing = true }) {
            Text(if (saved == null) "Legacy IP" else if (usb) "Edit IP · $saved" else "Edit IP")
        }
    }
    if (!editing) return
    var value by rememberSaveable(uid, saved) { mutableStateOf(saved.orEmpty()) }
    val ip = value.trim()
    val valid = validDeviceIp(ip)
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("Legacy IP · $name") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Enter the iPhone’s IPv4 address on a network that permits the legacy wireless service. VPN reachability is not a guarantee of iOS service access. The address is saved for reconnection; USB takes priority.")
                OutlinedTextField(
                    value, { value = it }, singleLine = true,
                    label = { Text("IPv4 address") },
                    placeholder = { Text("100.64.0.12") },
                    isError = ip.isNotEmpty() && !valid,
                    supportingText = {
                        if (ip.isNotEmpty() && !valid) Text("Use four numbers from 0 to 255 without a port.")
                    },
                )
                if (saved != null) TextButton({
                    t.setDeviceIp(uid, null)
                    editing = false
                }) { Text("Remove saved IP") }
            }
        },
        confirmButton = {
            Button({
                t.setDeviceIp(uid, ip)
                editing = false
            }, enabled = valid) { Text(if (usb) "Save" else "Save & connect") }
        },
        dismissButton = { TextButton({ editing = false }) { Text("Cancel") } },
    )
}

@Composable
private fun ConnectionSteps() {
    listOf(
        "Unlock your iPhone and connect it with a USB data cable.",
        "Allow USB access on Android, then tap Trust on the iPhone.",
    ).forEachIndexed { index, step ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${index + 1}.", color = Mint, fontWeight = FontWeight.Bold)
            Text(step, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ShellNotice(message: String, tone: Color) {
    Text(
        message,
        Modifier.fillMaxWidth()
            .heightIn(max = 84.dp)
            .background(tone.copy(alpha = .09f), RoundedCornerShape(12.dp))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = tone,
        style = MaterialTheme.typography.bodyMedium,
    )
}
