package dev.idev

import android.graphics.BitmapFactory
import android.util.Xml
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.*
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import org.xmlpull.v1.XmlPullParser

@Composable
fun ScreenPanel(t: Tools, s: State) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BadgeIcon(Icons.Rounded.ScreenShare, Mint)
        Column {
            Text(
                s.name.ifBlank { "No iPhone connected" },
                style = MaterialTheme.typography.titleLarge,
            )
            Text("Live video  ·  Touch  ·  Keyboard", color = Muted)
        }
    }
    Button(
        t::startDisplay,
        Modifier.fillMaxWidth(),
        enabled = s.uid != null && !s.busy && s.task.isEmpty(),
    ) {
        Icon(Icons.Rounded.PlayArrow, null)
        Text(" Start sharing")
    }
    PairStats("Transport", s.transport.ifEmpty { "Offline" }, "Stream", "Native HEVC")
    Text("Use the camera icon to switch to screenshots during a session.", color = Muted)
    HorizontalDivider()
    TextButton({ t.command("screen") }, enabled = s.uid != null) {
        Icon(Icons.Rounded.Screenshot, null)
        Text(" Capture a still image")
    }
    val bytes = s.image ?: return
    val bmp = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } ?: return
    Image(
        bmp.asImageBitmap(),
        "iPhone display",
        Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height),
    )
    val save =
        rememberLauncherForActivityResult(CreateDocument("image/png")) { uri ->
            if (uri != null)
                t.scope.launch(Dispatchers.IO) {
                    runCatching {
                            t.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                        }
                        .onFailure { t.message("Save failed") }
                }
        }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${bmp.width} × ${bmp.height}", Modifier.weight(1f), color = Muted)
        TextButton({ t.state.update { it.copy(image = null) } }) { Text("Discard") }
        FilledTonalButton({ save.launch("iphone.png") }) { Text("Save capture") }
    }
}

