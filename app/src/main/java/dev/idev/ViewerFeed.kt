package dev.idev

import android.graphics.Bitmap
import androidx.compose.runtime.*
import kotlinx.coroutines.*

/** Temporary frames are owned by this viewer, never by the exportable capture state. */
class ViewerFeed {
    var enabled by mutableStateOf(false)
        private set

    var frame by mutableStateOf<Bitmap?>(null)
        private set

    private var revision = 0

    fun start() {
        enabled = true
    }

    fun video() {
        revision++
        enabled = false
        frame = null
    }

    suspend fun refresh(capture: suspend () -> Bitmap) {
        val session = revision
        while (currentCoroutineContext().isActive && session == revision && enabled) {
            try {
                val next = capture()
                currentCoroutineContext().ensureActive()
                if (session != revision || !enabled) return
                frame = next
                delay(350)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Leave the previous still (or the underlying live video) visible.
                delay(1200)
            }
        }
    }
}
