package dev.idev

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.nio.ByteBuffer
import kotlinx.coroutines.*

/** Consume compressed frames directly into a Surface. No image capture or disk writes. */
suspend fun renderVideo(
    link: Link,
    surface: Surface,
    onSize: (Int, Int) -> Unit,
    onFrame: () -> Unit,
) =
    withContext(Dispatchers.IO) {
        var codec: MediaCodec? = null
        var format: VideoFormat? = null
        val out = MediaCodec.BufferInfo()
        try {
            link.call("video")
            var last = SystemClock.elapsedRealtime()
            var rendered = false
            while (isActive && surface.isValid) {
                val unit = link.nextFrame(link.id) ?: error("Video session closed")
                if (unit.isNotEmpty()) {
                    val newFormat =
                        if (format == null || hasHeaders(unit)) videoFormat(unit) else null
                    if (
                        newFormat != null && format?.config?.contentEquals(newFormat.config) != true
                    ) {
                        codec?.release()
                        format = newFormat
                        val f =
                            MediaFormat.createVideoFormat(
                                "video/hevc",
                                newFormat.width,
                                newFormat.height,
                            )
                        f.setByteBuffer("csd-0", ByteBuffer.wrap(newFormat.config))
                        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024)
                        f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                        codec = MediaCodec.createDecoderByType("video/hevc")
                        codec.configure(f, surface, null, 0)
                        codec.start()
                        onSize(newFormat.width, newFormat.height)
                    }
                    val c = codec ?: error("HEVC parameter sets missing")
                    val idx = c.dequeueInputBuffer(30000)
                    check(idx >= 0) { "Decoder stalled" }
                    c.getInputBuffer(idx)!!.apply {
                        clear()
                        put(unit)
                    }
                    c.queueInputBuffer(idx, 0, unit.size, System.nanoTime() / 1000, 0)
                }
                val c = codec
                if (c != null) {
                    while (true) {
                        val idx = c.dequeueOutputBuffer(out, 0)
                        if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
                        if (idx < 0) break
                        c.releaseOutputBuffer(idx, true)
                        last = SystemClock.elapsedRealtime()
                        rendered = true
                        onFrame()
                    }
                }
                if (!rendered && SystemClock.elapsedRealtime() - last > 9000)
                    error(
                        if (codec == null) "No HEVC key frame received"
                        else "HEVC decoder produced no frame"
                    )
            }
        } finally {
            codec?.release()
            withContext(NonCancellable) { runCatching { link.call("videoStop") } }
        }
    }