@Composable
fun Keyboard(t: Tools, s: State) {
    var input by remember { mutableStateOf("") }
    val strokes = remember(input) { runCatching { keyStrokes(input) }.getOrNull() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            input,
            { input = it.take(100) },
            Modifier.weight(1f),
            label = { Text("US keyboard · ${input.length}/100") },
            singleLine = true,
            isError = input.isNotEmpty() && strokes == null,
            supportingText =
                if (input.isNotEmpty() && strokes == null)
                    ({ Text("Use basic US keyboard characters") })
                else null,
        )
        IconButton(
            {
                t.command("type", strokes.toString())
                input = ""
            },
            enabled = input.isNotEmpty() && strokes != null && !s.busy,
        ) {
            Icon(Icons.Rounded.Send, "Send text")
        }
        IconButton({ t.command("key", "40") }, enabled = !s.busy) {
            Icon(Icons.Rounded.KeyboardReturn, "Return")
        }
        IconButton({ t.command("key", "42") }, enabled = !s.busy) {
            Icon(Icons.Rounded.Backspace, "Delete")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColumnScope.LocationPanel(
    t: Tools,
    s: State,
    draft: RouteDraft = t.draft,
    mapModifier: Modifier = Modifier,
) {
    var pin by draft.pin
    var path by draft.path
    var speed by draft.speed

    var manual by remember { mutableStateOf(false) }
    var saved by remember {
        mutableStateOf(
            t.prefs.getStringSet("points", emptySet()).orEmpty().associateWith { it } +
                t.prefs.all
                    .filterKeys { it.startsWith("place:") }
                    .mapKeys { it.key.removePrefix("place:") }
                    .mapValues { it.value.toString() }
        )
    }
    val active = s.task == "gps"
    val canSend = s.uid != null && !s.busy && s.task.isEmpty()
    val live = if (active) s.routePosition?.let(Geo::parse) else null
    var routing by draft.routing
    var streets by draft.streets
    var matched by draft.matched
    var retry by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf(false) }
    val needsStreet = routing && streets && path.size >= 2
    val snapped = matched?.takeIf { it.stops == path }?.line
    val geometry = if (!routing) emptyList() else if (needsStreet) snapped.orEmpty() else path
    val plan =
        remember(geometry, speed) {
            if (geometry.size >= 2) Journey(geometry, speed.toDouble()) else null
        }
    var routes by remember {
        mutableStateOf(
            t.prefs.all.filterKeys { it.startsWith("trip:") }.mapValues { it.value.toString() }
        )
    }
    var saveName by remember { mutableStateOf("") }
    var saving by remember(routing) { mutableStateOf(false) }
    val info = s.reports["info"] as? org.json.JSONObject
    val fix =
        info?.optJSONObject("CurrentLocation")?.let { d ->
            runCatching { Geo(d.getDouble("Latitude"), d.getDouble("Longitude")) }.getOrNull()
        }
    LaunchedEffect(s.uid, fix) {
        if (!active && path.isEmpty() && !draft.selected.value) {
            val last =
                runCatching { t.prefs.getString("lastPin", null)?.let(Geo::parse) }.getOrNull()
            val center = fix ?: last
            if (center != null) {
                pin = center
                draft.selected.value = true
            }
        }
    }
    LaunchedEffect(pin, draft.selected.value) {
        if (draft !== t.draft) return@LaunchedEffect
        if (draft.selected.value && pin != fix)
            t.prefs.edit().putString("lastPin", pin.toString()).apply()
    }
    LaunchedEffect(needsStreet, path, retry) {
        error = false
        if (!needsStreet || snapped != null) return@LaunchedEffect
        val stops = path
        if (stops.size > 80) return@LaunchedEffect
        delay(550)
        try {
            val line = roadsFor(stops)
            if (stops == path) matched = SavedTrip(stops, speed, true, line)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = true
        }
    }
    var pane by remember(routing, active) { mutableStateOf("") }
    val stopsScroll = rememberLazyListState()
    val chosen = draft.selected.value
    fun place(g: Geo) {
        if (active) return
        pin = g
        draft.selected.value = true
        if (routing && path.lastOrNull() != g) path = path + g
    }
    val fitPath = if (geometry.isEmpty() && routing) path else geometry
    val summary =
        when {
            !routing ->
                if (chosen) "%.5f, %.5f".format(java.util.Locale.US, pin.lat, pin.lon)
                else "Tap the map to drop a pin"
            path.isEmpty() -> "Tap to set a starting point"
            path.size == 1 -> "Tap to add a destination"
            path.size > 80 && streets -> "Use direct mode above 80 stops"
            error -> "Road route unavailable"
            plan == null -> "Finding roads…"
            else -> distanceLabel(plan.distance) + "   ·   " + travelTime(plan.lastIndex)
        }
    val map: @Composable (Modifier) -> Unit = { mod ->
        Box(mod) {
            Atlas(
                pin,
                fitPath,
                live,
                if (routing) path else emptyList(),
                chosen,
                routing,
                draft.viewport,
                mapModifier.fillMaxSize(),
                ::place,
            )
            if (routing && !active && path.isNotEmpty()) {
                FilledTonalButton(
                    {
                        path = path.dropLast(1)
                        path.lastOrNull()?.let { pin = it }
                    },
                    Modifier.align(Alignment.TopStart).padding(10.dp),
                    colors =
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = Ink,
                            contentColor = Mint,
                        ),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Rounded.Undo, null, Modifier.size(18.dp))
                    Text(" Undo")
                }
            }
        }
    }
    val controls: @Composable (Modifier) -> Unit = { mod ->
        Column(
            mod.background(Panel, RoundedCornerShape(24.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BadgeIcon(
                    if (active) Icons.Rounded.Navigation
                    else if (routing) Icons.Rounded.Route else Icons.Rounded.Place,
                    Mint,
                )
                Column(
                    Modifier.weight(1f).clickable(enabled = !active) {
                        pane = if (routing) "Stops" else "Coordinates"
                    }
                ) {
                    Text(
                        when {
                            active && s.uid == null -> "iPhone disconnected"
                            active && s.paused -> "Paused"
                            active -> "Simulating · $speed km/h"
                            routing -> "${path.size} stops · $speed km/h"
                            chosen -> "Selected location"
                            else -> "Single location"
                        },
                        color = Mint,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                        summary,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (!active)
                    IconButton({ pane = "Saved" }) {
                        Icon(Icons.Rounded.Bookmarks, "Saved locations and routes", tint = Mint)
                    }
            }
            if (active) {
                RoutePlaybackProgress(s, plan?.lastIndex)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (routing) {
                        GpsKey(
                            Icons.Rounded.AltRoute,
                            if (streets) "Roads" else "Direct",
                            streets,
                        ) {
                            streets = !streets
                        }
                        GpsKey(Icons.Rounded.Speed, "Speed") { pane = "Speed" }
                        GpsKey(Icons.Rounded.FormatListNumbered, "Stops") { pane = "Stops" }
                        GpsKey(Icons.Rounded.MoreHoriz, "More") { pane = "More" }
                    } else {
                        GpsKey(Icons.Rounded.MyLocation, "Coordinates") { pane = "Coordinates" }
                        GpsKey(Icons.Rounded.Gamepad, "Joystick") { pane = "Joystick" }
                        GpsKey(Icons.Rounded.FileOpen, "GPX") { pane = "More" }
                    }
                }
                if (error && needsStreet) TextButton({ retry++ }) { Text("Retry road routing") }
            }
            if (active) RoutePlaybackButtons(s, t::toggleRoutePause, t::stop)
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    { t.command("clear") },
                    Modifier.heightIn(min = 50.dp),
                    enabled = canSend,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    Icon(Icons.Rounded.RestartAlt, null, Modifier.size(19.dp))
                    Text(" Reset")
                }
                Button(
                    {
                        if (routing) plan?.let { t.loop("gps", it) }
                        else t.command("gps", pin.toString())
                    },
                    Modifier.weight(1f).heightIn(min = 50.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    enabled = canSend && if (routing) plan != null && plan.distance > 0 else chosen,
                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
                ) {
                    Icon(Icons.Rounded.PlayArrow, null)
                    Text(
                        when {
                            s.uid == null -> "Connect iPhone"
                            routing -> "Start route"
                            else -> "Simulate here"
                        },
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
    val mode: @Composable () -> Unit = {
        if (!active) MapModeSelector(routing) { routing = it }
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(bottom = 6.dp)) {
        if (maxWidth >= 620.dp && maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                map(Modifier.weight(1f).fillMaxHeight())
                Column(
                    Modifier.width(minOf(362.dp, this@BoxWithConstraints.maxWidth * .49f))
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    mode()
                    controls(Modifier.fillMaxWidth())
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                mode()
                map(Modifier.weight(1f).fillMaxWidth())
                controls(
                    Modifier.fillMaxWidth()
                        .heightIn(max = this@BoxWithConstraints.maxHeight * .56f)
                        .verticalScroll(rememberScrollState())
                )
            }
        }
    }
    if (pane.isNotEmpty())
        ModalBottomSheet(
            onDismissRequest = { pane = "" },
            containerColor = Panel,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when (pane) {
                            "Saved" -> if (routing) "Saved routes" else "Saved pins"
                            "More" -> "Route tools"
                            "Speed" -> "Travel speed"
                            else -> pane
                        },
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton({ pane = "" }) { Icon(Icons.Rounded.Close, "Close") }
                }
                if (!active && pane == "Saved") {
                    if ((if (routing) routes else saved).isEmpty())
                        Text(
                            "Save this ${if(routing)"route" else "pin"} here for next time.",
                            color = Muted,
                        )
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            { saving = !saving },
                            enabled = if (routing) plan != null else draft.selected.value,
                        ) {
                            Text(
                                if (saving) "Cancel" else if (routing) "Save route" else "Save pin"
                            )
                        }
                        for ((name, encoded) in if (routing) routes else saved) {
                            InputChip(
                                false,
                                {
                                    if (routing) {
                                        val trip = SavedTrip.decode(encoded)
                                        path = trip.stops
                                        speed = trip.speed
                                        streets = trip.roads
                                        matched = if (trip.roads) trip else null
                                        pin = path.first()
                                    } else pin = Geo.parse(encoded)
                                    draft.selected.value = true
                                    pane = ""
                                },
                                { Text(if (routing) name.removePrefix("trip:") else name) },
                                trailingIcon = {
                                    Text(
                                        " × ",
                                        Modifier.clickable {
                                            if (routing) {
                                                routes = routes - name
                                                t.prefs.edit().remove(name).apply()
                                            } else {
                                                saved = saved - name
                                                t.prefs
                                                    .edit()
                                                    .remove("place:" + name)
                                                    .putStringSet(
                                                        "points",
                                                        t.prefs
                                                            .getStringSet("points", emptySet())
                                                            .orEmpty() - name,
                                                    )
                                                    .apply()
                                            }
                                        },
                                    )
                                },
                            )
                        }
                    }
                    if (saving) {
                        val key = saveName.trim()
                        OutlinedTextField(
                            saveName,
                            { saveName = it.take(40) },
                            Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Preset name") },
                            trailingIcon = {
                                TextButton(
                                    {
                                        if (routing) {
                                            val trip =
                                                SavedTrip(
                                                        path,
                                                        speed,
                                                        streets,
                                                        if (streets) geometry else emptyList(),
                                                    )
                                                    .encode()
                                            routes = routes + ("trip:" + key to trip)
                                            t.prefs.edit().putString("trip:" + key, trip).apply()
                                        } else {
                                            saved = saved + (key to pin.toString())
                                            t.prefs
                                                .edit()
                                                .putString("place:" + key, pin.toString())
                                                .apply()
                                        }
                                        saving = false
                                        saveName = ""
                                    },
                                    enabled =
                                        key.isNotEmpty() &&
                                            (if (routing) plan != null && "trip:" + key !in routes
                                            else key !in saved),
                                ) {
                                    Text("Save")
                                }
                            },
                        )
                    }
                }
                if (!active && (pane == "Coordinates" || pane == "More")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (draft.selected.value)
                                "%.5f, %.5f".format(java.util.Locale.US, pin.lat, pin.lon)
                            else "No pin selected",
                            Modifier.weight(1f),
                            color = Mint,
                        )
                        if (pane != "Coordinates")
                            TextButton({ manual = !manual }) {
                                Text(if (manual) "Done" else "Coordinates")
                            }
                    }
                    if (manual || pane == "Coordinates") {
                        var lat by remember(pin) { mutableStateOf(pin.lat.toString()) }
                        var lon by remember(pin) { mutableStateOf(pin.lon.toString()) }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                lat,
                                { lat = it },
                                Modifier.weight(1f),
                                label = { Text("Latitude") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                lon,
                                { lon = it },
                                Modifier.weight(1f),
                                label = { Text("Longitude") },
                                singleLine = true,
                            )
                        }
                        val point =
                            runCatching {
                                    Geo(
                                        lat.trim().replace(',', '.').toDouble(),
                                        lon.trim().replace(',', '.').toDouble(),
                                    )
                                }
                                .getOrNull()
                        TextButton(
                            {
                                pin = point!!
                                draft.selected.value = true
                                if (routing) path = path + pin
                                manual = false
                                pane = ""
                            },
                            enabled = point != null,
                        ) {
                            Text(if (routing) "Add coordinates" else "Move pin")
                        }
                    }
                }
                if (routing) {
                    if (pane == "Stops" && path.isEmpty())
                        Text("Tap on the map to add stops.", color = Muted)
                    if (path.isNotEmpty() && !active && pane == "Stops") {
                        fun moveStop(from: Int, to: Int) {
                            path = path.toMutableList().apply { add(to, removeAt(from)) }
                        }
                        LazyColumn(
                            Modifier.fillMaxWidth().heightIn(max = 320.dp),
                            state = stopsScroll,
                        ) {
                            itemsIndexed(path) { i, stop ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${i + 1}   %.5f, %.5f".format(java.util.Locale.US, stop.lat, stop.lon),
                                        Modifier.weight(1f)
                                            .clickable {
                                                pin = stop
                                                pane = ""
                                            }
                                            .padding(vertical = 10.dp),
                                    )
                                    IconButton({ moveStop(i, i - 1) }, enabled = i > 0) {
                                        Icon(Icons.Rounded.ArrowUpward, "Move stop ${i + 1} earlier")
                                    }
                                    IconButton({ moveStop(i, i + 1) }, enabled = i < path.lastIndex) {
                                        Icon(Icons.Rounded.ArrowDownward, "Move stop ${i + 1} later")
                                    }
                                    IconButton({ path = path.toMutableList().apply { removeAt(i) } }) {
                                        Icon(Icons.Rounded.DeleteOutline, "Remove stop ${i + 1}")
                                    }
                                }
                            }
                        }
                        FlowRow {
                            TextButton({ path = path.reversed() }) { Text("Reverse") }
                            ClearRouteDraftButton(path) {
                                path = emptyList()
                                pane = ""
                            }
                        }
                    }
                    if (!active && pane == "Speed") {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for ((name, v) in
                                mapOf(
                                    "Walk" to 5,
                                    "Run" to 10,
                                    "Cycle" to 20,
                                    "Drive" to 50,
                                    "Train" to 120,
                                )) FilterChip(speed == v, { speed = v }, { Text(name) })
                        }
                        Text(
                            "Speed   $speed km/h" +
                                (plan?.let { "   ·   ${it.lastIndex/60}m ${it.lastIndex%60}s" }
                                    ?: ""),
                            color = Mint,
                        )
                        Slider(speed.toFloat(), { speed = it.roundToInt() }, valueRange = 1f..180f)
                    }
                }
                if (pane == "Joystick" || pane == "More") {
                    if (pane == "Joystick" && draft.selected.value) {
                        Text("Tap the pad to nudge the simulated location.", color = Muted)
                        val y = pin.lat
                        val x = pin.lon
                        fun move(a: Double, b: Double) {
                            pin = Geo(a, b)
                        }
                        Canvas(
                            Modifier.size(112.dp).align(Alignment.CenterHorizontally).pointerInput(
                                x,
                                y,
                            ) {
                                detectTapGestures { p ->
                                    val a =
                                        (y - (p.y / size.height - .5) * .002).coerceIn(-90.0, 90.0)
                                    val b =
                                        (x + (p.x / size.width - .5) * .002).coerceIn(-180.0, 180.0)
                                    move(a, b)
                                    if (canSend) t.command("gps", "[$a,$b]")
                                }
                            }
                        ) {
                            drawCircle(Muted.copy(alpha = .22f))
                            drawCircle(Mint, 18f)
                            drawLine(Mint, Offset(center.x, 0f), Offset(center.x, size.height), 2f)
                            drawLine(Mint, Offset(0f, center.y), Offset(size.width, center.y), 2f)
                        }
                    }
                    val load =
                        rememberLauncherForActivityResult(OpenDocument()) { uri ->
                            if (uri != null)
                                t.scope.launch {
                                    runCatching {
                                            withContext(Dispatchers.IO) {
                                                val points = mutableListOf<String>()
                                                t.contentResolver.openInputStream(uri)!!.use { input
                                                    ->
                                                    val parser = Xml.newPullParser()
                                                    parser.setInput(input, null)
                                                    while (
                                                        parser.next() != XmlPullParser.END_DOCUMENT
                                                    ) {
                                                        if (
                                                            parser.eventType ==
                                                                XmlPullParser.START_TAG &&
                                                                parser.name in
                                                                    setOf("trkpt", "rtept")
                                                        ) {
                                                            val a =
                                                                parser
                                                                    .getAttributeValue(null, "lat")
                                                                    .toDouble()
                                                            val b =
                                                                parser
                                                                    .getAttributeValue(null, "lon")
                                                                    .toDouble()
                                                            require(
                                                                a in -90.0..90.0 &&
                                                                    b in -180.0..180.0 &&
                                                                    points.size < 100000
                                                            )
                                                            points.add("[$a,$b]")
                                                        }
                                                    }
                                                }
                                                check(points.isNotEmpty())
                                                points
                                            }
                                        }
                                        .onSuccess {
                                            streets = false
                                            routing = true
                                            draft.selected.value = true
                                            matched = null
                                            path = it.map(Geo::parse)
                                            pin = path.first()
                                            pane = ""
                                        }
                                        .onFailure {
                                            t.message(
                                                "Choose a GPX track or route with valid coordinates."
                                            )
                                        }
                                }
                        }
                    if (pane == "Joystick" && !chosen) Text("Choose a pin on the map first.")
                    if (pane == "More")
                        Text(
                            "Import a GPX track or route to follow its points offline.",
                            color = Muted,
                        )
                    if (pane == "More") Action("Import GPX") { load.launch(arrayOf("*/*")) }
                }
            }
        }
}

