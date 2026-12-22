package io.github.pr0zak.avinoxsync

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure unit tests for [ChargeDetector]. */
class ChargeDetectorTest {
    private fun r(pct: Int, charging: Boolean, limit: Int? = 80) = ChargeDetector.Reading(pct, charging, limit)

    private fun check(readings: List<ChargeDetector.Reading>, vararg expected: Boolean) {
        var state = ChargeDetector.State()
        val fired = readings.map { ChargeDetector.evaluate(state, it).also { o -> state = o.state }.notify }
        assertEquals(expected.toList(), fired)
    }

    @Test fun fires_once_when_limit_is_reached_while_charging() =
        check(listOf(r(78, true), r(79, true), r(80, true), r(80, true), r(80, false), r(80, false)), false, false, true, false, false, false)

    @Test fun fires_when_the_first_reading_at_the_limit_is_after_charging_stopped() =
        check(listOf(r(75, true), r(80, false), r(80, false)), false, true, false)

    @Test fun fires_at_100_when_no_limit_is_known() =
        check(listOf(r(98, true, null), r(99, true, null), r(100, true, null), r(100, false, null)), false, false, true, false)

    @Test fun limit_zero_counts_as_unknown() =
        check(listOf(r(50, true, 0), r(55, true, 0), r(55, false, 0)), false, false, false)

    @Test fun does_not_fire_when_charging_stops_below_the_limit() =
        check(listOf(r(50, true), r(65, true), r(65, false)), false, false, false)

    @Test fun does_not_fire_when_never_charging() =
        check(listOf(r(100, false, null), r(95, false), r(80, false), r(74, false), r(80, false)), false, false, false, false, false)

    @Test fun fires_again_on_the_next_charge() =
        check(listOf(r(70, true), r(80, false), r(50, false), r(50, true), r(80, false)), false, true, false, false, true)

    @Test fun fires_again_after_the_limit_is_raised() =
        check(listOf(r(75, true), r(80, false), r(80, true, 95), r(90, true, 95), r(95, false, 95)), false, true, false, false, true)

    @Test fun fires_again_when_the_limit_is_raised_without_a_pause() =
        check(listOf(r(79, true), r(80, true), r(80, true, 95), r(95, true, 95)), false, true, false, true)
}
