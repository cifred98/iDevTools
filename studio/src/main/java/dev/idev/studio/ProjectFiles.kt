package dev.idev.studio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun validateProjectPath(path: String, name: String) {
    val parts = path.split('/')
    require(
        '/' !in name &&
            path.length <= 512 &&
            parts.all { part ->
                part.isNotBlank() &&
                    !part.startsWith('.') &&
                    part == part.trim() &&
                    part.none { it.isISOControl() || it in "\\:" }
            }
    ) {
        "Use a relative folder such as Data/Fixtures and a valid filename"
    }
    require(
        parts.first().lowercase() !in
            setOf(
                "info.plist",
                "pocket",
                "_codesignature",
                "embedded.mobileprovision",
                "license",
                "frameworks",
                "plugins",
            ) &&
            parts.none {
                it.substringAfterLast('.', "").lowercase() in
                    setOf(
                        "app",
                        "appex",
                        "framework",
                        "dylib",
                        "xcassets",
                        "xcodeproj",
                        "mobileprovision",
                        "p12",
                        "entitlements",
                    )
            }
    ) {
        "This path is reserved or needs Xcode processing. Choose Swift or ready-to-use resource files."
    }
}

@Composable
fun ProjectFiles(s: Studio, enabled: Boolean) {
    var show by rememberSaveable { mutableStateOf(false) }
    var folder by rememberSaveable { mutableStateOf("") }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val picker =
        rememberLauncherForActivityResult(OpenMultipleDocuments()) { files ->
            if (files.isNotEmpty()) {
                show = false
                val destination = folder
                s.runJob("Adding files…") {
                    s.addFiles(destination, files)
                    if (files.size == 1) "File added" else "${files.size} files added"
                }
            }
        }
    TextButton(
        {
            folder = ""
            show = true
        },
        enabled = enabled,
    ) {
        Text("Add files")
    }
    if (show)
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text("Project files") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Swift, C, Objective-C and headers join the build. Use BridgingHeader.h to expose declarations to Swift. Other files are copied into the app bundle at the path you choose."
                    )
                    OutlinedTextField(
                        folder,
                        { folder = it },
                        singleLine = true,
                        label = { Text("Destination folder") },
                        placeholder = { Text("Project root") },
                        supportingText = {
                            Text("Leave blank for root, or enter a path like Data/Maps")
                        },
                    )
                    val current = s.path.substringBeforeLast('/', "")
                    if (current.isNotEmpty())
                        TextButton({ folder = current }) { Text("Use current folder · $current") }
                    if (s.additions.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Added files", style = MaterialTheme.typography.titleSmall)
                        for (file in s.additions.sorted()) Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(file, Modifier.weight(1f))
                            TextButton({ removing = file }) { Text("Remove") }
                        }
                    }
                }
            },
            confirmButton = { Button({ picker.launch(arrayOf("*/*")) }) { Text("Choose files") } },
            dismissButton = { TextButton({ show = false }) { Text("Close") } },
        )
    removing?.let { name ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove file?") },
            text = {
                Text(
                    "Remove $name and any edits from this project? The original in Files stays unchanged."
                )
            },
            confirmButton = {
                TextButton({
                    removing = null
                    show = false
                    s.runJob("Removing file…") {
                        s.removeAddition(name)
                        "File removed"
                    }
                }) {
                    Text("Remove")
                }
            },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
        )
    }
}