class RouteDraft {
    val pin = mutableStateOf(Geo(0.0, 0.0))
    internal val viewport = AtlasViewport(pin.value)
    val selected = mutableStateOf(false)
    val routing = mutableStateOf(false)
    val streets = mutableStateOf(true)
    val matched = mutableStateOf<SavedTrip?>(null)
    val path = mutableStateOf<List<Geo>>(emptyList())
    val speed = mutableIntStateOf(5)
}

/** Clear a draft only after confirmation, without affecting the active iPhone connection. */
@Composable
internal fun ClearRouteDraftButton(stops: List<Geo>, clear: () -> Unit) {
    var confirming by remember(stops) { mutableStateOf(false) }
    TextButton(onClick = { confirming = true }, enabled = stops.isNotEmpty()) { Text("Clear route") }
    if (confirming) {
        Confirm(
            "Clear route?",
            if (stops.size == 1) "Remove this stop from the route draft?"
            else "Remove all ${stops.size} stops from the route draft?",
            "Clear stops",
            { confirming = false },
        ) {
            confirming = false
            clear()
        }
    }
}

/** Keeps the mode choice accessible without relying on the selected color. */
@Composable
internal fun MapModeSelector(routing: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectableGroup()
            .background(Panel, RoundedCornerShape(24.dp)).padding(4.dp),
    ) {
        listOf("Single pin", "Waypoints").forEachIndexed { index, title ->
            val routeMode = index == 1
            val on = routing == routeMode
            Surface(
                selected = on,
                onClick = { if (!on) change(routeMode) },
                modifier = Modifier.weight(1f).semantics { role = Role.Tab },
                shape = RoundedCornerShape(24.dp),
                color = if (on) Mint else Panel,
                contentColor = if (on) Ink else Muted,
            ) {
                Row(
                    Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (routeMode) Icons.Rounded.Route else Icons.Rounded.Place,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(title, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private fun distanceLabel(m: Double) =
    if (m < 1000) "${m.roundToInt()} m" else "%.2f km".format(m / 1000)

internal fun travelTime(n: Int) =
    when {
        n >= 3600 -> "${n/3600}h ${n/60%60}m"
        n >= 60 -> "${n/60}m ${n%60}s"
        else -> "${n}s"
    }

@Composable
private fun RowScope.GpsKey(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    highlight: Boolean = false,
    open: () -> Unit,
) {
    Surface(
        onClick = open,
        modifier = Modifier.weight(1f),
        color = if (highlight) Mint.copy(alpha = .14f) else Ink,
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            Modifier.padding(vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                icon,
                null,
                tint = if (highlight) Mint else Color.White,
                modifier = Modifier.size(21.dp),
            )
            Text(
                title,
                color = if (highlight) Mint else Muted,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }
}
