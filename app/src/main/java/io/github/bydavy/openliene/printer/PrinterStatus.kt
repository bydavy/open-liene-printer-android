package io.github.bydavy.openliene.printer

import androidx.annotation.StringRes
import io.github.bydavy.openliene.R
import org.json.JSONArray
import org.json.JSONObject

data class PrinterStatus(
    val state: Int,
    val subState: Int,
    val alerts: List<Int>,
    val battery: Int?,
) {
    val hasAlert: Boolean
        get() = alerts.isNotEmpty() || state == 60

    @StringRes
    fun headlineRes(): Int = when {
        alerts.isNotEmpty() -> alertLabelRes(alerts.first())
        state == 10 -> R.string.status_initializing
        state == 20 -> R.string.status_ready
        state == 30 -> R.string.status_sleeping
        state == 40 -> R.string.status_printing
        state == 50 -> R.string.status_powered_off
        state == 60 -> R.string.status_error
        else -> R.string.status_unknown
    }
}

data class DeviceInfo(
    val model: String,
    val serial: String,
    val firmware: String,
    val bluetooth: String,
)

fun parseStatus(result: Any?): PrinterStatus? {
    val values = result as? JSONArray ?: return null
    val state = values.optString(0).toIntOrNull() ?: return null
    val sub = values.optString(1).toIntOrNull() ?: 0
    return PrinterStatus(
        state = state,
        subState = sub,
        alerts = parseAlerts(values.optString(2)),
        battery = values.optString(4).toIntOrNull(),
    )
}

fun parseInfo(result: Any?, bluetoothAddress: String): DeviceInfo? {
    val values = result as? JSONArray ?: return null
    fun cell(index: Int): String =
        values.optString(index).takeIf { it.isNotBlank() } ?: "—"
    return DeviceInfo(
        model = cell(0),
        serial = cell(2),
        firmware = cell(4),
        bluetooth = bluetoothAddress.ifBlank { "—" },
    )
}

fun parseAlerts(value: String): List<Int> =
    Regex("""\d+""")
        .findAll(value)
        .mapNotNull { it.value.toIntOrNull() }
        .filter { it != 0 }
        .toList()

@StringRes
fun alertLabelRes(code: Int): Int = when (code) {
    5402 -> R.string.alert_paper_empty
    5403 -> R.string.alert_paper_jam
    5414 -> R.string.alert_paper_not_picked
    5417 -> R.string.alert_paper_not_removed
    5418 -> R.string.alert_paper_detection
    5419, 5420 -> R.string.alert_paper_feed
    5506 -> R.string.alert_door_open
    6002 -> R.string.alert_reboot
    8101 -> R.string.alert_ribbon_empty
    8103 -> R.string.alert_ribbon_jam
    8106, 8199 -> R.string.alert_ribbon_error
    9002 -> R.string.alert_battery_hot
    9004 -> R.string.alert_battery_temp
    9005 -> R.string.alert_battery_low
    else -> R.string.alert_fallback
}

@StringRes
fun jobStateLabelRes(state: Int?): Int = when (state) {
    3 -> R.string.status_printing
    7 -> R.string.job_state_aborted
    8 -> R.string.job_state_canceled
    9 -> R.string.job_state_finished
    else -> R.string.job_state_pending
}

/**
 * The printer reports battery as a 0–4 level (the vendor battery painter uses
 * 0/25/50/75/100% fill), not a percentage. `4` means full.
 */
@StringRes
fun batteryLabelRes(level: Int): Int = when (level) {
    0 -> R.string.battery_empty
    1 -> R.string.battery_low
    2 -> R.string.battery_50
    3 -> R.string.battery_75
    4 -> R.string.battery_full
    else -> R.string.battery_unknown
}

fun isBatteryLow(level: Int): Boolean = level <= 1
