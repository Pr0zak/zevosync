package io.github.pr0zak.avinoxsync.ride

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic checks against values from the original Python version (CI has no ride files). */
class RideStatsTest {

    @Test fun python_rounding() {
        assertEquals(2.67, Py.round(2.675, 2), 0.0) // 2.675 is just below in binary
        assertEquals(0.12, Py.round(0.125, 2), 0.0) // half to even
        assertEquals(2L, Py.roundInt(2.5))
        assertEquals(4L, Py.roundInt(3.5))
        assertEquals((-0.0).toRawBits(), Py.round(-0.04, 1).toRawBits())
    }

    @Test fun python_sum() {
        assertEquals(1.0, Py.sum(List(10) { 0.1 }), 0.0) // plain addition gives 0.9999999999999999
        assertEquals(1.0, Py.sum(listOf(1e16, 1.0, -1e16)), 0.0)
        assertEquals(0.0, Py.sum(emptyList()), 0.0)
    }

    @Test fun iso_matches_python_isoformat() {
        assertEquals("2023-11-14T22:13:20+00:00", RideStats.iso(1_700_000_000))
    }

    @Test fun hr_bounds() {
        assertEquals(listOf(111L, 130L, 148L, 166L), HrZones.bounds(185))
        assertEquals(listOf(104L, 121L, 138L, 156L), HrZones.bounds(173))
        val secs = HrZones.seconds(listOf(100, null, 111, 129, 130, 148, 165, 166, 190), HrZones.bounds(185))
        assertEquals(listOf(1L, 2L, 1L, 2L, 2L), secs.toList())
    }

    @Test fun drain_matches_python() {
        val t = (0 until 600 step 10).map { it.toLong() }
        val n = t.size
        val bat = (List<Int?>(5) { 90 } + List(10) { 89 } + List(3) { null } + List(10) { 88 } +
            List(2) { 89 } + List(10) { 87 } + List(10) { 86 } + List(10) { 85 }).take(n)
        val dist = MutableList<Double?>(n) { it * 0.05 }.also { it[7] = null }
        val grad = List(n) { i -> (if (i % 2 == 0) 1 else -1) * 0.3 * i }
        val d = Drain.drain(
            t, bat, dist,
            gradient = grad, motorW = List(n) { 100.0 + it }, riderW = List(n) { 50.5 },
            assist = List(30) { 2 } + List(30) { 3 },
        )
        val want = List<Double?>(5) { null } + List(13) { 1.6 } + List(12) { 1.714 } +
            List(10) { 1.875 } + List(11) { 2.0 } + List(9) { null }
        assertEquals(want, d.perKm)
        assertEquals(
            listOf(linkedMapOf<String, Any?>(
                "i0" to 5L, "i1" to 50L, "t0" to 50L, "t1" to 500L, "km0" to 0.25, "km1" to 2.5,
                "drop_pct" to 4L, "pct_per_km" to 1.778, "pct_per_h" to 32.0, "avg_gradient_pct" to 0.1,
                "avg_motor_w" to 127.5, "avg_rider_w" to 50.5, "main_assist" to 2L,
            )),
            d.stretches,
        )
        assertEquals(4L, d.measuredPct)
        assertEquals(2.25, d.measuredKm)
    }

    @Test fun drain_without_battery_steps() {
        val d = Drain.drain(listOf(0L, 1L), listOf(null, null), listOf(0.0, 0.1))
        assertEquals(listOf(null, null), d.perKm)
        assertEquals(emptyList<Any>(), d.stretches)
        assertEquals(0L, d.measuredKm) // the JSON has an int 0 here
    }

    private fun s(ts: Long?, speed: Double = 0.0, assist: Int = 0, hr: Int? = null, bat: Int? = null) =
        Sample(timestamp = ts, speed = speed, assist = assist, heartRate = hr, batteryPct = bat)

    @Test fun summary_and_api_summary() {
        val r = Ride(
            7, 1_700_000_000, 1_700_000_005, 10.25, 3.0, "SER", listOf(
                s(1, 10.0, 2, 120, 80), s(2, 0.0, 2, 130), s(null, 20.0, 3), s(4, 30.0, 2, null, 79),
            ),
        )
        val sum = RideStats.summarize(r)
        assertEquals(3, sum.movingTimeS)
        assertEquals(mapOf("2" to 2, "3" to 1), sum.assistSeconds)
        assertEquals(125.0, sum.avgHeartRate!!, 0.0)
        assertEquals(20.0, sum.avgSpeedKmh!!, 0.0)
        assertNull(sum.riderEnergyKj) // 0 is stored as missing
        val api = RideStats.apiSummary(1, r.rideId, r.serial, r.start, r.end, r.durationS, sum)
        assertEquals("2023-11-14T22:13:20+00:00", api["start"])
        assertEquals(10.2, api["ascent_m"]) // 10.25 rounds half to even
        assertEquals(125L, api["avg_heart_rate"])
        assertNull(api["odometer_end_km"])
        assertNull(api["battery_pct_per_km"]) // under 0.5 km
        assertEquals(listOf(1L, 2L, 4L), RideStats.stored(r).map { it.timestamp })
    }

    @Test fun stored_sorts_by_time_and_keeps_file_order_for_ties() {
        val a = s(5, 1.0); val b = s(3, 2.0); val c = s(5, 3.0)
        val r = Ride(1, 0, 10, 0.0, 0.0, "S", listOf(a, b, c))
        assertEquals(listOf(b, a, c), RideStats.stored(r))
        // Thinning goes by file order: after 5, neither 3 nor 5 is 2 s later.
        assertEquals(listOf(a), RideStats.thin(r, 2))
    }

