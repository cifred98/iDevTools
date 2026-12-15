package dev.idev

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.*

class BackupProbeTest {
    @Test
    fun negotiate() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("probe") == "yes")
        val t =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Tools
        runBlocking {
            withTimeout(30000) { t.state.first { it.transport == "Wi-Fi" } }
            withContext(Dispatchers.Main) { t.command("backupProbe") }
            val result = withTimeout(30000) { t.state.first { !it.busy } }
            Assert.assertTrue(
                result.status,
                result.result in listOf("Encrypted", "Unencrypted", "Unknown"),
            )
            android.util.Log.i("BackupProbe", result.result)
        }
    }
}
