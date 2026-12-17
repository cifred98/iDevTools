package dev.idev

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MainFilesSmokeTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test
    fun realActivityNavigatesFromHomeToSyntheticFilesAndBack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertEquals("Use -PstudioTests on a disposable emulator", "dev.idev.sandbox", context.packageName)
        assertTrue("Use a disposable API 34–36 emulator to avoid local discovery", Build.VERSION.SDK_INT in 34..36)
        assertTrue("Pregrant notification permission on the sandbox",
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED)
        val usb = context.getSystemService(android.hardware.usb.UsbManager::class.java)!!
        assertFalse("Do not attach an iPhone to the test emulator",
            usb.deviceList.values.any { it.vendorId == 1452 })

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var previous: State
            scenario.onActivity { activity ->
                previous = activity.tools.state.value
                check(previous.uid == null) { "Start with an unpaired sandbox" }
                activity.tools.state.value = State(
                    uid = "synthetic",
                    name = "Synthetic device",
                    transport = "USB",
                    reports = mapOf(
                        "browse" to JSONObject("""{"path":"/","entries":["DCIM","fixture.txt"]}"""),
                    ),
                )
            }
            try {
                ui.onNodeWithText("Files", substring = false).performClick()
                ui.onNodeWithText("On iPhone").assertIsDisplayed()
                ui.onNodeWithTag("browser.item.DCIM").assertIsDisplayed()
                ui.onNodeWithTag("browser.item.fixture.txt").assertIsDisplayed()
                ui.onNodeWithText("Home", substring = false).performClick()
                ui.onNodeWithText("On iPhone").assertDoesNotExist()
            } finally {
                scenario.onActivity { it.tools.state.value = previous }
            }
        }
    }
}
