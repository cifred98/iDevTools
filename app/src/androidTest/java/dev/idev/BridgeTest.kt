package dev.idev

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID
import java.util.concurrent.FutureTask
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BridgeTest {
    @Test
    fun verifyNativeLockdownExchange() {
        val (local, remote) = ParcelFileDescriptor.createSocketPair()
        val response = FutureTask {
            val input = DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(remote))
            val output = DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(remote))
            val length = input.readInt()
            check(length in 1..8192)
            val request = input.readNBytes(length).decodeToString()
            val reply =
                """<?xml version="1.0"?><plist version="1.0"><dict><key>Value</key><string>fixture-device</string></dict></plist>"""
                    .toByteArray()
            output.writeInt(reply.size)
            output.write(reply)
            output.flush()
            request
        }
        Thread(response).start()
        val link =
            Link(
                object : PortSource {
                    override fun open(remote: Int): Int {
                        check(remote == 62078)
                        return local.detachFd()
                    }

                    override fun close() {
                        local.close()
                    }
                }
            )
        try {
            runBlocking { link.identify() }
            assertEquals("fixture-device", link.uid)
            assertTrue(response.get().contains("UniqueDeviceID"))
        } finally {
            remote.close()
            link.close()
        }
    }

    @Test
    fun vaultRoundTrip() {
        val vault = Vault(InstrumentationRegistry.getInstrumentation().targetContext)
        val uid = UUID.randomUUID().toString()
        try {
            val record = "test data".toByteArray().b64()
            vault.save(uid, record)
            assertEquals(record, vault.load(uid))
        } finally {
            vault.forget(uid)
        }
        assertNull(vault.load(uid))
    }
}
