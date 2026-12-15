package dev.idev

import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.*
import org.junit.*

/** Explicit opt-in. Test reports contain service names and counts only. */
class ReadAuditTest {
    @Test
    fun audit() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("readAudit") == "yes")
        val inst = InstrumentationRegistry.getInstrumentation()
        val t = inst.targetContext.applicationContext as Tools
        fun note(s: String) {
            inst.sendStatus(0, android.os.Bundle().apply { putString("stream", "\n$s") })
        }
        runBlocking {
            note(withTimeout(40000) { t.state.first { it.uid != null } }.transport)
            suspend fun read(cmd: String, path: String = ""): Any? {
                withContext(Dispatchers.Main) { t.command(cmd, path) }
                val s = withTimeout(40000) { t.state.first { !it.busy } }
                val obj = s.reports[cmd]
                if (cmd == "backupProbe")
                    check(s.result in listOf("Encrypted", "Unencrypted", "Unknown"))
                else check(obj != null) { "No response for $cmd" }
                note(
                    "$cmd " +
                        when (obj) {
                            is JSONArray -> obj.length()
                            is JSONObject -> obj.length()
                            else -> "ok"
                        }
                )
                return obj
            }
            for (cmd in
                listOf(
                    "info",
                    "battery",
                    "mode",
                    "ddi",
                    "images",
                    "services",
                    "diagnostics",
                    "crashes",
                    "apps",
                    "processes",
                    "monitor",
                    "logs",
                    "backupProbe",
                )) {
                val data = read(cmd)
                if (cmd == "crashes" && data is JSONArray) {
                    val path =
                        (0 until data.length())
                            .map { data.optString(it) }
                            .firstOrNull { it.endsWith(".ips") && !it.contains('/') }
                    if (path != null) check(crashHeader(read("report", path) as String) != null)
                }
                if (cmd == "logs") check(t.state.value.recentLogs.isNotEmpty())
            }
            val entries = (read("browse", "/") as JSONObject).getJSONArray("entries")
            for (i in 0 until entries.length()) {
                val name = entries.getString(i)
                if (name in setOf("Downloads", "Documents")) {
                    val dir = read("browse", "/$name") as JSONObject
                    note("Folder entries=" + dir.optJSONArray("entries")?.length())
                }
            }
            read("browse", "/")
            val sample = t.state.value
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                for (page in listOf(0, 1, 2, 3, 4, 5, 7, 9)) {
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
                                    ToolPage(page, t, sample) { _, _ -> }
                                }
                            }
                        }
                    }
                    check(done.await(6, TimeUnit.SECONDS))
                    inst.waitForIdleSync()
                    note("Panel $page OK")
                }
            }
            Unit
        }
    }
}