private fun hasHeaders(b: ByteArray): Boolean {
    for (i in 0 until minOf(64, b.size - 4)) {
        if (
            b[i].toInt() == 0 &&
                b[i + 1].toInt() == 0 &&
                b[i + 2].toInt() == 0 &&
                b[i + 3].toInt() == 1 &&
                (b[i + 4].toInt() ushr 1 and 63) == 32
        )
            return true
    }
    return false
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun ColumnScope.LiveDisplay(
    t: Tools,
    s: State,
    full: Boolean = false,
    toggle: () -> Unit = {},
    feed: ViewerFeed = remember(s.uid, s.transport) { ViewerFeed() },
    onPresented: () -> Unit = {},
) {
    val window =
        (androidx.compose.ui.platform.LocalContext.current as? android.app.Activity)?.window
    DisposableEffect(window) {
        val flag = android.view.WindowManager.LayoutParams.FLAG_SECURE
        val wasProtected = (window?.attributes?.flags ?: 0) and flag != 0
        window?.addFlags(flag)
        onDispose { if (!wasProtected) window?.clearFlags(flag) }
    }
    var surface by remember { mutableStateOf<Surface?>(null) }
    var aspect by remember { mutableFloatStateOf(0.462f) }
    var resolution by remember(s.transport, s.uid) { mutableStateOf("") }
    var ready by remember(s.transport, s.uid) { mutableStateOf(false) }
    var keyboard by remember { mutableStateOf(false) }
    var turn by remember { mutableIntStateOf(0) }
    DisposableEffect(feed, surface) { onDispose { feed.video() } }
    val still = feed.frame
    val showing = feed.enabled
    BackHandler(showing) { feed.video() }
    LaunchedEffect(feed, showing) { if (showing) feed.refresh { t.viewerFrame() } }
    @Composable
    fun switchFeed() {
        IconToggleButton(showing, { if (showing) feed.video() else feed.start() }) {
            if (showing)
                Icon(
                    androidx.compose.material.icons.Icons.Default.Videocam,
                    "Return to live video",
                    tint = Mint,
                )
            else
                Icon(
                    androidx.compose.material.icons.Icons.Default.Screenshot,
                    "Switch to screenshots",
                )
        }
    }
    val target = surface
    LaunchedEffect(target, s.uid, s.transport) {
        if (target != null && s.uid != null) {
            ready = false
            try {
                t.stream(
                    target,
                    { w, h ->
                        aspect = w.toFloat() / h
                        resolution = "$w × $h"
                    },
                ) {
                    if (!ready) ready = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                t.stop()
                t.message("DisplayService • ${e.message}")
            }
        }
    }
    if (!full)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (showing) "Screenshots"
                else if (ready) "HEVC\n$resolution"
                else if (s.uid == null) "Reconnecting…" else "Starting video…",
                Modifier.weight(1f),
                color = Mint,
            )
            if (ready) {
                IconButton({
                    keyboard = false
                    toggle()
                }) {
                    Icon(androidx.compose.material.icons.Icons.Default.Fullscreen, "Fullscreen")
                }
                switchFeed()
                IconButton({ turn = (turn + 1) % 4 }) {
                    Icon(androidx.compose.material.icons.Icons.Default.ScreenRotation, "Rotate")
                }
                IconButton({ keyboard = !keyboard }, enabled = ready) {
                    Icon(
                        androidx.compose.material.icons.Icons.Default.Keyboard,
                        if (keyboard) "Hide keys" else "Keyboard",
                    )
                }
            }
        }
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .weight(1f)
            .windowInsetsPadding(
                WindowInsets.systemGestures
                    .union(WindowInsets.navigationBarsIgnoringVisibility)
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            )
            .padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val displayAspect = still?.let { it.width.toFloat() / it.height } ?: aspect
        val width =
            if (turn % 2 == 0) minOf(maxWidth, maxHeight * displayAspect)
            else minOf(maxHeight, maxWidth * displayAspect)
        // Touch coordinates are evaluated inside the same rotation as the decoded video.
        Box(
            Modifier.requiredSize(width, width / displayAspect).graphicsLayer {
                rotationZ = turn * 90f
            }
        ) {
            AndroidView(
                factory = { ctx ->
                    android.view.TextureView(ctx).apply {
                        keepScreenOn = true
                        surfaceTextureListener =
                            object : android.view.TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(
                                    texture: android.graphics.SurfaceTexture,
                                    w: Int,
                                    h: Int,
                                ) {
                                    surface = Surface(texture)
                                }

                                override fun onSurfaceTextureSizeChanged(
                                    texture: android.graphics.SurfaceTexture,
                                    w: Int,
                                    h: Int,
                                ) {}

                                override fun onSurfaceTextureUpdated(
                                    texture: android.graphics.SurfaceTexture
                                ) {
                                    onPresented()
                                }

                                override fun onSurfaceTextureDestroyed(
                                    texture: android.graphics.SurfaceTexture
                                ): Boolean {
                                    surface?.release()
                                    surface = null
                                    return true
                                }
                            }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (still != null)
                Image(
                    still.asImageBitmap(),
                    "Current screenshot",
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds,
                )

            // Keep the same gesture handler through mode changes and frame updates.
            Box(
                Modifier.fillMaxSize().pointerInput(ready, s.uid, s.transport, turn) {
                    if (!ready) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        var last = down.position
                        fun emit(p: Offset, phase: Phase) {
                            val x = (p.x / size.width * 65535).toInt().coerceIn(0, 65535)
                            val y = (p.y / size.height * 65535).toInt().coerceIn(0, 65535)
                            t.pointer(x, y, phase)
                        }
                        emit(last, Phase.DOWN)
                        try {
                            while (true) {
                                val change =
                                    awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                        ?: break
                                change.consume()
                                last = change.position
                                if (!change.pressed) break
                                emit(last, Phase.MOVE)
                            }
                        } finally {
                            emit(last, Phase.UP)
                        }
                    }
                }
            )
        }
        if (full)
            Row(
                Modifier.align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .background(Panel.copy(alpha = .85f), RoundedCornerShape(22.dp))
            ) {
                switchFeed()
                IconButton({ keyboard = !keyboard }, enabled = ready) {
                    Icon(androidx.compose.material.icons.Icons.Default.Keyboard, "Keyboard")
                }
                IconButton(toggle) {
                    Icon(
                        androidx.compose.material.icons.Icons.Default.FullscreenExit,
                        "Exit fullscreen",
                    )
                }
            }
    }
    if (s.status.startsWith("Unable")) Text(s.status, color = MaterialTheme.colorScheme.error)
    if (ready && keyboard) Keyboard(t, s)
}
