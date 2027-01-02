package io.github.bydavy.openliene.printer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DiagnosticsExportTest {
    private val fixedTime = Instant.parse("2027-01-01T23:30:00Z")

    @Test
    fun exportsFormatAndVersion() {
        val json = JSONObject(DiagnosticsExport.buildJson(PrinterUiState(), fixedTime))
        assertEquals("open-liene-diagnostics", json.getString("format"))
        assertEquals(1, json.getInt("schemaVersion"))
        assertEquals("2027-01-01T23:30:00Z", json.getString("exportedAt"))
    }

    @Test
    fun splitsTimestampedLogLines() {
        val state = PrinterUiState(
            log = listOf(
                "23:29:58 → GET_PROP (id 3)",
                "no timestamp here",
            ),
        )
        val entries = JSONObject(DiagnosticsExport.buildJson(state, fixedTime))
            .getJSONArray("entries")
        assertEquals(2, entries.length())
        assertEquals("23:29:58", entries.getJSONObject(0).getString("time"))
        assertEquals("→ GET_PROP (id 3)", entries.getJSONObject(0).getString("message"))
        assertFalse(entries.getJSONObject(1).has("time"))
        assertEquals("no timestamp here", entries.getJSONObject(1).getString("message"))
    }

    @Test
    fun includesPrinterContext() {
        val state = PrinterUiState(
            connection = ConnectionState(connected = true, name = "Liene Pearl N200 Pro-1234"),
            info = DeviceInfo("Liene N200 Pro", "SN123", "1.2.3", "AA:BB:CC:DD:EE:FF"),
            status = PrinterStatus(state = 20, subState = 0, alerts = listOf(5402), battery = 4),
        )
        val printer = JSONObject(DiagnosticsExport.buildJson(state, fixedTime))
            .getJSONObject("printer")
        assertEquals("Liene N200 Pro", printer.getString("model"))
        assertEquals("SN123", printer.getString("serial"))
        assertTrue(printer.getBoolean("connected"))
        assertEquals("Liene Pearl N200 Pro-1234", printer.getString("name"))
        assertEquals(20, printer.getInt("stateCode"))
        assertEquals(4, printer.getInt("battery"))
        assertEquals(5402, printer.getJSONArray("alerts").getInt(0))
    }

    @Test
    fun emptyStateStillExports() {
        val json = JSONObject(DiagnosticsExport.buildJson(PrinterUiState(), fixedTime))
        assertEquals(0, json.getJSONArray("entries").length())
        assertFalse(json.getJSONObject("printer").getBoolean("connected"))
        assertFalse(json.getJSONObject("printer").has("model"))
    }
}
