package dev.idev

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.idev.studio.Editor

@Composable
fun StudioCard(t: Tools, s: State) {
    var pending by rememberSaveable { mutableStateOf<Uri?>(null) }
    var name by rememberSaveable { mutableStateOf("") }

    val studio =
        rememberLauncherForActivityResult(StartActivityForResult()) { result ->
            val data = result.data
            if (
                result.resultCode == Activity.RESULT_OK &&
                    data?.data?.authority == "${t.packageName}.internal.studio.ipa"
            ) {
                pending = data.data
                name = data.getStringExtra("bundle") ?: "Pocket"
            }
        }
    val picker =
        rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null) {
                name = uri.lastPathSegment?.substringAfterLast('/')?.takeLast(70) ?: "Selected IPA"
                pending = uri
            }
        }
    val supported = android.os.Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")
    CardBox {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            BadgeIcon(Icons.Rounded.Code, Mint)
            Text("Developer Studio", Modifier.weight(1f), fontWeight = FontWeight.Bold)
            if (supported)
                FilledTonalButton({ studio.launch(Intent(t, Editor::class.java)) }) { Text("Open") }
        }
        Text(
            if (supported) "Build and sign Swift, Objective-C and C apps"
            else "Building and signing require an ARM64 Android device.",
            color = Muted,
        )
        if (s.installing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (s.installStatus.isNotEmpty()) Text(s.installStatus, color = Mint)
        val uri = pending
        if (uri == null) {
            OutlinedButton({ picker.launch(arrayOf("*/*")) }, enabled = !s.installing) {
                Text("Install signed IPA")
            }
        } else if (s.uid == null || s.busy || s.task.isNotEmpty()) {
            Text("Ready · $name")
            Text(
                if (s.uid == null) "Connect your paired iPhone to install."
                else "Waiting for the current task to finish."
            )
            TextButton({ pending = null }) { Text("Cancel") }
        } else {
            Confirm(
                "Install on ${s.name}?",
                "$name\n${s.transport} · Device ending in ${s.uid.takeLast(4)}\nAn existing app with this identifier may be updated.",
                "Install",
                { pending = null },
            ) {
                pending = null
                t.installIpa(uri, s.uid)
            }
        }
    }
}
