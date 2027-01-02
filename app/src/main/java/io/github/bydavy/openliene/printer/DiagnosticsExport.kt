package io.github.bydavy.openliene.printer

import io.github.bydavy.openliene.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Machine-readable diagnostics export.
 *
 * The Diagnostics card shows plain timestamped lines; this renders the same
 * state as JSON so users can attach it to issue reports and agents can parse
 * it mechanically.
 */
object DiagnosticsExport {
    const val FORMAT = "open-liene-diagnostics"
    const val SCHEMA_VERSION = 1

    private val timestampedLine = Regex("""^(\d{2}:\d{2}:\d{2}) (.*)$""")

    fun buildJson(state: PrinterUiState, exportedAt: Instant = Instant.now()): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("schemaVersion", SCHEMA_VERSION)
        root.put("exportedAt", exportedAt.toString())

        val app = JSONObject()
        app.put("versionName", BuildConfig.VERSION_NAME)
        root.put("app", app)

        root.put("printer", printerJson(state))
        root.put("entries", entriesJson(state.log))
        return root.toString(2)
    }

    private fun printerJson(state: PrinterUiState): JSONObject {
        val printer = JSONObject()
        state.info?.let {
            printer.put("model", it.model)
            printer.put("serial", it.serial)
            printer.put("firmware", it.firmware)
        }
        printer.put("connected", state.connection.connected)
        state.connection.name?.let { printer.put("name", it) }
        state.status?.let { status ->
            printer.put("stateCode", status.state)
            status.battery?.let { printer.put("battery", it) }
            val alerts = JSONArray()
            status.alerts.forEach { code -> alerts.put(code) }
            printer.put("alerts", alerts)
        }
        return printer
    }

    private fun entriesJson(log: List<String>): JSONArray {
        val entries = JSONArray()
        log.forEach { line ->
            val entry = JSONObject()
            val match = timestampedLine.matchEntire(line)
            if (match != null) {
                entry.put("time", match.groupValues[1])
                entry.put("message", match.groupValues[2])
            } else {
                entry.put("message", line)
            }
            entries.put(entry)
        }
        return entries
    }
}
