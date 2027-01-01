package io.github.bydavy.openliene.printer

import io.github.bydavy.openliene.R
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrinterStatusTest {
    @Test
    fun labelsKnownAlertsAndFallsBackForUnknownCodes() {
        assertEquals(R.string.alert_paper_empty, alertLabelRes(5402))
        assertEquals(R.string.alert_door_open, alertLabelRes(5506))
        assertEquals(R.string.alert_battery_low, alertLabelRes(9005))
        assertEquals(R.string.alert_fallback, alertLabelRes(1234))
    }

    @Test
    fun parsesAlertCodeLists() {
        assertEquals(listOf(5402, 9005), parseAlerts("5402,0,9005"))
        assertEquals(emptyList<Int>(), parseAlerts(""))
        assertEquals(emptyList<Int>(), parseAlerts("0, 0"))
    }

    @Test
    fun parsesStatusAndInfoResponses() {
        val status = parseStatus(
            JSONArray()
                .put("20")
                .put("0")
                .put("5402,0")
                .put("")
                .put("4"),
        )
        requireNotNull(status)
        assertEquals(20, status.state)
        assertEquals(listOf(5402), status.alerts)
        assertEquals(4, status.battery)
        assertTrue(status.hasAlert)
        assertEquals(R.string.alert_paper_empty, status.headlineRes())

        val info = parseInfo(
            JSONArray()
                .put("Liene N200 Pro")
                .put("")
                .put("SN123456")
                .put("")
                .put("1.2.3"),
            "AA:BB:CC:DD:EE:FF",
        )
        requireNotNull(info)
        assertEquals("Liene N200 Pro", info.model)
        assertEquals("SN123456", info.serial)
        assertEquals("1.2.3", info.firmware)
        assertEquals("AA:BB:CC:DD:EE:FF", info.bluetooth)
    }

    @Test
    fun rejectsMalformedStatusResponses() {
        assertNull(parseStatus("not an array"))
        assertNull(parseStatus(JSONArray().put("not-a-number")))
        assertNull(parseInfo("not an array", "AA:BB"))
    }

    @Test
    fun reportsHeadlinesForPrinterStates() {
        val ready = PrinterStatus(state = 20, subState = 0, alerts = emptyList(), battery = 4)
        val printing = ready.copy(state = 40)
        val error = ready.copy(state = 60)
        val unknown = ready.copy(state = 999)

        assertEquals(R.string.status_ready, ready.headlineRes())
        assertEquals(R.string.status_printing, printing.headlineRes())
        assertEquals(R.string.status_error, error.headlineRes())
        assertFalse(ready.hasAlert)
        assertTrue(error.hasAlert)
        assertEquals(R.string.status_unknown, unknown.headlineRes())
    }

    @Test
    fun labelsJobStates() {
        assertEquals(R.string.status_printing, jobStateLabelRes(3))
        assertEquals(R.string.job_state_aborted, jobStateLabelRes(7))
        assertEquals(R.string.job_state_canceled, jobStateLabelRes(8))
        assertEquals(R.string.job_state_finished, jobStateLabelRes(9))
        assertEquals(R.string.job_state_pending, jobStateLabelRes(4))
        assertEquals(R.string.job_state_pending, jobStateLabelRes(null))
    }
}
