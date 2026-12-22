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
    }
}
