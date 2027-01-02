package io.github.bydavy.openliene.printer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import io.github.bydavy.openliene.protocol.Frame
import io.github.bydavy.openliene.protocol.RpcResponse
import io.github.bydavy.openliene.protocol.SPP_UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Timer
import java.util.TimerTask
import java.util.UUID

private const val RETRY_DELAY_MS = 500L
private const val DEFAULT_CONNECT_TIMEOUT_MS = 15_000

/**
 * Bluetooth Classic SPP transport for the printer.
 *
 * The printer's data channel is RFCOMM channel 1. Android's public API goes
 * through SDP first; some printer firmwares do not answer that query, so we
 * also try the direct channel as a fallback (the same approach as the desktop
 * client). Framing, request correlation, and upload pacing live in
 * [FramedChannel] so the simulator can run the same session code.
 */
class BluetoothPrinter(
    private val adapter: BluetoothAdapter,
    private val log: (String) -> Unit,
) : PrinterTransport {
    private var socket: BluetoothSocket? = null
    private var channel: FramedChannel? = null
    private var device: BluetoothDevice? = null

    override val name: String?
        @SuppressLint("MissingPermission")
        get() = device?.name

    override val address: String?
        @SuppressLint("MissingPermission")
        get() = device?.address

    override val isConnected: Boolean
        get() = socket?.isConnected == true && channel?.isOpen == true

    @SuppressLint("MissingPermission")
    fun preferredPrinter(): BluetoothDevice? {
        val devices = runCatching { adapter.bondedDevices?.toList().orEmpty() }
            .getOrDefault(emptyList())
        return devices.firstOrNull { matches(it.name) }
            ?: devices.firstOrNull { matches(it.address) }
    }

    @SuppressLint("MissingPermission")
    override suspend fun connect() {
        if (runCatching { adapter.isEnabled == true }.getOrDefault(false).not()) {
            throw IOException(
                "Bluetooth is off or access was denied. Turn it on, then connect again.",
            )
        }
        val target = preferredPrinter()
            ?: throw IOException(
                "No paired Liene printer found. Pair it in Android's Bluetooth settings first.",
            )
        connect(target)
    }

    @SuppressLint("MissingPermission")
    suspend fun connect(device: BluetoothDevice, timeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS) {
        withContext(Dispatchers.IO) {
            closeNow()
            runCatching { adapter.cancelDiscovery() }
            log("Opening Bluetooth serial channel to ${device.name ?: device.address}")

            var lastError: Exception? = null

            suspend fun attempt(label: String, factory: () -> BluetoothSocket): Boolean {
                var candidate: BluetoothSocket? = null
                var opened: FramedChannel? = null
                return try {
                    val sock = factory()
                    candidate = sock
                    connectWithWatchdog(sock, timeoutMs)
                    opened = FramedChannel(SocketLink(sock), log)
                    socket = sock
                    channel = opened
                    this@BluetoothPrinter.device = device
                    log("Connected ($label)")
                    true
                } catch (e: SecurityException) {
                    opened?.closeNow()
                    runCatching { candidate?.close() }
                    throw IOException("Bluetooth permission was denied", e)
                } catch (e: Exception) {
                    lastError = e
                    log("$label failed: ${e.message ?: e.javaClass.simpleName}")
                    opened?.closeNow()
                    channel = null
                    socket = null
                    this@BluetoothPrinter.device = null
                    runCatching { candidate?.close() }
                    delay(RETRY_DELAY_MS)
                    false
                }
            }

            if (attempt("SPP service record") {
                    device.createRfcommSocketToServiceRecord(UUID.fromString(SPP_UUID))
                }) {
                return@withContext
            }
            if (attempt("insecure SPP service record") {
                    device.createInsecureRfcommSocketToServiceRecord(UUID.fromString(SPP_UUID))
                }) {
                return@withContext
            }
            if (attempt("RFCOMM channel 1") { channelSocket(device, insecure = false) }) {
                return@withContext
            }
            if (attempt("insecure RFCOMM channel 1") { channelSocket(device, insecure = true) }) {
                return@withContext
            }

            throw IOException(
                "Could not open the printer's Bluetooth serial channel" +
                    (lastError?.message?.let { ": $it" } ?: ""),
                lastError,
            )
        }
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

    override suspend fun close() = withContext(Dispatchers.IO) { closeNow() }

    private fun closeNow() {
        channel?.closeNow()
        channel = null
        socket = null
        device = null
    }

    /**
     * A blocking Bluetooth connect cannot be cancelled by coroutine timeout,
     * so close the socket from a timer if it does not complete in time.
     */
    @SuppressLint("MissingPermission")
    private fun connectWithWatchdog(socket: BluetoothSocket, timeoutMs: Int) {
        val timer = Timer(true)
        timer.schedule(
            object : TimerTask() {
                override fun run() = runCatching { socket.close() }.let { }
            },
            timeoutMs.toLong(),
        )
        try {
            socket.connect()
        } finally {
            timer.cancel()
        }
    }

    @Suppress("PrivateApi")
    private fun channelSocket(device: BluetoothDevice, insecure: Boolean): BluetoothSocket {
        val name = if (insecure) "createInsecureRfcommSocket" else "createRfcommSocket"
        val method = device.javaClass.getMethod(name, Int::class.javaPrimitiveType)
        return method.invoke(device, 1) as BluetoothSocket
    }

    private fun matches(name: String?): Boolean {
        val lower = name?.lowercase() ?: return false
        return lower.contains("liene") ||
            lower.contains("pearl") ||
            lower.contains("hannto")
    }

    /** Adapts an RFCOMM [BluetoothSocket] to the byte-stream abstraction. */
    private class SocketLink(private val socket: BluetoothSocket) : ByteLink {
        override val input: InputStream = socket.inputStream
        override val output: OutputStream = socket.outputStream

        override fun close() {
            runCatching { input.close() }
            runCatching { output.close() }
            runCatching { socket.close() }
        }
    }
}
