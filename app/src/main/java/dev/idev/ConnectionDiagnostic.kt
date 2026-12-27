package dev.idev

/** An in-memory connection trace. It contains no pairing records or protocol messages. */
data class ConnectionDiagnostic(
    val stage: String,
    val outcome: String,
    val endpoint: String? = null,
    val localEndpoint: String? = null,
    val heartbeat: String = "not-checked",
    val elapsedMs: Long = 0,
) {
    val stageLabel: String get() = when (stage) {
        "usb-connect" -> "USB service connection"
        "lockdown-tcp-connect" -> "Initial Lockdown TCP connection"
        "lockdown-session" -> "Lockdown trust / TLS session"
        "device-identity" -> "Verify paired device identity"
        "device-info" -> "Read device information"
        "service-tcp-connect" -> "Negotiated service TCP connection"
        "service-handshake" -> "Service negotiation / TLS"
        "coredevice-start" -> "Start CoreDevice service"
        "coredevice-tunnel" -> "CoreDevice tunnel setup"
        "rsd-connect" -> "Connect inside CoreDevice tunnel"
        "rsd-handshake" -> "Remote Service Discovery"
        "rsd-service-list" -> "Read Remote Service Directory"
        "wireless-setup" -> "Enable Wi-Fi access"
        "heartbeat" -> "Wireless heartbeat"
        "local-preflight" -> "Local pairing / connection setup"
        else -> "Prepare request"
    }

    val resultLabel: String get() = when (outcome) {
        "ok" -> "Completed"
        "timeout" -> "Timed out"
        "refused" -> "Connection refused"
        "reset" -> "Connection reset or aborted"
        "no-route" -> "Network or host unreachable"
        "permission-denied" -> "Network access denied"
        "closed" -> "Connection closed"
        "socket-error" -> "Socket error"
        "trust-rejected" -> "Pairing or access rejected"
        "different-device" -> "Unexpected iPhone identity"
        "device-locked-or-consent" -> "Device locked or consent needed"
        "tls-failed" -> "Secure session failed"
        "not-connected" -> "Device not connected"
        "service-unavailable" -> "Service unavailable"
        "interrupted" -> "Native operation interrupted"
        "not-verified" -> "Local setup not verified"
        else -> "Protocol or device error"
    }

    val heartbeatLabel: String? get() = when (heartbeat) {
        "responding" -> "Heartbeat acknowledged"
        "waiting" -> "Heartbeat opened; awaiting response"
        "restarting" -> "Previous heartbeat ended; restarting"
        "unavailable" -> "Basic info succeeded, but heartbeat could not start"
        "timed-out" -> "Basic info succeeded, but heartbeat startup timed out"
        else -> null
    }

    val brief: String get() = "$stageLabel: $resultLabel"

    val guidance: String? get() = when (outcome) {
        "no-route", "timeout" -> "Check that the selected address is reachable through your intended network and that replies can return. A VPN ping alone does not establish service connectivity."
        "refused", "reset", "closed" -> "Check that the iPhone is awake and permits this connection. The wireless service can be unavailable to a VPN peer even if the network is reachable. Compare with an approved local Wi-Fi connection."
        "permission-denied" -> "Check the app's local network permission and the VPN's approved routes and access policy."
        "different-device" -> "The endpoint did not identify itself as the selected iPhone. Check the address and choose the correct device; no connection was accepted."
        "trust-rejected", "tls-failed", "not-verified" -> "Reconnect over USB and verify this iPhone's existing trusted pairing. Do not ignore a trust or identity error."
        "device-locked-or-consent" -> "Unlock your iPhone and respond to its own approval prompts."
        "service-unavailable" -> "This service may not be exposed for this OS or transport. Check Developer Mode and the developer image."
        else -> when (heartbeat) {
            "unavailable", "timed-out" -> "The basic connection succeeded, but tools using additional service connections may fail. Check the heartbeat and developer-service status separately."
            else -> null
        }
    }
}

/** Direct RemotePairing must not be offered until the dependency's mutual peer
 * authentication is verified. Classic USB / Wi-Fi remains an explicit option. */
object WirelessTransportPolicy {
    const val modernAvailable = false
    const val modernStatus = "Unavailable in this build"
    const val modernReason = "Device-side peer authentication of the RemotePairing dependency is not yet verified. No remote pairing attempt or automatic transport fallback will be made."
    const val legacyStatus = "Legacy wireless: use a previously trusted iPhone on an allowed network. VPN support depends on iOS and the network policy."
}
