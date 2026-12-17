package dev.idev

import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.*
import java.net.URL
import kotlin.math.*
import kotlinx.coroutines.*

private fun Geo.x() = (lon + 180) / 360

private fun Geo.y() = (1 - asinh(tan(Math.toRadians(lat.coerceIn(-85.0511, 85.0511)))) / PI) / 2

private fun unproject(x: Double, y: Double) =
    Geo(Math.toDegrees(atan(sinh(PI * (1 - 2 * y.coerceIn(0.0, 1.0))))), (x - floor(x)) * 360 - 180)

private val cache = android.util.LruCache<String, ImageBitmap>(48)

@Composable
private fun Tile(id: String, modifier: Modifier) {
    val bmp by
        produceState(cache.get(id), id) {
            if (value != null) return@produceState
            delay(120)
            value =
                withContext(Dispatchers.IO) {
                    runCatching {
                            val c = URL("https://tile.openstreetmap.org/$id.png").openConnection()
                            c.setRequestProperty(
                                "User-Agent",
                                "iDevTools/2.0 (com.idevice.location Android)",
                            )
                            c.connectTimeout = 6000
                            c.readTimeout = 7000
                            c.getInputStream()
                                .use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
                                ?.also { cache.put(id, it) }
                        }
                        .getOrNull()
                }
        }
    bmp?.let {
        Image(it, null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
    }
}

/** In-memory camera state lives with the route draft, not a particular layout or tab. */
internal class AtlasViewport(initial: Geo) {
    val center = mutableStateOf(initial)
    val zoom = mutableDoubleStateOf(2.0)
    private var lastSelection: Geo? = null

    fun selectionChanged(pin: Geo, selected: Boolean, preserveCenter: Boolean) {
        val selection = pin.takeIf { selected }
        if (selection != null && selection != lastSelection && !preserveCenter) {
            center.value = selection
            if (zoom.doubleValue == 2.0) zoom.doubleValue = 14.0
        }
        lastSelection = selection
    }
}

@Composable
internal fun Atlas(
    pin: Geo,
    path: List<Geo>,
    live: Geo?,
    stops: List<Geo>,
    selected: Boolean,
    routing: Boolean,
    viewport: AtlasViewport,
    modifier: Modifier = Modifier,
    select: (Geo) -> Unit,
) {
    var focus by viewport.center
    var zoom by viewport.zoom
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val unit = with(density) { 224.dp.toPx() }
    val z = floor(zoom).toInt()
    val n = 1 shl z
    val world = unit * 2.0.pow(zoom)
    val tile = world / n
    val left = focus.x() * world - size.width / 2
    val top = focus.y() * world - size.height / 2
    var tapped by remember { mutableStateOf<Geo?>(null) }
    LaunchedEffect(pin, selected) {
        viewport.selectionChanged(pin, selected, preserveCenter = routing && pin == tapped)
        tapped = null
    }
    val current by rememberUpdatedState(select)
    Box(
        modifier
            .fillMaxWidth()
            .height(320.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Ink)
            .onSizeChanged { size = it }
            .pointerInput(unit) {
                detectTransformGestures { centroid, pan, scale, _ ->
                    val old = unit * 2.0.pow(zoom)
                    zoom = (zoom + log2(scale.toDouble())).coerceIn(2.0, 19.0)
                    val new = unit * 2.0.pow(zoom)
                    val dx = centroid.x - size.width / 2
                    val dy = centroid.y - size.height / 2
                    focus =
                        unproject(
                            focus.x() + dx / old - (dx + pan.x) / new,
                            focus.y() + dy / old - (dy + pan.y) / new,
                        )
                }
            }
            .pointerInput(unit) {
                detectTapGestures { p ->
                    val w = unit * 2.0.pow(zoom)
                    val g =
                        unproject(
                            focus.x() + (p.x - size.width / 2) / w,
                            focus.y() + (p.y - size.height / 2) / w,
                        )
                    tapped = g
                    current(g)
                }
            }
    ) {
        Text(
            "Map tiles need internet",
            Modifier.align(Alignment.Center)
                .background(Panel, RoundedCornerShape(16.dp))
                .padding(12.dp),
            color = Muted,
        )
        if (size.width > 0) {
            for (x in
                floor(left / tile).toInt()..floor((left + size.width) / tile).toInt()) for (y in
                max(0, floor(top / tile).toInt())..min(
                        n - 1,
                        floor((top + size.height) / tile).toInt(),
                    )) {
                val id = "$z/${Math.floorMod(x,n)}/$y"
                key(id, x) {
                    Tile(
                        id,
                        Modifier.absoluteOffset {
                                IntOffset(
                                    (x * tile - left).roundToInt(),
                                    (y * tile - top).roundToInt(),
                                )
                            }
                            .wrapContentSize(Alignment.TopStart, unbounded = true)
                            .requiredSize(with(density) { (tile.roundToInt() + 1).toDp() }),
                    )
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            fun pos(g: Geo): Offset {
                val dx = g.x() - focus.x()
                return Offset(
                    (center.x + (dx - round(dx)) * world).toFloat(),
                    (center.y + (g.y() - focus.y()) * world).toFloat(),
                )
            }
            val stride = max(1, path.size / 1500)
            for (i in 0 until path.lastIndex step stride) {
                val a = pos(path[i])
                val b = pos(path[min(path.lastIndex, i + stride)])
                if (abs(a.x - b.x) < world / 2) {
                    drawLine(Color.White.copy(alpha = .92f), a, b, 8.dp.toPx(), StrokeCap.Round)
                    drawLine(
                        if (path === stops) Color(0xff4569ed) else Color(0xff3159dd),
                        a,
                        b,
                        5.dp.toPx(),
                        StrokeCap.Round,
                    )
                }
            }
            fun dot(g: Geo, c: Color, r: Float) {
                drawCircle(Ink, r + 3.dp.toPx(), pos(g))
                drawCircle(c, r, pos(g))
            }
            if (stops.size <= 100) {
                val paint =
                    android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.BLACK
                        textAlign = android.graphics.Paint.Align.CENTER
                        textSize = 12.dp.toPx()
                        isFakeBoldText = true
                    }
                stops.forEachIndexed { i, g ->
                    dot(g, if (i == stops.lastIndex) Mint else Color.White, 11.dp.toPx())
                    val point = pos(g)
                    drawContext.canvas.nativeCanvas.drawText(
                        (i + 1).toString(),
                        point.x,
                        point.y - (paint.ascent() + paint.descent()) / 2,
                        paint,
                    )
                }
            }
            if (selected && !routing) {
                val point = pos(pin)
                val r = 15.dp.toPx()
                val head = point - Offset(0f, r * 1.72f)
                drawCircle(Ink.copy(alpha = .16f), r * 1.65f, point)
                drawCircle(Color.White, r * .38f, point)
                drawCircle(Ink, r * .22f, point)
                val tail =
                    Path().apply {
                        moveTo(head.x - r * .88f, head.y + r * .43f)
                        lineTo(point.x, point.y)
                        lineTo(head.x + r * .88f, head.y + r * .43f)
                        close()
                    }
                drawPath(tail, Ink)
                drawCircle(Ink, r, head)
                drawCircle(Mint, r * .73f, head)
                drawCircle(Ink, r * .29f, head)
            } else if (selected && stops.size > 100) dot(pin, Mint, 8.dp.toPx())
            live?.let { dot(it, Color(0xffffa25a), 7.dp.toPx()) }
        }
        Column(
            Modifier.align(Alignment.TopEnd)
                .padding(8.dp)
                .background(Ink, RoundedCornerShape(16.dp))
        ) {
            for (delta in listOf(1, -1, 0)) IconButton({
                if (delta == 0) focus = live ?: pin else zoom = (zoom + delta).coerceIn(2.0, 19.0)
            }) {
                Icon(
                    when (delta) {
                        1 -> Icons.Rounded.Add
                        -1 -> Icons.Rounded.Remove
                        else -> Icons.Rounded.CenterFocusWeak
                    },
                    when (delta) {
                        1 -> "Zoom in"
                        -1 -> "Zoom out"
                        else -> if (live != null) "Center on simulated route position" else "Center on selected point"
                    },
                    tint = if (delta == 0) Mint else Color.White,
                )
            }
        }
        if (path.size > 1)
            IconButton(
                {
                    val origin = path.first().x()
                    fun local(g: Geo): Double {
                        val dx = g.x() - origin
                        return dx - round(dx)
                    }
                    val x0 = path.minOf(::local)
                    val x1 = path.maxOf(::local)
                    val y0 = path.minOf { it.y() }
                    val y1 = path.maxOf { it.y() }
                    focus = unproject(origin + (x0 + x1) / 2, (y0 + y1) / 2)
                    zoom =
                        log2(.70 * min(size.width / (x1 - x0), size.height / (y1 - y0)) / unit)
                            .coerceIn(2.0, 19.0)
                },
                Modifier.align(Alignment.BottomStart)
                    .padding(10.dp)
                    .background(Ink, RoundedCornerShape(16.dp)),
            ) {
                Icon(Icons.Rounded.CenterFocusStrong, "Fit route", tint = Mint)
            }
        Text(
            "© OpenStreetMap contributors",
            Modifier.align(Alignment.BottomEnd).background(Ink).padding(4.dp),
            fontSize = 11.sp,
            color = Color.White,
        )
    }
}