    @Test fun round_int_refuses_what_python_refuses() {
        assertThrows(ArithmeticException::class.java) { Py.roundInt(Double.NaN) }
        assertThrows(ArithmeticException::class.java) { Py.roundInt(Double.POSITIVE_INFINITY) }
        assertThrows(ArithmeticException::class.java) { Py.roundInt(1e19) } // past a Long: no wrap
        assertEquals(-2L, Py.roundInt(-2.5))
    }

    @Test fun mean_of_large_ints_rounds_once() {
        // Sum 2^53 + 2^31 - 1 over 2 values: Python gives 4503600701112319.5 / 1 rounding.
        val xs = listOf(Int.MAX_VALUE) + List(4_194_304) { Int.MAX_VALUE }
        val sum = xs.sumOf { it.toLong() }
        val want = java.math.BigDecimal.valueOf(sum)
            .divide(java.math.BigDecimal.valueOf(xs.size.toLong()), java.math.MathContext(100)).toString().toDouble()
        assertEquals(want, Py.meanOfInts(xs)!!, 0.0)
        assertEquals(Int.MAX_VALUE.toDouble(), Py.meanOfInts(xs)!!, 0.0)
    }

    @Test fun python_max_and_sum_edges() {
        assertEquals(0.0.toRawBits(), Py.max(listOf(0.0, -0.0))!!.toRawBits())
        assertEquals((-0.0).toRawBits(), Py.max(listOf(-0.0, 0.0))!!.toRawBits())
        assertTrue(Py.max(listOf(Double.NaN, 1.0))!!.isNaN())
        assertEquals(1.0, Py.max(listOf(1.0, Double.NaN))!!, 0.0)
        assertNull(Py.max(emptyList()))
        assertEquals(Double.POSITIVE_INFINITY, Py.sum(listOf(0.1, 0.2, Double.POSITIVE_INFINITY)), 0.0)
    }

    @Test fun empty_and_standing_rides() {
        val empty = Ride(1, 100, 100, 0.0, 0.0, "S", emptyList())
        val e = RideStats.apiSummary(1, 1, "S", 100, 100, 0, RideStats.summarize(empty))
        assertNull(e["max_speed_kmh"])
        assertNull(e["max_rider_power_w"])
        assertNull(e["avg_speed_kmh"])
        assertEquals(emptyMap<String, Long>(), e["assist_seconds"])
        // Standing still: max speed 0 shows as missing, max power 0 as 0.
        val still = Ride(1, 100, 110, 0.0, 0.0, "S", listOf(s(101), s(102)))
        val a = RideStats.apiSummary(1, 1, "S", 100, 110, 10, RideStats.summarize(still))
        assertNull(a["max_speed_kmh"])
        assertEquals(0L, a["max_rider_power_w"])
        assertEquals(0L, a["moving_time_s"])
        assertEquals(emptyList<Any>(), RideStats.track(RideStats.stored(still)))
        val noTimes = Ride(1, 100, 110, 0.0, 0.0, "S", listOf(s(null), s(null)))
        assertEquals(emptyList<Sample>(), RideStats.stored(noTimes))
        assertEquals(emptyList<Any>(), Drain.of(RideStats.stored(noTimes)).stretches)
    }

    @Test fun assist_keys_in_text_order() {
        val r = Ride(1, 0, 3, 0.0, 0.0, "S", listOf(s(1, 5.0, 10), s(2, 5.0, 2), s(3, 5.0, 10)))
        assertEquals(listOf("10", "2"), RideStats.summarize(r).assistSeconds.keys.toList())
    }

    @Test fun track_rounds_to_six_places() {
        val r = Ride(1, 0, 3, 0.0, 0.0, "S", listOf(
            Sample(timestamp = 1, latitude = 37.12345649, longitude = -122.5000005), // Python: 37.123456, -122.5
            Sample(timestamp = 2, latitude = 37.0),
        ))
        assertEquals(listOf(listOf(37.123456, -122.5)), RideStats.track(RideStats.stored(r)))
    }

    @Test fun battery_rate_needs_half_a_km() {
        val base = RideStats.summarize(Ride(1, 0, 3, 0.0, 0.0, "S", listOf(s(1, bat = 80), s(2, bat = 79))))
        val at = base.copy(distanceKm = 0.5)
        assertEquals(2.0, RideStats.apiSummary(1, 1, "S", 0, 3, 3, at)["battery_pct_per_km"])
        assertNull(RideStats.apiSummary(1, 1, "S", 0, 3, 3, at.copy(distanceKm = 0.49))["battery_pct_per_km"])
    }

    @Test fun zones_and_times_refuse_bad_input() {
        assertThrows(IllegalArgumentException::class.java) { HrZones.seconds(listOf(120), emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { HrZones.bounds(0) }
        assertThrows(IllegalArgumentException::class.java) { RideStats.iso(RideParser.MAX_TIMESTAMP + 1) }
        assertEquals("9999-12-31T23:59:59+00:00", RideStats.iso(RideParser.MAX_TIMESTAMP))
    }

    @Test fun gear_time_counts_known_gears_while_moving() {
        val gears = listOf(0, 9, 9, 12, null, 3, 10)
        val speeds = listOf(5f, 10f, 12f, 0f, 8f, 4f, null)
        val secs = RideStats.gearSeconds(gears, speeds)
        assertEquals(mapOf(3 to 1, 9 to 2), secs)
        assertEquals(listOf(3, 9), secs.keys.toList()) // easiest first
        assertTrue(RideStats.gearSeconds(emptyList(), emptyList()).isEmpty())
        assertTrue(RideStats.gearSeconds(listOf(5, 6), emptyList()).isEmpty())
    }
}
