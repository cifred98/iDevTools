package dev.idev

import org.junit.Assert.*
import org.junit.Test

class DeviceIpTest {
    @Test fun acceptsTailnetAndLan() {
        for (ip in listOf("100.64.0.1", "100.127.255.254", "192.168.10.2"))
            assertTrue(ip, validDeviceIp(ip))
    }

    @Test fun rejectsMalformedAndNonDeviceAddresses() {
        for (ip in listOf("", "100.64.0", "100.64.0.256", "100.64.0.01", "100.64.0.1:62078",
            "host", "127.0.0.1", "0.0.0.0", "224.0.0.1", "1.2..4", "1.2.3.-1"))
            assertFalse(ip, validDeviceIp(ip))
    }

    @Test fun worksWithoutDiscoveryAndRetainsFallback() {
        val ip = "100.64.1.2"
        assertEquals(listOf(ip), networkOptions(ip, emptyList()))
        assertEquals(listOf(ip, "192.168.1.2"), networkOptions(ip, listOf("192.168.1.2", ip)))
        assertTrue(networkOptions(null, emptyList()).isEmpty())
    }
}
