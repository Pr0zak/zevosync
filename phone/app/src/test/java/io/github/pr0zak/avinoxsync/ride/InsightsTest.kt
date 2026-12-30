package io.github.pr0zak.avinoxsync.ride

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class InsightsTest {
    private val day = 86_400L
    private val utc = ZoneId.of("UTC")

    /** One sample a second from [t0]; [of] changes each from an easy, flat, pedaled start. */
    private fun ride(n: Int, t0: Long = 1_000_000, breaks: List<Pair<Long, Long>> = emptyList(), of: (Int, Sample) -> Sample): Ride {
        val s = (0 until n).map { i ->
            of(i, Sample(timestamp = t0 + i, speed = 18.0, cadence = 80.0, riderPower = 100.0, motorPower = 200.0, assist = 1, distanceKm = i * 0.005))
        }
        return Ride(1, t0, s.last().timestamp!!, 0.0, 0.0, "S", s, breaks = breaks)
    }

    private fun entry(i: Int, used: Int? = 20, km: Double = 10.0, up: Double = 100.0, serial: String = "S", start: Long = i * day, f: Insights.Figures = Insights.Figures()) =
        Insights.Entry(i.toLong(), serial, start, km, up, 3600, used, f)

    private fun card(me: Insights.Entry, past: List<Insights.Entry>, m: Insights.Measured = measured(me.figures), metric: Boolean = false) =
        Insights.points(me, m, past, metric)

    private fun measured(f: Insights.Figures, modes: Insights.Modes? = null) =
        Insights.Measured(f, modes, f.best.map { it?.let { 0L..1L } }, emptyList(), emptyList(), emptyList())

    // ---- one ride

    @Test fun best_effort_is_the_highest_average_in_a_row() {
        val m = Insights.measure(ride(1500) { i, s -> if (i in 600 until 900) s.copy(riderPower = 250.0) else s })
        assertEquals(250.0, m.figures.best[0]!!, 1e-6)
        assertEquals(250.0, m.figures.best[1]!!, 1e-6)
        assertEquals((300 * 250 + 900 * 100) / 1200.0, m.figures.best[2]!!, 1e-6)
        assertEquals(1_000_600L..1_000_899L, m.bestAt[1])
    }

    @Test fun best_effort_does_not_run_across_the_pause_of_a_merged_ride() {
        // 200 s before and 200 s after a one-minute pause: neither is five minutes long.
        fun two(breaks: List<Pair<Long, Long>>) = Insights.measure(ride(400, breaks = breaks) { i, s -> if (i < 200) s else s.copy(timestamp = s.timestamp!! + 60) })
        val t = 1_000_000L
        assertNull(two(listOf(t + 199 to t + 260)).figures.best[1])
        // The same gap inside one recording is a stop, and counts as 0 W.
        assertEquals(100 * 240 / 300.0, two(emptyList()).figures.best[1]!!, 1e-6)
    }

    @Test fun a_ride_that_is_too_short_has_no_best() = assertEquals(listOf(null, null, null), Insights.measure(ride(20) { _, s -> s }).figures.best)

    @Test fun climbing_figures_count_pedaling_on_climbs_only() {
        val m = Insights.measure(ride(600) { i, s ->
            when {
                i < 200 -> s.copy(gradientPct = 5.0, cadence = if (i < 50) 50.0 else 80.0)
                i < 400 -> s.copy(gradientPct = 5.0, cadence = 0.0, riderPower = 0.0, motorPower = 0.0) // not pedaling
                else -> s.copy(cadence = 40.0)
            }
        })
        assertEquals(0.25, m.figures.lowCadence!!, 1e-9)
        assertEquals(1 / 3.0, m.figures.riderShare!!, 1e-9)
        assertEquals(emptyList<LongRange>(), m.slowClimbs) // a quarter of the climb is not most of it
        assertNull(Insights.measure(ride(600) { _, s -> s }).figures.lowCadence)
    }

    @Test fun slow_climbs_are_whole_climbs_that_were_mostly_slow() {
        val m = Insights.measure(ride(600) { i, s ->
            when (i) {
                in 0..99 -> s.copy(gradientPct = 5.0, cadence = if (i % 3 == 0) 80.0 else 50.0) // slow for two thirds, in short parts
                in 200..299 -> s.copy(gradientPct = 5.0, cadence = if (i % 3 == 0) 50.0 else 80.0) // slow for one third
                in 400..408 -> s.copy(gradientPct = 5.0, cadence = 50.0) // too short to see
                in 500..539 -> s.copy(gradientPct = if (i in 515..525) 0.0 else 5.0, cadence = 50.0) // one climb with a flat part
                else -> s
            }
        })
        assertEquals(listOf(1_000_000L..1_000_099L, 1_000_500L..1_000_539L), m.slowClimbs)
    }

    @Test fun assist_modes_are_compared_on_the_same_gradients() {
        // Turbo on 4 % and 10 %, Trail on 4 % only: the 10 % part does not count against Turbo.
        val m = Insights.measure(ride(900) { i, s ->
            when { i < 300 -> s.copy(assist = 2, gradientPct = 4.0, motorPower = 200.0)
                i < 600 -> s.copy(assist = 3, gradientPct = 4.0, motorPower = 300.0)
                else -> s.copy(assist = 3, gradientPct = 10.0, motorPower = 700.0) }
        })
        val x = m.modes!!
        assertEquals(2 to 3, x.low to x.high)
        assertEquals(1.5, x.highWhPerKm / x.lowWhPerKm, 1e-6)
        assertEquals(200 / 3600.0 / 0.005, x.lowWhPerKm, 1e-6)
        assertNull(Insights.measure(ride(900) { _, s -> s.copy(gradientPct = 5.0) }).modes)
    }

    @Test fun an_empty_ride_has_no_figures() {
        val m = Insights.measure(Ride(1, 0, 0, 0.0, 0.0, "S", emptyList()))
        assertEquals(Insights.Figures(), m.figures)
    }

    // ---- the card

    @Test fun battery_is_compared_for_distance_and_climb() {
        // 1 % per km and 1 % per 50 m, some rides a little over and some under.
        val past = (1..20).map { i -> val km = 8.0 + i; val up = 60.0 * (i % 5); entry(i, ((km + up / 50) * (1 + (i % 3 - 1) * 0.1)).toInt(), km, up) }
        val b = Insights.battery(past)!!
        assertEquals(30.0, b.expected(20.0, 500.0), 2.0)
        val p = card(entry(30, 60, 20.0, 500.0), past).single()
        assertTrue(p["title"].toString(), p["title"].toString().startsWith("60% battery used, usually "))
        assertEquals("drain", p["chart"])
        val band = p["band"] as Map<*, *>
        assertTrue(band["hi"] as Int in 28..36 && band["to"] as Int >= 60)
        assertEquals(listOf("This ride", "Usual"), listOf(band["this"], band["usual"]))  // the title has the numbers
    }

    @Test fun later_rides_and_other_bikes_do_not_count_as_usual() {
        val past = (1..9).map { entry(it) } + (31..60).map { entry(it) } + (1..9).map { entry(100 + it, serial = "T", start = it * day) }
        val p = card(entry(20), past).single()
        assertEquals("20% battery used", p["title"])
        assertEquals("Range at this rate: about 30 miles", p["sub"])
        assertEquals("Needs 10 earlier rides to compare, 9 so far", p["note"])
        assertEquals("Range at this rate: about 50 km", card(entry(20), past, metric = true).single()["sub"])
    }

    @Test fun a_short_ride_is_not_compared() {
        val past = (1..20).map { entry(it) }
        assertEquals("Too short to compare", card(entry(30, 5, 3.0), past).single()["sub"])
        assertEquals(emptyList<Any>(), card(entry(30, null, 3.0), past))
    }

    @Test fun at_most_three_points_the_most_unusual_first_and_battery_always() {
        fun f(x: Double, hr: Double = 140.0) = Insights.Figures(listOf(400 * x, 200 * x, 100 * x), hr, 0.3 * x, 0.4 * x)
        val past = (1..20).map { entry(it, 20, f = f(0.95 + (it % 5) * 0.025)) }
        val me = entry(30, 20, f = f(1.5, hr = 145.0))
        val p = card(me, past, measured(me.figures, modes = Insights.Modes(1, 10.0, 3, 15.0)))
        assertEquals(3, p.size)
        assertTrue(p.any { it["key"] == "battery" })
        assertTrue(p.none { it["key"] == "modes" }) // the least unusual gives way
        assertEquals("battery", p.last()["key"]) // as usual, so last
        // A ride like the others shows the battery and the assist modes.
        val calm = entry(30, 20, f = f(1.0))
        assertEquals(listOf("modes", "battery"), card(calm, past, measured(calm.figures, modes = Insights.Modes(1, 10.0, 3, 15.0))).map { it["key"] })
    }

    @Test fun best_is_against_the_90_days_before() {
        fun f(w: Double) = Insights.Figures(listOf(300.0, w, 100.0))
        val past = (1..10).map { entry(it, null, f = f(300.0)) } + (200..204).map { entry(it, null, f = f(180.0 + it - 200)) }
        val p = card(entry(210, null, f = f(200.0)), past).single()
        assertEquals("Highest 5-minute pedaling power in 90 days", p["title"])
        assertEquals(listOf(200, 184), (p["bars"] as List<*>).map { (it as Map<*, *>)["value"] })
        assertEquals(emptyList<Any>(), card(entry(210, null, f = f(184.3)), past)) // the same number is not a best
    }

    // ---- trends

    @Test fun a_change_needs_ten_rides_and_more_than_noise() {
        assertNull(Insights.change(List(9) { it.toDouble() }, 3.0))
        assertEquals(true, Insights.change(List(12) { it * 2.0 }, 3.0)!!.up)
        assertEquals(false, Insights.change(List(12) { -it * 2.0 }, 3.0)!!.up)
        assertNull(Insights.change(List(12) { it * 0.1 }, 3.0)!!.up) // too small
        assertNull(Insights.change(listOf(0.0, 60.0, 0.0, 60.0, 0.0, 60.0, 0.0, 60.0, 30.0, 60.0, 0.0, 60.0), 3.0)!!.up) // noise
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun trends_for_a_range() {
        val now = LocalDate.of(2026, 6, 15).atTime(12, 0).atZone(utc).toEpochSecond()
        val rides = (0 until 40).map { i ->
            entry(i, 20, start = now - (400 - 10 * i) * day, f = Insights.Figures(listOf(300.0, 100.0 + i, 90.0), null, 0.35, 0.5))
                .copy(km = 16.09344, riderW = 100.0 - i, motorW = 100.0 + i)
        } + entry(99, 1, km = 1.0, start = now - 9 * day)
        val t = Insights.trends(rides, "90", now, utc, false)
        assertEquals(9, t["rides"]) // the short ride is left out
        val all = Insights.trends(rides, "all", now, utc, false)
        val charts = (all["charts"] as List<Map<String, Any?>>).associate { it["key"] to it["options"] as List<Map<String, Any?>> }
        assertEquals(setOf("battery", "both", "power"), charts.keys) // heart rate was never recorded
        val battery = charts["battery"]!!.single()
        assertEquals(listOf("Battery used per mile", "2.0", "About the same"), listOf("title", "value", "status").map { battery[it] })
        val both = charts["both"]!!.single()
        assertEquals(listOf("34% pedaling, 66% motor", "", "Pedaling down from 47%"), listOf("sub", "value", "status").map { both[it] })
        assertEquals("Pedaling 61 W, motor 139 W", (both["rides"] as List<Map<String, Any?>>).last()["text"])
        assertEquals(listOf(40, 40), (both["lines"] as List<Map<String, Any?>>).map { (it["line"] as List<*>).size })
        assertEquals(listOf("Average", "Best 5 minutes"), charts["power"]!!.map { it["option"] })
        assertEquals("133" to "Up from 106 W", charts["power"]!![1].let { it["value"] to it["status"] })
        assertEquals(listOf(
            mapOf("name" to "Battery used per mile", "text" to "About the same"),
            mapOf("name" to "Pedaling part of all power", "text" to "Down from 47% to 34%"),
            mapOf("name" to "Average pedaling power", "text" to "Down from 94 to 67 W"),
        ), all["summary"])
        val weeks = t["weeks"] as Map<String, Any?>
        assertEquals(13, (weeks["starts"] as List<*>).size)
        val (hours, miles) = weeks["options"] as List<Map<String, Any?>>
        assertEquals(listOf("h", "mi"), listOf(hours["unit"], miles["unit"]))
        // The ride 90 days back is before these weeks. The short ride counts here: 1 km is 0.62 miles.
        assertEquals(8 * 10 + 0.62, (miles["values"] as List<Double>).sum(), 0.011)
        // In km a ride of 10 miles uses less per unit.
        val km = (Insights.trends(rides, "all", now, utc, true)["charts"] as List<Map<String, Any?>>)[0]["options"] as List<Map<String, Any?>>
        assertEquals("Battery used per km" to "1.2", km[0].let { it["title"] to it["value"] })
        val none = Insights.trends(emptyList(), "all", now, utc, false)
        assertEquals(0, none["rides"])
        assertNull(none["weeks"])
    }

    @Test fun axes_are_round_and_hold_every_value() {
        for ((v, zero, span) in listOf(Triple(listOf(133.0, 151.0), false, 20.0), Triple(listOf(1.2, 3.4), true, 2.0), Triple(listOf(40.0), false, 20.0),
            Triple(emptyList(), true, 2.0), Triple(listOf(1.0, 980.0), false, 20.0))) {
            val a = Insights.axis(v, zero, span)
            val (lo, hi, step) = listOf("lo", "hi", "step").map { a[it] as Double }
            assertTrue((hi - lo) % step == 0.0 && (hi - lo) / step in 1.0..4.0 && hi - lo >= span)
            assertTrue(v.all { it in lo..hi } && (!zero || lo == 0.0))
        }
    }

    @Test fun usual_is_the_middle_of_ten_or_more() {
        assertNull(Insights.usual(List(9) { 1.0 }))
        assertNotNull(Insights.usual(List(10) { 1.0 }))
        assertEquals(2.0..8.0, Insights.usual(List(11) { it.toDouble() }))
    }
}
