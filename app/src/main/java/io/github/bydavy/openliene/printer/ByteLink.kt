package io.github.bydavy.openliene.printer

import java.io.InputStream
import java.io.OutputStream

/**
 * A bidirectional byte stream carrying framed printer protocol traffic.
 *
 * [BluetoothPrinter] backs it with an RFCOMM socket; the simulator backs it
 * with an in-process loopback so both run the same [FramedChannel] code.
 */
interface ByteLink {
    val input: InputStream
    val output: OutputStream
    fun close()
}
