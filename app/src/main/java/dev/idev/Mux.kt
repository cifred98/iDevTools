package dev.idev

import android.hardware.usb.*
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

// A single reader owns USB IN. Each native service gets a separate Unix socket.
interface PortSource : Closeable {
    fun open(remote: Int): Int
}

class Mux(manager: UsbManager, device: UsbDevice) : PortSource {
    private val usb = checkNotNull(manager.openDevice(device)) { "USB permission required" }
    private val channels = ConcurrentHashMap<Int, Channel>()
    private val ports = AtomicInteger((10000..45000).random())
    @Volatile private var closed = false
    private lateinit var input: UsbEndpoint
    private lateinit var output: UsbEndpoint

    fun start(device: UsbDevice) {
        val (config, iface) =
            (0 until device.configurationCount)
                .map(device::getConfiguration)
                .flatMap { c -> (0 until c.interfaceCount).map { c to c.getInterface(it) } }
                .lastOrNull { (_, i) ->
                    i.interfaceClass == 255 &&
                        i.interfaceSubclass == 254 &&
                        i.interfaceProtocol == 2
                } ?: error("No Apple USB multiplexing interface. Unlock the iPhone and reconnect.")
        if (device.configurationCount > 1) usb.setConfiguration(config)
        check(usb.claimInterface(iface, true)) { "Cannot claim USB interface" }
        val endpoints =
            (0 until iface.endpointCount).map(iface::getEndpoint).filter {
                it.type == UsbConstants.USB_ENDPOINT_XFER_BULK
            }
        input = endpoints.first { it.direction == UsbConstants.USB_DIR_IN }
        output = endpoints.first { it.direction == UsbConstants.USB_DIR_OUT }
        send(ByteBuffer.allocate(20).putInt(0).putInt(20).putInt(1).putLong(0).array())
        val buf = ByteArray(65536)
        val n = usb.bulkTransfer(input, buf, buf.size, 2000)
        android.util.Log.i(
            "iDevMux",
            "Negotiation $n bytes, version " + ByteBuffer.wrap(buf).getInt(8),
        )
        check(n >= 20 && ByteBuffer.wrap(buf).getInt(8) == 1) {
            "USB negotiation failed. Reconnect the cable."
        }
        thread(isDaemon = true, name = "iPhone USB") {
            try {
                val frames = Frames()
                while (!closed) {
                    val size = usb.bulkTransfer(input, buf, buf.size, 500)
                    if (size <= 0) continue
                    frames.accept(buf, size) { b ->
                        val local = b.getShort(10).toInt() and 65535
                        channels[local]?.receive(b, b.limit())
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("iDevMux", "Reader", e)
                close()
            }
        }
    }

    @Synchronized
    private fun send(bytes: ByteArray) {
        check(!closed && usb.bulkTransfer(output, bytes, bytes.size, 3000) == bytes.size) {
            "USB write failed"
        }
        if (bytes.size % output.maxPacketSize == 0) usb.bulkTransfer(output, ByteArray(0), 0, 1000)
    }

    override fun open(remote: Int): Int {
        val local = ports.incrementAndGet() and 65535
        val (endpoint, peer) = ParcelFileDescriptor.createSocketPair()
        val channel = Channel(local, remote, endpoint)
        channels[local] = channel
        try {
            channel.packet(2)
            if (
                !channel.ready.await(5, java.util.concurrent.TimeUnit.SECONDS) ||
                    channels[local] !== channel
            )
                error("USB service unavailable")
            return peer.detachFd()
        } catch (e: Exception) {
            peer.close()
            channel.close()
            throw e
        }
    }

    private inner class Channel(val local: Int, val remote: Int, val fd: ParcelFileDescriptor) {
        val ready = java.util.concurrent.CountDownLatch(1)
        private var seq = 0
        private var ack = 0
        private val sink = ParcelFileDescriptor.AutoCloseOutputStream(fd)
        @Volatile var credit = 0

        @Synchronized
        fun packet(flags: Int, data: ByteArray = ByteArray(0)) {
            send(frame(local, remote, seq, ack, flags, data))
            seq += data.size + if (flags and 3 != 0) 1 else 0
        }

        @Synchronized
        fun receive(b: ByteBuffer, length: Int) {
            if ((b.getShort(8).toInt() and 65535) != remote) return
            val flags = b.get(21).toInt()
            if (flags and 4 != 0) {
                close()
                return
            }
            credit = ((b.getShort(22).toInt() and 65535) shl 8) - (seq - b.getInt(16))
            if (flags and 2 != 0 && seq == 1 && ack == 0) {
                ack = b.getInt(12) + 1
                packet(16)
                ready.countDown()
                thread(isDaemon = true, name = "Apple service $remote") {
                    try {
                        val src = ParcelFileDescriptor.AutoCloseInputStream(fd)
                        val bytes = ByteArray(12288)
                        while (channels[local] === this) {
                            if (credit <= 0) {
                                Thread.sleep(10)
                                continue
                            }
                            val n = src.read(bytes, 0, minOf(bytes.size, credit))
                            if (n < 0) break
                            synchronized(this) {
                                credit -= n
                                packet(16, bytes.copyOf(n))
                            }
                        }
                    } catch (e: Exception) {
                        if (!closed && channels[local] === this)
                            android.util.Log.w("iDevMux", "Writer", e)
                    } finally {
                        runCatching { packet(20) }
                        close()
                    }
                }
            }
            val offset = 8 + ((b.get(20).toInt() ushr 4 and 15) * 4)
            if (offset in 28 until length) {
                if (b.getInt(12) == ack) {
                    try {
                        sink.write(b.array(), b.arrayOffset() + offset, length - offset)
                    } catch (e: Exception) {
                        android.util.Log.w("iDevMux", "Receiver", e)
                        close()
                        return
                    }
                    ack += length - offset
                }
                packet(16)
            }
            if (flags and 1 != 0) {
                ack++
                packet(16)
                close()
            }
        }

        fun close() {
            channels.remove(local, this)
            ready.countDown()
            fd.close()
        }
    }

    override fun close() {
        closed = true
        channels.values.forEach { it.close() }
        usb.close()
    }
}
