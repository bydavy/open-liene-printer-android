package io.github.bydavy.openliene

import android.app.Application
import android.bluetooth.BluetoothManager
import io.github.bydavy.openliene.printer.BluetoothPrinter
import io.github.bydavy.openliene.printer.PrinterRepository
import io.github.bydavy.openliene.printer.PrinterTransport
import io.github.bydavy.openliene.printer.sim.SimulatedPrinter

class LieneApplication : Application() {
    /** Debug only: set from a launch intent to use the simulated printer. */
    internal var simulatePrinter: Boolean = false

    val repository: PrinterRepository by lazy {
        PrinterRepository(transportFactory = ::createTransport)
    }

    private fun createTransport(log: (String) -> Unit): PrinterTransport? {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (BuildConfig.DEBUG && (simulatePrinter || adapter == null)) {
            return SimulatedPrinter(log = log)
        }
        return adapter?.let { BluetoothPrinter(it, log) }
    }
}
