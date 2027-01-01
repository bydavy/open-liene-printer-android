package io.github.bydavy.openliene.printer

import io.github.bydavy.openliene.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryTest {
    @Test
    fun mapsTheFourLevelBatteryScale() {
        assertEquals(R.string.battery_empty, batteryLabelRes(0))
        assertEquals(R.string.battery_low, batteryLabelRes(1))
        assertEquals(R.string.battery_50, batteryLabelRes(2))
        assertEquals(R.string.battery_75, batteryLabelRes(3))
        assertEquals(R.string.battery_full, batteryLabelRes(4))
    }

    @Test
    fun onlyEmptyOrLowWarns() {
        assertTrue(isBatteryLow(0))
        assertTrue(isBatteryLow(1))
        assertFalse(isBatteryLow(2))
        assertFalse(isBatteryLow(4))
    }
}
