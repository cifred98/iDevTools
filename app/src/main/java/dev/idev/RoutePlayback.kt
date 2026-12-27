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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal fun State.awaitRouteReconnect(): State =
    if (task == "gps" && !paused) copy(resumeOnConnect = true) else this

internal fun State.onAuthenticated(): State =
    copy(paused = paused && !resumeOnConnect, resumeOnConnect = false)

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

internal data class RouteProgress(val elapsed: Int, val total: Int) {
    val percent: Int get() = (elapsed * 100L / total).toInt()
    val remaining: Int get() = total - elapsed
    val fraction: Float get() = elapsed.toFloat() / total

    companion object {
        fun from(elapsed: Int, total: Int?): RouteProgress? =
            total?.takeIf { it > 0 }?.let { RouteProgress(elapsed.coerceIn(0, it), it) }
    }
}

private fun spokenDuration(seconds: Int): String {
    fun unit(count: Int, singular: String) = if (count == 1) "1 $singular" else "$count ${singular}s"
    return when {
        seconds >= 3600 -> listOfNotNull(
            unit(seconds / 3600, "hour"),
            (seconds / 60 % 60).takeIf { it > 0 }?.let { unit(it, "minute") },
        ).joinToString(" ")
        seconds >= 60 -> listOfNotNull(
            unit(seconds / 60, "minute"),
            (seconds % 60).takeIf { it > 0 }?.let { unit(it, "second") },
        ).joinToString(" ")
        else -> unit(seconds, "second")
    }
}

@Composable
internal fun RoutePlaybackProgress(s: State, total: Int?) {
    val progress = RouteProgress.from(s.elapsed, total)
    if (progress == null) {
        Text("Route time unavailable", style = MaterialTheme.typography.bodySmall, color = Muted)
        return
    }

    val direction = if (s.routeReturning) "Return" else "Outbound"
    val description = buildString {
        if (s.paused) append("Paused. ")
        append("$direction leg. ${progress.percent} percent complete. Estimated time to turnaround: ${spokenDuration(progress.remaining)}.")
    }
    LinearProgressIndicator(
        progress = { progress.fraction },
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = "Simulated route progress"
            stateDescription = description
        },
        color = Mint,
    )
    Text(
        "$direction · ${progress.percent}% of leg · ${travelTime(progress.remaining)} to turnaround",
        Modifier.clearAndSetSemantics {},
        color = Muted,
    )
}

@Composable
internal fun RoutePlaybackButtons(s: State, togglePause: () -> Unit, stop: () -> Unit) {
    if (s.uid == null || s.paused) {
        Text(
            if (s.uid == null && s.resumeOnConnect) "Route paused. Playback will resume when your iPhone reconnects."
            else if (s.uid == null) "Route paused. Reconnect your iPhone, then tap Resume."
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
