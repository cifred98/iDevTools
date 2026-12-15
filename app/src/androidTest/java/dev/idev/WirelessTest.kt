package dev.idev

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.*
import org.junit.Assert.*

/** Opt in only. No raw device results are copied to the test report. */
class WirelessTest {
    @Test
    fun pairedServices() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("wireless") == "yes")
        val tools =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Tools
        runBlocking {
            withTimeout(45000) { tools.state.first { it.transport == "Wi-Fi" } }
            val failures = mutableListOf<String>()
            val capture = InstrumentationRegistry.getArguments().getString("capture") == "yes"
            for (cmd in
                listOf(
                    "info",
                    "battery",
                    "mode",
                    "services",
                    "apps",
                    "files",
                    "processes",
                    "monitor",
                ) + if (capture) listOf("screen") else emptyList()) {
                withContext(Dispatchers.Main) {
                    tools.clearResult()
                    tools.command(cmd, if (cmd == "files") "/" else "")
                }
                val state = withTimeout(32000) { tools.state.first { !it.busy } }
                val result =
                    if (cmd == "screen" && state.image != null) {
                        val frame = state.image
                        val bmp =
                            android.graphics.BitmapFactory.decodeByteArray(frame, 0, frame.size)
                        tools.clearResult()
                        if (bmp != null) {
                            bmp.recycle()
                            "OK"
                        } else "No decodable frame"
                    } else if (state.result.isBlank() || state.result == "null") state.status
                    else "OK"
                android.util.Log.i("iDevTest", "$cmd · $result")
                if (result != "OK") failures.add("$cmd $result")
            }
            assertTrue(failures.joinToString(), failures.isEmpty())
        }
    }
}
