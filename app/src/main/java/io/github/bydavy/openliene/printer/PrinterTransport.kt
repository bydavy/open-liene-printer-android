package io.github.bydavy.openliene.printer

import io.github.bydavy.openliene.protocol.Frame
import io.github.bydavy.openliene.protocol.RpcResponse

/**
 * The framed JSON-RPC session [PrinterRepository] drives.
 *
 * Implemented by [BluetoothPrinter] (RFCOMM) and by the debug simulator, so
 * the repository's connect/print/poll state machine is testable on the JVM.
 */
interface PrinterTransport {
    val isConnected: Boolean
    val name: String?
    val address: String?

    /** Opens the link (for Bluetooth: finds the paired printer and connects). */
    suspend fun connect()

    suspend fun request(method: String, params: Any?, timeoutMs: Int = 20_000): RpcResponse

    suspend fun upload(
        frames: List<Frame>,
        frameDelayMs: Long = 20,
        onProgress: (sent: Int, total: Int) -> Unit,
    )

    suspend fun close()
}
