package dev.idev

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.*

/** Requires an explicit opt-in and a paired iPhone. No frame is read back or saved. */
class DisplayTest {
    @Test
    fun live() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("stream") == "yes")
        val tools =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Tools
        val texture = SurfaceTexture(false)
        val output = Surface(texture)
        runBlocking {
            try {
                withTimeout(30000) {
                    tools.state.first {
                        it.transport == "Wi-Fi" &&
                            (it.status == "Developer services ready" || it.setup != null)
                    }
                }
                val frames = CompletableDeferred<Unit>()
                var count = 0
                val stream = launch {
                    tools.stream(
                        output,
                        { w, h -> android.util.Log.i("iDevTest", "HEVC format $w x $h") },
                    ) {
                        count++
                        if (count == 3) frames.complete(Unit)
                    }
                }
                try {
                    withTimeout(35000) { frames.await() }
                } finally {
                    stream.cancelAndJoin()
                }
                android.util.Log.i("iDevTest", "Decoded $count native frames")
            } finally {
                output.release()
                texture.release()
            }
        }
    }
}
