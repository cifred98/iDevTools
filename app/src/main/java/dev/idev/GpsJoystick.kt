package dev.idev

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.*
import kotlinx.coroutines.delay

internal fun Offset.stickVelocity(): Offset {
    val distance = getDistance()
    if (distance <= .08f) return Offset.Zero
    return this * ((distance.coerceAtMost(1f) - .08f) / (.92f * distance))
}

// Great-circle step with north at the top and east to the right.
internal fun Geo.advance(direction: Offset, kmh: Int, seconds: Double): Geo {
    val angle = direction.getDistance() * kmh / 3.6 * seconds / 6371000
    if (angle == 0.0) return this
    val bearing = atan2(direction.x.toDouble(), -direction.y.toDouble())
    val start = Math.toRadians(lat)
    val end = asin((sin(start) * cos(angle) + cos(start) * sin(angle) * cos(bearing)).coerceIn(-1.0, 1.0))
    val delta = atan2(sin(bearing) * sin(angle) * cos(start), cos(angle) - sin(start) * sin(end))
    return Geo(Math.toDegrees(end), (lon + Math.toDegrees(delta) + 540) % 360 - 180)
}

@Composable
internal fun GpsJoystick(
    enabled: Boolean,
    maximum: Int,
    modifier: Modifier = Modifier,
    move: (Offset, Double) -> Boolean,
) {
    var thumb by remember(enabled) { mutableStateOf(Offset.Zero) }
    val send by rememberUpdatedState(move)
    val moving = enabled && thumb.stickVelocity() != Offset.Zero
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        var last = android.os.SystemClock.elapsedRealtime()
        while (true) {
            delay(100)
            val direction = thumb.stickVelocity()
            if (direction == Offset.Zero) break
            val now = android.os.SystemClock.elapsedRealtime()
            // Never queue requests or catch up a long stall after a network interruption.
            if (send(direction, (now - last).coerceAtMost(500) / 1000.0)) last = now
        }
    }
    Canvas(modifier.size(188.dp).semantics { contentDescription = "GPS joystick" }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val center = Offset(size.width / 2f, size.height / 2f)
            val travel = center.x - 26.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                try {
                    var pointer = down
                    while (pointer.pressed) {
                        pointer.consume()
                        val relative = (pointer.position - center) / travel
                        thumb = relative / relative.getDistance().coerceAtLeast(1f)
                        pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    }
                } finally {
                    thumb = Offset.Zero
                }
            }
        }) {
        val rim = size.minDimension / 2
        val radius = 26.dp.toPx()
        val tint = if (enabled) Mint else Muted
        drawCircle(tint.copy(alpha = .09f))
        drawCircle(tint.copy(alpha = .45f), rim, style = Stroke(2.dp.toPx()))
        drawCircle(tint.copy(alpha = .28f), (rim - radius) / 2, style = Stroke(1.dp.toPx()))
        val handle = center + thumb * (rim - radius)
        drawLine(tint.copy(alpha = .45f), center, handle, 8.dp.toPx())
        drawCircle(tint, radius, handle)
        drawCircle(Ink.copy(alpha = .25f), radius * .65f, handle, style = Stroke(2.dp.toPx()))
    }
    Text("%.1f km/h".format(thumb.stickVelocity().getDistance() * maximum), modifier)
}
