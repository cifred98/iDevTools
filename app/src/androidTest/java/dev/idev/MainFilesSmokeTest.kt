package dev.idev

import android.Manifest
import android.content.pm.PackageManager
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
        assertEquals("Use -PstudioTests", "dev.idev.sandbox", context.packageName)
        assertFalse("Keep local network access disabled in the sandbox",
            context.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") ==
                PackageManager.PERMISSION_GRANTED)
        assertTrue("Pregrant notification permission on the sandbox",
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED)
        val usb = context.getSystemService(android.hardware.usb.UsbManager::class.java)!!
        assertFalse("Do not attach an iPhone to the test device",
            usb.deviceList.values.any { it.vendorId == 1452 })

        // Suppress the discovery prompt without granting network access.
        val prefs = (context.applicationContext as Tools).prefs
        val askedLocal = prefs.all["askedLocal"] as? Boolean
        try {
            prefs.edit().putBoolean("askedLocal", true).apply()
            verifyNavigation()
        } finally {
            val edit = prefs.edit()
            if (askedLocal == null) edit.remove("askedLocal") else edit.putBoolean("askedLocal", askedLocal)
            edit.apply()
        }
    }

    private fun verifyNavigation() {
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
