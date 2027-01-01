package io.github.bydavy.openliene.printer

import kotlinx.coroutines.flow.StateFlow

/**
 * The printer-facing operations the UI layer needs.
 *
 * [PrinterRepository] implements it; ViewModel tests inject a fake instead of
 * a Bluetooth-backed repository.
 */
interface PrinterController {
    val state: StateFlow<PrinterUiState>

    fun connect()
    fun disconnect()
    fun refresh()
    fun resumePrinter()
    fun cancelJob()
    fun clearError()
    fun clearJob()
}
