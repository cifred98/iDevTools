package dev.idev

import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.*
import org.junit.*

class PanelTest {
    @Test
    fun panelsLayOutWithSampleReports() {
        val testState =
            State(
                uid = "fixture",
                transport = "Wi-Fi",
                name = "Demo",
                reports =
                    mapOf(
                        "info" to
                            JSONObject(
                                """{"TotalDiskCapacity":128000000000,"TotalDataAvailable":45000000000}"""
                            ),
                        "battery" to
                            JSONObject(
                                """{"IORegistry":{"CurrentCapacity":85,"BatteryData":{"DesignCapacity":3000,"NominalChargeCapacity":2700}}}"""
                            ),
                        "monitor" to
                            JSONObject(
                                """{"CPU":{"CPU_User":10,"CPU_System":20,"CPU_Idle":70},"vmPagesFree":2300}"""
                            ),
                        "apps" to
                            JSONArray("""[{"id":"dev.sample","name":"Sample","version":"1"}]"""),
                        "images" to
                            JSONArray(
                                """[{"IsMounted":true,"PersonalizedImageType":"Developer"}]"""
                            ),
                        "diagnostics" to
                            JSONObject("""{"GasGauge":{"Status":"Success","CycleCount":100}}"""),
                        "services" to JSONArray("""["com.apple.coredevice.displayservice"]"""),
                        "browse" to JSONObject("""{"path":"/","entries":["DCIM","sample.jpg"]}"""),
                    ),
            )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (page in -8..9) {
                val done = CountDownLatch(1)
                scenario.onActivity { activity ->
                    activity.setContent {
                        MaterialTheme(colorScheme = darkColorScheme()) {
                            Column(
                                Modifier.verticalScroll(rememberScrollState())
                                    .onGloballyPositioned {
                                        if (it.size.height > 0) done.countDown()
                                    }
                            ) {
                                if (page == -8)
                                    CrashSummary(
                                        """{"timestamp":"2026","bug_type":"300"}
{"exception":{"type":"Test"}}"""
                                    )
                                else if (page == -7)
                                    LogConsole(listOf("Test: started", "Test: error"))
                                else if (page == -6)
                                    Column(Modifier.height(640.dp)) { Backups(activity.tools) }
                                else if (page == -5)
                                    TransferCard("iPhone is preparing the backup", null) {}
                                else if (page == -4)
                                    TransferCard(
                                        "Transferring files",
                                        BackupMeter(100, 400, .25f),
                                    ) {}
                                else if (page == -3)
                                    SourceEditor(
                                        """{"name":"Sample","value":42}""",
                                        true,
                                        true,
                                        false,
                                    ) {}
                                else if (page == -2)
                                    SourceEditor(
                                        "<dict><key>Flag</key><true/><key>Payload</key><data>SGVsbG8=</data></dict>",
                                        true,
                                        false,
                                        true,
                                    ) {}
                                else if (page < 0) ToolGrid {}
                                else if (page == 8)
                                    Column(Modifier.height(600.dp)) {
                                        Files(activity.tools, testState)
                                    }
                                else ToolPage(page, activity.tools, testState) { _, _ -> }
                            }
                        }
                    }
                }
                Assert.assertTrue("Layout $page", done.await(6, TimeUnit.SECONDS))
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            }
        }
    }

    @Test
    fun twoTapsAddTwoStops() {
        val draft =
            RouteDraft().apply {
                routing.value = true
                streets.value = false
                selected.value = true
                pin.value = Geo(52.517037, 13.38886)
            }
        var x = 0f
        var y = 0f
        val ready = CountDownLatch(1)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a ->
                a.setContent {
                    MaterialTheme {
                        Column(Modifier.fillMaxSize()) {
                            LocationPanel(
                                a.tools,
                                State(),
                                draft,
                                Modifier.onGloballyPositioned {
                                    val origin = it.positionInWindow()
                                    x = origin.x + it.size.width * .4f
                                    y = origin.y + it.size.height * .45f
                                    if (it.size.height > 100) ready.countDown()
                                },
                            )
                        }
                    }
                }
            }
            Assert.assertTrue(ready.await(5, TimeUnit.SECONDS))
            for (i in 0..1) {
                scenario.onActivity { a ->
                    val time = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val e = MotionEvent.obtain(time, time, action, x + i * 100f, y, 0)
                        a.dispatchTouchEvent(e)
                        e.recycle()
                    }
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            }
            Assert.assertEquals(2, draft.path.value.size)
            Assert.assertTrue(draft.path.value.first().lon < draft.path.value.last().lon)
        }
    }
}
