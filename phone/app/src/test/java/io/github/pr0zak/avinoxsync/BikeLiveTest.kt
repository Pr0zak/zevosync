package io.github.pr0zak.avinoxsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The charging bytes of the live status (57/09), with values seen on the bike; no position in them. */
class BikeLiveTest {
    private fun status(charging: Int, leftS: Int, recording: Int) = ByteArray(66).also {
        it[0] = 79
        it[1] = charging.toByte()
        it[58] = (leftS and 0xFF).toByte()
        it[59] = (leftS shr 8).toByte()
        it[61] = recording.toByte()
    }

    @Test fun bytes_58_59_are_seconds_left() {
        val live = BikeBle.parseLive(status(charging = 1, leftS = 3030, recording = 0))!!
        assertTrue(live.charging)
        assertEquals(3030, live.chargeLeftS)
    }

    @Test fun a_ride_being_recorded_is_not_charging() {
        for (state in listOf(1, 3)) {
            val live = BikeBle.parseLive(status(charging = 0, leftS = 0, recording = state))!!
            assertFalse(live.charging)
            assertEquals(0, live.chargeLeftS)
        }
    }

    @Test fun charging_text_shows_time_left() {
        assertEquals("Charging", chargingText(0))
        assertEquals("Charging", chargingText(60))
        assertEquals("Charging · 15 min left", chargingText(902))
        assertEquals("Charging · 51 min left", chargingText(3030))
        assertEquals("Charging · 1 h 0 min left", chargingText(3599))
        assertEquals("Charging · 2 h 5 min left", chargingText(7500))
        assertEquals("Charging at 174 W · 51 min left", chargingText(3057, 174))
        assertEquals("Charging at 174 W", chargingText(60, 174))
    }

    private fun bytes(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun battery_range_and_heart_rate_monitor() {
        val p = ByteArray(18) + bytes("00000000000000320002001e1e7c006200510040004800390062004d00326d8041cdcc5c41633b010000000001011a00")
        val live = BikeBle.parseLive(p)!!
        assertEquals(99, live.batteryHealth)
        assertEquals(26, live.chargeCycles)
        assertEquals(true, live.heartRateMonitor)
        assertEquals(
            listOf(BikeBle.Range("Eco", 98, 124), BikeBle.Range("Trail", 64, 81), BikeBle.Range("Turbo", 57, 72), BikeBle.Range("Auto", 77, 98)),
            live.ranges,
        )
        p[25] = 0x22
        assertEquals(false, BikeBle.parseLive(p)!!.heartRateMonitor)
    }

    @Test fun values_the_bike_does_not_send_are_not_shown_as_zero() {
        val live = BikeBle.parseLive(status(charging = 0, leftS = 0, recording = 0))!!
        assertEquals(null, live.batteryHealth)
        assertEquals(null, live.chargeCycles)
        assertTrue(live.ranges.isEmpty())
        assertEquals(null, BikeBle.parseLive(ByteArray(58))!!.batteryHealth)
        assertEquals(null, BikeBle.parseLive(ByteArray(58))!!.heartRateMonitor)
    }

    @Test fun charging_power() {
        assertEquals(174, BikeBle.parseChargeW(bytes("00ae007b010001")))
        assertEquals(428, BikeBle.parseChargeW(bytes("00ac013c000001")))
        assertEquals(null, BikeBle.parseChargeW(bytes("000000ae010001")))
        assertEquals(null, BikeBle.parseChargeW(ByteArray(7)))
    }

    @Test fun odometer() {
        assertEquals(1_500_396L, BikeBle.parseOdometerM(bytes("00ece41600000000000000000000000000")))
        assertEquals(null, BikeBle.parseOdometerM(bytes("01")))
        assertEquals(null, BikeBle.parseOdometerM(ByteArray(17)))
    }
}
