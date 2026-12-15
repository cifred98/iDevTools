package dev.idev

import android.graphics.Bitmap
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class FeedTest {
    @Test
    fun slowAndFailedCapturesKeepThePreviousFrame() = runBlocking {
        val feed = ViewerFeed()
        val frame = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        feed.start()
        var calls = 0
        withTimeout(7000) {
            feed.refresh {
                when (++calls) {
                    1 -> {
                        assertNull(feed.frame)
                        frame
                    }
                    2 -> {
                        delay(2600)
                        assertSame(frame, feed.frame)
                        error("Simulated failure")
                    }
                    else -> {
                        assertSame(frame, feed.frame)
                        feed.video()
                        frame
                    }
                }
            }
        }
        assertNull(feed.frame)
        assertFalse(feed.enabled)
    }
}
