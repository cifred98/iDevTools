package dev.idev

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.*

class NoteTest {
    @Test
    fun note() {
        Assume.assumeTrue(
            InstrumentationRegistry.getArguments().getString("blankNote") == "confirmed"
        )
        val tools =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Tools
        runBlocking {
            val initial =
                withTimeout(12000) {
                    tools.state.first {
                        it.transport == "Wi-Fi" && it.status == "Developer services ready"
                    }
                }
            suspend fun send(cmd: String, value: String) {
                withContext(Dispatchers.Main) {
                    check(tools.state.value.uid == initial.uid && !tools.state.value.busy)
                    tools.command(cmd, value)
                }
                val status = withTimeout(8000) { tools.state.first { !it.busy } }.status
                check(status == "Input sent") { status }
            }
            send("touch", "[31000,16200,1]")
            delay(65)
            send("touch", "[31000,16200,0]")
            delay(650)
            send("type", keyStrokes("iDevTools test").toString())
        }
    }
}
