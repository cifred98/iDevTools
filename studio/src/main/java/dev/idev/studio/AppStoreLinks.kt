package dev.idev.studio

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun Editor.AppStoreLinks() {
    var input by rememberSaveable { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    val listing = remember(input) { appStoreListing(input) }
    fun launch(intent: Intent) {
        feedback = try {
            startActivity(intent)
            ""
        } catch (_: ActivityNotFoundException) {
            "No app can open this link on this device."
        } catch (_: SecurityException) {
            "Android could not open this link."
        }
    }
    fun open(url: String) = launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Get apps on your iPhone",
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        Text("Browse Apple’s catalog, or share a listing with your iPhone. On the iPhone, open the link and tap Get or the price in the App Store. Only Apple handles downloads and purchases.")
        OutlinedButton({ open(IPHONE_APP_CATALOG) }, Modifier.fillMaxWidth()) {
            Text("Browse Apple’s iPhone catalog")
        }
        HorizontalDivider()
        OutlinedTextField(
            input,
            { input = it.take(2048); feedback = "" },
            Modifier.fillMaxWidth(),
            label = { Text("App Store listing link") },
            supportingText = {
                Text(
                    if (input.isNotBlank() && listing == null)
                        "Use an https://apps.apple.com app listing."
                    else "Paste a link copied from an Apple app listing."
                )
            },
            isError = input.isNotBlank() && listing == null,
            singleLine = true,
        )
        Button(
            {
                listing?.let { url ->
                    launch(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, url),
                            "Share App Store link",
                        )
                    )
                }
            },
            Modifier.fillMaxWidth(),
            enabled = listing != null,
        ) { Text("Share link to iPhone") }
        OutlinedButton(
            { listing?.let(::open) },
            Modifier.fillMaxWidth(),
            enabled = listing != null,
        ) { Text("Preview Apple listing") }
        if (feedback.isNotEmpty())
            Text(
                feedback,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
            )
    }
}
