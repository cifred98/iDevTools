package dev.idev.studio

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.*
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch

private val lime = Color(0xffadf681)
private val ink = Color(0xff101311)
private val muted = Color(0xffb3c1b6)
private val panel = Color(0xff1d2420)

class Editor : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val studio = (application as StudioHost).studio
        setContent {
            MaterialTheme(
                colorScheme =
                    darkColorScheme(
                        primary = lime,
                        onPrimary = ink,
                        surface = ink,
                        background = ink,
                        surfaceContainer = panel,
                    )
            ) {
                DisposableEffect(studio.busy) {
                    if (studio.busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                }
                Surface(Modifier.fillMaxSize()) { Workspace(studio) }
            }
        }
    }

    @Composable
    private fun Workspace(s: Studio) {
        var tab by rememberSaveable { mutableIntStateOf(if (s.ready) 0 else 2) }
        var expanded by rememberSaveable { mutableStateOf(false) }
        var largeEditorText by rememberSaveable { mutableStateOf(false) }
        val focusMode = tab == 0 && expanded
        BackHandler(focusMode) { expanded = false }
        var latest by remember { mutableStateOf<Release?>(null) }
        var check by remember { mutableIntStateOf(0) }
        var unavailable by remember { mutableStateOf(false) }
        LaunchedEffect(tab, check) {
            if (tab == 2) {
                unavailable = false
                latest = runCatching { checkRelease() }.getOrNull()
                unavailable = latest == null
            }
        }
        var diagnostics by remember { mutableStateOf(false) }
        var manual by rememberSaveable { mutableStateOf(false) }
        var sign by remember { mutableStateOf(false) }
        var incoming by remember { mutableStateOf<Uri?>(null) }
        val pickSdk =
            rememberLauncherForActivityResult(OpenDocument()) { uri ->
                if (uri != null)
                    s.runJob("Opening Xcode…") { s.read(uri).use { s.extract(it, latest) } }
            }
        val pickKey =
            rememberLauncherForActivityResult(OpenDocument()) { if (it != null) s.identity = it }
        val pickProfile =
            rememberLauncherForActivityResult(OpenDocument()) { if (it != null) s.profile = it }
        val pickSource = rememberLauncherForActivityResult(OpenDocument()) { incoming = it }
        val saveSource =
            rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
                if (uri != null) s.save(uri) { it.write(s.source.toByteArray()) }
            }
        val saveUnsigned =
            rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
                if (uri != null) s.save(uri) { s.exportIpa(false, it) }
            }
        val saveSigned =
            rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
                if (uri != null) s.save(uri) { s.exportIpa(true, it) }
            }
        val all = arrayOf("*/*")
        val enabled = !s.busy
        val device by (application as StudioHost).studioDevice.collectAsState(initial = null)
        val saved = s.provision.saved()
        val autoSign = saved?.usable(device) == true
        Column(
            Modifier.safeDrawingPadding().imePadding().padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!focusMode) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton({ finish() }) { Text("‹ Back") }
                    Text(
                        "Developer Studio",
                        Modifier.weight(1f),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (s.ready) "iOS  ·  ARM64" else "SETUP",
                        color = lime,
                        fontSize = 11.sp,
                        letterSpacing = 1.sp,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("Source", "Signing", "SDK", "App Store").forEachIndexed { index, name ->
                        FilterChip(tab == index, { tab = index }, { Text(name) })
                    }
                }
            }
            if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val showStatus = s.status.isNotEmpty() && (!focusMode || s.error)
            val showLog = s.log.isNotEmpty() && (!focusMode || s.error)
            if (showStatus || showLog)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showStatus)
                        Text(
                            s.status,
                            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            fontSize = 14.sp,
                            color = if (s.error) MaterialTheme.colorScheme.error else lime,
                        )
                    if (showLog) TextButton({ diagnostics = true }) { Text("Build log") }
                }
            when (tab) {
                3 -> {
                    var links by rememberSaveable { mutableStateOf(false) }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(!links, { links = false }, { Text("Encrypted IPAs") })
                        FilterChip(links, { links = true }, { Text("Listing links") })
                    }
                    if (links) AppStoreLinks() else StorePanel(s)
                }
                0 -> {
                    ProjectToolbar(
                        s,
                        enabled,
                        { pickSource.launch(all) },
                        { saveSource.launch(s.path.substringAfterLast('/')) },
                        focusMode,
                        { expanded = it },
                        largeEditorText,
                        { largeEditorText = !largeEditorText },
                    )
                    key(s.github, s.path) {
                        OutlinedTextField(
                            s.source,
                            { s.edit(it, s.bundle) },
                            Modifier.weight(1f).fillMaxWidth(),
                            readOnly = !enabled,
                            label = { Text("Source editor") },
                            supportingText = if (focusMode) null else ({
                                Text(if (enabled) "Edits are saved in Studio. Export a copy from File options."
                                    else "Editing is paused while Studio is working.")
                            }),
                            visualTransformation = SwiftColors,
                            keyboardOptions =
                                androidx.compose.foundation.text.KeyboardOptions(
                                    autoCorrectEnabled = false
                                ),
                            textStyle =
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = if (largeEditorText) 20.sp else 14.sp,
                                    lineHeight = if (largeEditorText) 29.sp else 21.sp,
                                    color = Color(0xffe6f4eb),
                                ),
                            colors =
                                OutlinedTextFieldDefaults.colors(
                                    unfocusedContainerColor = panel,
                                    focusedContainerColor = panel,
                                ),
                        )
                    }
                    if (!focusMode) {
                        OutlinedTextField(
                            s.bundle,
                            { s.edit(s.source, it) },
                            Modifier.fillMaxWidth(),
                            singleLine = true,
                            readOnly = !enabled,
                            label = { Text("Bundle identifier") },
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                {
                                    if (!s.ready) tab = 2
                                    else
                                        s.runJob("Building…") {
                                            s.compile()
                                            if (autoSign) s.provision.useSaved(device)
                                            else "Built ${s.title} · unsigned"
                                        }
                                },
                                Modifier.weight(1f),
                                enabled = enabled,
                            ) {
                                Text(
                                    if (!s.ready) "Set up SDK"
                                    else if (autoSign) "Build & sign" else "Build"
                                )
                            }
                            OutlinedButton({ tab = 1 }, Modifier.weight(1f), enabled = enabled) {
                                Text("Release options")
                            }
                        }
                    }
                }
                1 ->
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(s.title, style = MaterialTheme.typography.headlineSmall)
                        Text(s.bundle, color = muted)
                        val artifact = s.artifact
                        val step = releaseStep(s.busy, artifact == s.signed, artifact != null, device != null, s.ready)
                        Text(
                            step.title,
                            Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(step.hint, color = muted)
                        when (step) {
                            ReleaseStep.Setup -> Button({ tab = 2 }) { Text("Open SDK setup") }
                            ReleaseStep.Build -> Button({ tab = 0 }) { Text("Go to source and build") }
                            else -> Unit
                        }
                        HorizontalDivider()
                        s.artifact?.let { output ->
                            if (output == s.signed) {
                                Button(
                                    {
                                        val uri =
                                            FileProvider.getUriForFile(
                                                this@Editor,
                                                "$packageName.internal.studio.ipa",
                                                output,
                                            )
                                        setResult(
                                            Activity.RESULT_OK,
                                            Intent()
                                                .setData(uri)
                                                .putExtra("bundle", s.bundle)
                                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                        )
                                        finish()
                                    },
                                    Modifier.fillMaxWidth(),
                                    enabled = enabled && device != null,
                                ) {
                                    Text("Install on iPhone")
                                }
                                OutlinedButton(
                                    { saveSigned.launch("${s.title}-signed.ipa") },
                                    Modifier.fillMaxWidth(),
                                    enabled = enabled,
                                ) {
                                    Text("Export signed IPA")
                                }
                            }
                            if (s.unsigned.isFile)
                                OutlinedButton(
                                    { saveUnsigned.launch("${s.title}-unsigned.ipa") },
                                    Modifier.fillMaxWidth(),
                                    enabled = enabled,
                                ) {
                                    Text("Export unsigned IPA")
                                }
                            HorizontalDivider()
                        }
                        if (autoSign && s.ready && s.artifact == null) {
                            OutlinedButton(
                                {
                                    s.runJob("Building without signing…") {
                                        s.compile()
                                        "Built ${s.title} · unsigned"
                                    }
                                },
                                Modifier.fillMaxWidth(),
                                enabled = enabled,
                            ) {
                                Text("Build unsigned IPA")
                            }
                        }
                        OutlinedTextField(
                            s.frameworkNames,
                            s::updateFrameworks,
                            Modifier.fillMaxWidth(),
                            readOnly = !enabled,
                            singleLine = true,
                            label = { Text("Additional SDK frameworks") },
                            placeholder = { Text("MapKit, CoreLocation") },
                        )
                        AccountUi(s, device, saved)
                        HorizontalDivider()
                        TextButton({ manual = !manual }, enabled = enabled) {
                            Text(
                                if (manual) "Hide manual signing"
                                else "Advanced · Import signing files"
                            )
                        }
                        if (manual) {
                            Text(
                                "Use an Apple development identity and a matching provisioning profile for this bundle ID and iPhone. The password stays in memory.",
                                color = muted,
                            )
                            OutlinedButton(
                                { pickKey.launch(all) },
                                Modifier.fillMaxWidth(),
                                enabled = enabled,
                            ) {
                                Text(
                                    if (s.identity == null) "Choose identity (.p12)"
                                    else "Identity selected · Change"
                                )
                            }
                            OutlinedButton(
                                { pickProfile.launch(all) },
                                Modifier.fillMaxWidth(),
                                enabled = enabled,
                            ) {
                                Text(
                                    if (s.profile == null) "Choose .mobileprovision"
                                    else "Profile selected · Change"
                                )
                            }
                            if (s.artifact == null)
                                Text("Build the project in Source first.", color = muted)
                            Button(
                                { sign = true },
                                Modifier.fillMaxWidth(),
                                enabled =
                                    enabled &&
                                        s.artifact != null &&
                                        s.identity != null &&
                                        s.profile != null,
                            ) {
                                Text("Sign application")
                            }
                        }
                    }
                else ->
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            if (s.ready) "iOS ${s.sdkVersion} installed" else "Set up the iOS SDK",
                            Modifier.semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        if (s.ready) {
                            Text("Studio is ready to build Swift, Objective-C and C projects offline.", color = muted)
                            Button({ tab = 0 }, Modifier.fillMaxWidth()) { Text("Open source editor") }
                            HorizontalDivider()
                        } else {
                            Text("Studio needs an Xcode archive before it can build iPhone apps.", color = muted)
                        }
                        Text(
                            if (s.ready) "Replace the SDK" else "Already downloaded Xcode?",
                            Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "Choose the .xip archive from Files. Allow several GB of free space and keep Studio open while it extracts the SDK.",
                            color = muted,
                        )
                        OutlinedButton(
                            { pickSdk.launch(all) },
                            Modifier.fillMaxWidth(),
                            enabled = enabled,
                        ) {
                            Text(if (s.ready) "Choose replacement Xcode archive" else "Choose Xcode archive")
                        }
                        Text(
                            "Need the archive?",
                            Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        fun open(url: String) {
                            runCatching {
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }
                                .onFailure {
                                    s.status = "Could not open Apple’s downloads. Check that a web browser is available."
                                }
                        }
                        Text("Studio was tested with Xcode ${testedRelease.version}. Sign in on Apple’s website if asked.", color = muted)
                        OutlinedButton(
                            { open(testedRelease.download) },
                            Modifier.fillMaxWidth(),
                            enabled = enabled,
                        ) { Text("Download tested Xcode ${testedRelease.version}") }
                        Text(
                            when {
                                unavailable -> "Could not check for a newer release. The tested download above is still available."
                                latest == null -> "Checking for a newer Xcode release…"
                                else -> "Latest stable: Xcode ${latest?.version} · iOS ${latest?.sdk}"
                            },
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = muted,
                        )
                        latest?.takeIf { it.version != testedRelease.version }?.let { release ->
                            TextButton({ open(release.download) }, enabled = enabled) {
                                Text("Download newer Xcode ${release.version}")
                            }
                        }
                        if (unavailable)
                            TextButton({ check++ }, enabled = enabled) { Text("Retry release check") }
                        TextButton({ open("https://developer.apple.com/download/all/?q=Xcode") }) {
                            Text("Apple Developer downloads")
                        }
                    }
            }
        }
        if (diagnostics) {
            val logScroll = rememberScrollState()
            val scope = rememberCoroutineScope()
            AlertDialog(
                onDismissRequest = { diagnostics = false },
                title = { Text("Build log", Modifier.semantics { heading() }) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (s.status.isNotEmpty())
                            Text(
                                s.status,
                                color = if (s.error) MaterialTheme.colorScheme.error else muted,
                            )
                        if (s.log.isEmpty()) {
                            Text("No build output is available.")
                        } else {
                            TextButton(
                                { scope.launch { logScroll.scrollTo(logScroll.maxValue) } },
                                enabled = logScroll.canScrollForward,
                            ) { Text("Jump to latest output") }
                            SelectionContainer {
                                Text(
                                    s.log,
                                    Modifier.heightIn(max = 360.dp).verticalScroll(logScroll),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                },
                confirmButton = { TextButton({ diagnostics = false }) { Text("Close") } },
            )
        }
        incoming?.let { uri ->
            AlertDialog(
                onDismissRequest = { incoming = null },
                title = { Text("Replace ${s.path.substringAfterLast('/')}?") },
                text = { Text("This replaces the current source and clears the previous build.") },
                dismissButton = { TextButton({ incoming = null }) { Text("Cancel") } },
                confirmButton = {
                    TextButton({
                        incoming = null
                        s.runJob("Reading source…") {
                            val bytes = s.read(uri).use { it.readNBytes(2_000_001) }
                            require(bytes.size <= 2_000_000 && 0.toByte() !in bytes) {
                                "Choose a source text file up to 2 MB"
                            }
                            s.edit(bytes.decodeToString(throwOnInvalidSequence = true), s.bundle)
                            "Source imported"
                        }
                    }) {
                        Text("Replace")
                    }
                },
            )
        }
        if (sign) {
            var password by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { sign = false },
                title = { Text("Unlock identity") },
                text = {
                    OutlinedTextField(
                        password,
                        { password = it },
                        singleLine = true,
                        label = { Text("P12 password") },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                },
                dismissButton = { TextButton({ sign = false }) { Text("Cancel") } },
                confirmButton = {
                    Button({
                        val secret = password
                        password = ""
                        sign = false
                        s.runJob("Signing…") {
                            s.read(s.identity!!).use { key ->
                                s.read(s.profile!!).use { s.sign(key, it, secret) }
                            }
                            "Signed · iPhone verifies provisioning on install"
                        }
                    }) {
                        Text("Sign")
                    }
                },
            )
        }
    }
}

@Composable
private fun ProjectToolbar(
    s: Studio,
    enabled: Boolean,
    open: () -> Unit,
    save: () -> Unit,
    focusMode: Boolean,
    expand: (Boolean) -> Unit,
    largeEditorText: Boolean,
    toggleEditorText: () -> Unit,
) {
    var importing by rememberSaveable { mutableStateOf(false) }
    var files by remember { mutableStateOf(false) }
    var repo by rememberSaveable { mutableStateOf("") }
    var ref by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("") }
    if (focusMode) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                s.path.substringAfterLast('/'),
                Modifier.weight(1f),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            TextButton({ expand(false) }) { Text("Show tools") }
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            TextButton({ files = true }, enabled = enabled) {
                Text(
                    "File options: " + s.path.substringAfterLast('/') + " ▾",
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            DropdownMenu(expanded = files, onDismissRequest = { files = false }) {
                DropdownMenuItem(
                    text = { Text("Focus editor") },
                    onClick = {
                        files = false
                        expand(true)
                    },
                )
                DropdownMenuItem(
                    text = { Text(if (largeEditorText) "Use standard editor text" else "Use larger editor text") },
                    onClick = {
                        files = false
                        toggleEditorText()
                    },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Replace current source file…") },
                    onClick = {
                        files = false
                        open()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Export a source copy…") },
                    onClick = {
                        files = false
                        save()
                    },
                )
                HorizontalDivider()
                if (s.repo.isNotEmpty()) {
                    DropdownMenuItem(
                        text = {
                            Text(if (s.github) "Switch to local project" else "Open ${s.repo}")
                        },
                        onClick = {
                            files = false
                            s.switchProject(!s.github)
                        },
                    )
                    HorizontalDivider()
                }
                for (path in s.paths) DropdownMenuItem(
                    text = { Text(path, color = if (path == s.path) lime else muted) },
                    onClick = {
                        files = false
                        s.selectFile(path)
                    },
                )
            }
        }
        TextButton({ importing = true }, enabled = enabled) { Text("GitHub") }
        ProjectFiles(s, enabled)
    }
    if (s.github)
        Text(
            "${s.repo}  ·  ${s.revision.take(10)}  ·  ${s.paths.size} files",
            color = muted,
            fontSize = 12.sp,
        )
    if (importing)
        AlertDialog(
            onDismissRequest = { importing = false },
            title = { Text("Import from GitHub") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Swift, Objective-C and C apps with one entry point. Studio skips Xcode build scripts, packages and custom entitlements. Review the code before signing."
                    )
                    TextButton({
                        repo = calculatorRepo
                        ref = calculatorCommit
                        folder = "Calculator"
                    }) {
                        Text("Try SwiftUI Calculator · MIT")
                    }
                    OutlinedTextField(
                        repo,
                        { repo = it },
                        singleLine = true,
                        label = { Text("GitHub URL or owner/repo") },
                    )
                    OutlinedTextField(
                        ref,
                        { ref = it },
                        singleLine = true,
                        label = { Text("Branch, tag or commit") },
                        placeholder = { Text("Default branch") },
                    )
                    OutlinedTextField(
                        folder,
                        { folder = it },
                        singleLine = true,
                        label = { Text("App folder (optional)") },
                    )
                    if (s.repo.isNotEmpty())
                        Text(
                            "This replaces ${s.repo} and its local edits. Your separate local project stays intact.",
                            color = MaterialTheme.colorScheme.error,
                        )
                }
            },
            dismissButton = { TextButton({ importing = false }) { Text("Cancel") } },
            confirmButton = {
                Button(
                    {
                        importing = false
                        s.runJob("Downloading sources…") {
                            val project = fetchProject(s.cacheDir, repo, ref, folder)
                            s.importProject(project)
                            "Imported ${project.sources.size} files · tap the filename to switch"
                        }
                    },
                    enabled = repo.isNotBlank(),
                ) {
                    Text(if (s.repo.isEmpty()) "Import" else "Replace")
                }
            },
        )
}
