package dev.idev

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal fun State.pauseRouteOnDisconnect(): State =
    if (task == "gps") copy(paused = true) else this

internal fun State.canResumeRoute(): Boolean =
    task == "gps" && paused && uid != null && !busy

internal fun State.toggleRoutePause(authenticated: Boolean): State = when {
    task != "gps" -> this
    !paused -> copy(paused = true)
    authenticated && canResumeRoute() -> copy(paused = false)
    else -> this
}

@Composable
internal fun RoutePlaybackButtons(s: State, togglePause: () -> Unit, stop: () -> Unit) {
    if (s.uid == null || s.paused) {
        Text(
            if (s.uid == null) "Route paused. Reconnect your iPhone, then tap Resume."
            else "Route paused at the last confirmed point.",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(stop, Modifier.heightIn(min = 50.dp)) {
            Icon(Icons.Rounded.Stop, null, Modifier.size(19.dp))
            Text(" Stop route")
        }
        Button(
            togglePause,
            Modifier.weight(1f).heightIn(min = 50.dp),
            enabled = if (s.paused) s.canResumeRoute() else s.uid != null,
            contentPadding = PaddingValues(horizontal = 8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
        ) {
            Icon(if (s.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, null)
            Text(if (s.paused) "Resume" else "Pause", fontWeight = FontWeight.Bold)
        }
    }
}
