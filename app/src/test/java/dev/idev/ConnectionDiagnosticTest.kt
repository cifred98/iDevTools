package dev.idev

import org.junit.Assert.*
import org.junit.Test

class ConnectionDiagnosticTest {
    @Test fun connectionErrorsKeepStageAndOutcomeSeparate() {
        val reset = ConnectionDiagnostic("lockdown-tcp-connect", "reset", endpoint = "192.0.2.2:62078")
        assertEquals("Initial Lockdown TCP connection: Connection reset or aborted", reset.brief)
        assertTrue(reset.guidance.orEmpty().contains("VPN peer"))
        val denied = ConnectionDiagnostic("lockdown-session", "trust-rejected")
        assertTrue(denied.guidance.orEmpty().contains("Do not ignore"))
        assertNotEquals(reset.brief, denied.brief)
    }

    @Test fun basicInfoSuccessDoesNotClaimHeartbeatReady() {
        val diagnostic = ConnectionDiagnostic("heartbeat", "ok", heartbeat = "unavailable")
        assertEquals("Completed", diagnostic.resultLabel)
        assertTrue(diagnostic.heartbeatLabel.orEmpty().contains("could not start"))
        assertTrue(diagnostic.guidance.orEmpty().contains("additional service connections"))
        assertEquals("Heartbeat acknowledged", diagnostic.copy(heartbeat = "responding").heartbeatLabel)
    }

    @Test fun gatedRemotePairingCannotClaimSupportOrFallback() {
        assertFalse(WirelessTransportPolicy.modernAvailable)
        assertTrue(WirelessTransportPolicy.modernReason.contains("No remote pairing attempt"))
        assertTrue(WirelessTransportPolicy.legacyStatus.startsWith("Legacy wireless"))
    }
}
