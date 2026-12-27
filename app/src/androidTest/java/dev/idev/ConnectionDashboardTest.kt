package dev.idev

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Synthetic read-only state; no phone, remote endpoint or pairing action. */
class ConnectionDashboardTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun dashboardShowsFailedStageAndGatedModernTransport() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertEquals("Use -PstudioTests on an isolated emulator", "dev.idev.sandbox", context.packageName)
        val usb = context.getSystemService(android.hardware.usb.UsbManager::class.java)!!
        assertFalse("Do not attach an iPhone", usb.deviceList.values.any { it.vendorId == 1452 })
        val tools = context.applicationContext as Tools
        val asked = tools.prefs.all["askedLocal"] as? Boolean
        val previous = tools.state.value
        assertNull("Use an unconnected sandbox", previous.uid)
        try {
            tools.prefs.edit().putBoolean("askedLocal", true).apply()
            instrumentation.runOnMainSync {
                tools.state.value = State(
                    saved = mapOf("fixture" to "Fixture iPhone"),
                    customIps = mapOf("fixture" to "192.0.2.2"),
                    connectionDiagnostic = ConnectionDiagnostic("lockdown-tcp-connect", "reset", "192.0.2.2:62078"),
                    connectionNetwork = "VPN · tun0",
                )
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                ui.onNodeWithText("Connection diagnostics").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Initial Lockdown TCP connection: Connection reset or aborted").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Modern wireless · RemotePairing").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Unavailable in this build").performScrollTo().assertIsDisplayed()
                ui.onNode(hasText("Modern wireless · RemotePairing") and hasClickAction()).assertDoesNotExist()
                ui.onNodeWithText("Legacy IP · 192.0.2.2").performScrollTo().assertIsDisplayed()
            }
        } finally {
            instrumentation.runOnMainSync { tools.state.value = previous }
            val edit = tools.prefs.edit()
            if (asked == null) edit.remove("askedLocal") else edit.putBoolean("askedLocal", asked)
            edit.apply()
        }
    }
}
