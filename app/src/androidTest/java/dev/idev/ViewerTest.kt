package dev.idev

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.*

class ViewerTest {
    @Test
    fun view() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("stream") == "yes")
        val tools =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Tools
        runBlocking {
            withTimeout(30000) {
                tools.state.first {
                    it.transport == "Wi-Fi" && it.status == "Developer services ready"
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val presented = AtomicInteger()
                val feed = ViewerFeed()
                val parallel = InstrumentationRegistry.getArguments().getString("parallel") == "yes"
                scenario.onActivity { activity ->
                    tools.startDisplay()
                    activity.setContent {
                        val s by tools.state.collectAsState()
                        Column(Modifier.fillMaxSize()) {
                            if (s.task == "screen")
                                LiveDisplay(tools, s, feed = feed) { presented.incrementAndGet() }
                        }
                    }
                }
                try {
                    withTimeout(19000) {
                        while (presented.get() < 3) {
                            delay(100)
                            check(tools.state.value.task == "screen") { tools.state.value.status }
                        }
                    }
                    val initial = presented.get()
                    if (parallel) {
                        scenario.onActivity { feed.start() }
                        withTimeout(15000) {
                            snapshotFlow { feed.frame }
                                .filterNotNull()
                                .take(3)
                                .collect { check(it.width > 0 && it.height > 0) }
                        }
                        check(presented.get() > initial) {
                            "Native display stopped during screenshots"
                        }
                        check(tools.state.value.image == null)
                        val before = presented.get()
                        scenario.onActivity { feed.video() }
                        check(feed.frame == null)
                        withTimeout(6000) { while (presented.get() < before + 3) delay(100) }
                    } else delay(4500)
                    android.util.Log.i("iDevTest", "Presented ${presented.get()} native frames")
                    check(presented.get() > initial) { "Video stalled after first frames" }
                    check(tools.state.value.task == "screen") { tools.state.value.status }
                } finally {
                    scenario.onActivity { tools.stop() }
                }
            }
        }
    }
}
