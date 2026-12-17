package dev.idev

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
internal fun GuardEdits(path: String, dirty: Boolean, busy: Boolean) {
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
        Confirm(
            "Discard changes?",
            "Your changes to ${path.substringAfterLast('/')} haven't been saved to the device.",
            "Discard",
            { pending = null },
        ) {
            pending = null
            leave()
        }
    }
}
