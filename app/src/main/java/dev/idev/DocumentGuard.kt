package dev.idev

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*

class DocumentExit {
    internal var check: (() -> Unit) -> Unit = { it() }
    operator fun invoke(action: () -> Unit) = check(action)
}

val LocalDocumentGuard = compositionLocalOf { DocumentExit() }

@Composable
fun DocumentGuard(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDocumentGuard provides remember { DocumentExit() }, content = content)
}

@Composable
internal fun GuardEdits(
    path: String,
    dirty: Boolean,
    busy: Boolean,
    exportCopy: (() -> Unit)? = null,
) {
    val exit = LocalDocumentGuard.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val current by rememberUpdatedState<(()->Unit)->Unit> { action ->
        when {
            busy -> Unit
            dirty -> pending = action
            else -> action()
        }
    }
    DisposableEffect(exit) {
        exit.check = { current(it) }
        onDispose { exit.check = { it() } }
    }
    pending?.let { leave ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Discard changes?") },
            text = {
                Text(
                    "Your changes to ${path.substringAfterLast('/')} haven't been saved. " +
                        if (exportCopy != null) "Export a copy to keep your edits and stay here."
                        else "Cancel to keep editing."
                )
            },
            confirmButton = {
                FlowRow {
                    TextButton({ pending = null }) { Text("Cancel") }
                    if (exportCopy != null)
                        TextButton({
                            pending = null
                            exportCopy()
                        }) { Text("Export copy") }
                    TextButton({
                        pending = null
                        leave()
                    }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
                }
            },
        )
    }
}
