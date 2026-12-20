package io.github.pr0zak.avinoxsync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure unit tests for [ChargeDetector]. */
class ChargeDetectorTest {
    private fun run(vararg readings: ChargeDetector.Reading): List<Boolean> {
        var state = ChargeDetector.State()
        return readings.map { r ->
            val out = ChargeDetector.evaluate(state, r)
            state = out.state
            out.notify
        }
    }

    @Test fun fires_when_charging_stops_while_still_plugged_in() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 70, charging = true, plugged = true, chargeLimit = null),
            ChargeDetector.Reading(batteryPct = 79, charging = true, plugged = true, chargeLimit = null),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = null),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = null),
        )
        assertTrue(fired == listOf(false, false, true, false))
    }

    @Test fun fires_when_battery_reaches_charge_limit_and_only_once() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 78, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 79, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
        )
        assertTrue(fired == listOf(false, false, true, false, false, false))
    }

    @Test fun fires_at_100_when_no_charge_limit() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 98, charging = true, plugged = true, chargeLimit = null),
            ChargeDetector.Reading(batteryPct = 99, charging = true, plugged = true, chargeLimit = null),
            ChargeDetector.Reading(batteryPct = 100, charging = true, plugged = true, chargeLimit = null),
            ChargeDetector.Reading(batteryPct = 100, charging = false, plugged = true, chargeLimit = null),
        )
        assertTrue(fired == listOf(false, false, true, false))
    }

    @Test fun does_not_fire_when_unplugged_mid_charge() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 50, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 65, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 65, charging = false, plugged = false, chargeLimit = 80),
        )
        assertTrue(fired.none { it })
    }

    @Test fun does_not_fire_when_unplugged_at_full_or_above_limit() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 100, charging = false, plugged = false, chargeLimit = null),
            ChargeDetector.Reading(batteryPct = 95, charging = false, plugged = false, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = false, chargeLimit = 80),
        )
        assertTrue(fired.none { it })
    }

    @Test fun does_not_fire_cold_when_already_plugged_and_not_charging() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
        )
        assertTrue(fired.none { it })
    }

    @Test fun resets_when_unplugged_and_fires_on_next_session() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 70, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = false, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 50, charging = false, plugged = false, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 50, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
        )
        assertTrue(fired == listOf(false, true, false, false, false, true))
    }

    @Test fun resets_when_charging_restarts_after_limit_raised() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 75, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
            // User raises limit from 80% to 95%; bike starts charging again while still plugged in.
            ChargeDetector.Reading(batteryPct = 80, charging = true, plugged = true, chargeLimit = 95),
            ChargeDetector.Reading(batteryPct = 90, charging = true, plugged = true, chargeLimit = 95),
            ChargeDetector.Reading(batteryPct = 95, charging = false, plugged = true, chargeLimit = 95),
        )
        assertTrue(fired == listOf(false, true, false, false, true))
    }

    @Test fun resets_when_limit_raised_while_still_charging_at_old_limit() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 79, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = true, plugged = true, chargeLimit = 95),
            ChargeDetector.Reading(batteryPct = 95, charging = true, plugged = true, chargeLimit = 95),
        )
        assertTrue(fired == listOf(false, true, false, true))
    }

    @Test fun does_not_refire_on_brief_trickle_at_limit() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 75, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
            // Brief BMS trickle at 80% with limit still 80%.
            ChargeDetector.Reading(batteryPct = 80, charging = true, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
        )
        assertTrue(fired == listOf(false, true, false, false))
    }

    @Test fun fires_across_15_minute_sync_when_battery_rose_to_limit_between_polls() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 74, charging = false, plugged = false, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
        )
        assertTrue(fired == listOf(false, true, false))
    }

    @Test fun does_not_fire_when_plugging_in_already_at_limit() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = false, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = false, plugged = true, chargeLimit = 80),
        )
        assertTrue(fired.none { it })
    }

    @Test fun invalid_zero_charge_limit_falls_back_to_100() {
        val out = ChargeDetector.evaluate(
            ChargeDetector.State(wasCharging = true, lastBatteryPct = 50, notified = false),
            ChargeDetector.Reading(batteryPct = 55, charging = true, plugged = true, chargeLimit = 0),
        )
        assertFalse(out.notify)
    }

    @Test fun short_packet_charging_without_plugged_bit_still_tracks_session() {
        val fired = run(
            ChargeDetector.Reading(batteryPct = 78, charging = true, plugged = false, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = true, plugged = false, chargeLimit = 80),
            ChargeDetector.Reading(batteryPct = 80, charging = true, plugged = false, chargeLimit = 80),
        )
        assertTrue(fired == listOf(false, true, false))
    }
}
