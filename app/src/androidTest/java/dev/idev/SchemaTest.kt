package dev.idev

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.*
import org.junit.*

class SchemaTest {
    @Test
    fun formats() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("formats") == "yes")
        val t =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Tools
        runBlocking {
            withTimeout(30000) { t.state.first { it.transport == "Wi-Fi" } }
            for (cmd in listOf("battery", "monitor", "apps", "browse")) {
                withContext(Dispatchers.Main) { t.refreshPanelOnce(cmd) }
                val obj = t.state.value.reports[cmd]
                val d = if (obj is JSONArray) obj.optJSONObject(0) else obj as? JSONObject
                fun keys(o: JSONObject?) =
                    o?.keys()
                        ?.asSequence()
                        ?.filter { it.matches(Regex("[A-Za-z_]+")) }
                        ?.sorted()
                        ?.joinToString(",")
                val root = d?.optJSONObject("IORegistry") ?: d
                if (cmd == "monitor")
                    android.util.Log.i(
                        "Metrics",
                        "cpu=" +
                            root?.optJSONObject("CPU")?.optDouble("CPU_TotalLoad") +
                            " phys=" +
                            root?.optLong("physMemSize") +
                            " used=" +
                            root?.optLong("vmUsedCount") +
                            " free=" +
                            root?.optLong("vmFreeCount"),
                    )
                android.util.Log.i(
                    "Formats",
                    "$cmd " +
                        keys(root) +
                        " nested " +
                        keys(root?.optJSONObject("BatteryData") ?: root?.optJSONObject("CPU")),
                )
            }
        }
    }

    private suspend fun Tools.refreshPanelOnce(cmd: String) {
        command(cmd, if (cmd == "browse") "/" else "")
        withTimeout(25000) { state.first { !it.busy } }
    }
}
