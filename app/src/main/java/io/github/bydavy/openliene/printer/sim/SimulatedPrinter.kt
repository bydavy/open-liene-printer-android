package io.github.bydavy.openliene.printer.sim

import io.github.bydavy.openliene.printer.ByteLink
import io.github.bydavy.openliene.printer.FramedChannel
import io.github.bydavy.openliene.printer.PrinterTransport
import io.github.bydavy.openliene.protocol.Frame
import io.github.bydavy.openliene.protocol.RpcResponse
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val BYTE_MASK = 0xFF

/**
 * In-process fake printer implementing [PrinterTransport].
 *
 * It speaks the real framed protocol over [LoopbackPipe] and shares
 * [FramedChannel] with [io.github.bydavy.openliene.printer.BluetoothPrinter],
 * so JVM tests and debug builds exercise the same request/upload loop and
 * frame codec as real hardware.
 */
class SimulatedPrinter(
    private val config: SimulatedPrinterConfig = SimulatedPrinterConfig(),
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : PrinterTransport {
    private var channel: FramedChannel? = null
    private var device: SimulatedDevice? = null

    override val isConnected: Boolean
        get() = channel?.isOpen == true

    override val name: String?
        get() = config.deviceName

    override val address: String?
        get() = config.bluetoothAddress

    override suspend fun connect() {
        close()
        val nextDevice = SimulatedDevice(config, clock)
        val nextChannel = FramedChannel(LoopbackPipe(nextDevice), log)
        device = nextDevice
        channel = nextChannel
    }

    override suspend fun request(method: String, params: Any?, timeoutMs: Int): RpcResponse =
        (channel ?: throw IOException("Printer is not connected"))
            .request(method, params, timeoutMs)

    override suspend fun upload(
        frames: List<Frame>,
        frameDelayMs: Long,
        onProgress: (sent: Int, total: Int) -> Unit,
    ) {
        (channel ?: throw IOException("Printer is not connected"))
            .upload(frames, frameDelayMs, onProgress)
    }

    override suspend fun close() {
        val current = channel
        channel = null
        device = null
        current?.close()
    }

    /** File bytes reassembled from the data frames the fake received for [jobId]. */
    fun uploadedBytes(jobId: Int): ByteArray? = device?.uploadedBytes(jobId)

    /** Protocol violations seen by the fake (bad job id, duplicate frame, ...). */
    fun violations(): List<String> = device?.violations().orEmpty()
}

/**
 * In-memory [ByteLink] whose client writes run [device] synchronously; the
 * response bytes become readable from [input] on the channel reader thread.
 */
internal class LoopbackPipe(
    private val device: SimulatedDevice,
) : ByteLink {
    private val lock = Object()
    private val pending = ArrayDeque<ByteArray>()
    private var clientClosed = false
    private var peerClosed = false

    override val input: InputStream = object : InputStream() {
        override fun read(): Int {
            val single = ByteArray(1)
            val count = read(single, 0, 1)
            return if (count <= 0) -1 else single[0].toInt() and BYTE_MASK
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            synchronized(lock) {
                if (length == 0) {
                    0
                } else {
                    while (pending.isEmpty() && !clientClosed && !peerClosed) {
                        lock.wait()
                    }
                    if (clientClosed) throw IOException("Stream closed")
                    val chunk = pending.firstOrNull()
                    if (chunk == null) {
                        -1
                    } else {
                        val count = minOf(length, chunk.size)
                        chunk.copyInto(buffer, offset, 0, count)
                        if (count == chunk.size) {
                            pending.removeFirst()
                        } else {
                            pending[0] = chunk.copyOfRange(count, chunk.size)
                        }
                        count
                    }
                }
            }
    }

    override val output: OutputStream = object : OutputStream() {
        override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            val bytes = buffer.copyOfRange(offset, offset + length)
            val reply = synchronized(lock) {
                if (clientClosed || peerClosed) {
                    throw IOException("Printer closed the connection")
                }
                device.receive(bytes)
            }
            when {
                reply == null -> synchronized(lock) {
                    peerClosed = true
                    lock.notifyAll()
                }
                reply.isNotEmpty() -> synchronized(lock) {
                    pending.addLast(reply)
                    lock.notifyAll()
                }
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            clientClosed = true
            pending.clear()
            lock.notifyAll()
        }
    }
}
