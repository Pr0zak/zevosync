package io.github.pr0zak.avinoxsync.ride

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * What one ride shows next to the rider's earlier rides ("Ride insights"), and how the same
 * figures move over time ("Trends"). The texts are made here, so the app and the dashboard say
 * the same. They state figures only: no advice, no causes, nothing marked as good or bad.
 */
object Insights {
    /** Raise it when [measure] gives other numbers for the same file: kept figures are then worked out again. */
    const val VERSION = 2

    /** Rides under two miles are not compared. */
    const val MIN_KM = 2 * 1.609344

    /** Earlier rides needed before anything is called usual. */
    const val NEED = 10

    /** "Usual" comes from at most this many of the latest earlier rides. */
    private const val USUAL_RIDES = 50
    private const val DAY = 86_400L
    private const val CLIMB_PCT = 3.0
    val BEST_S = listOf(30, 300, 1200)
    private val BEST_NAME = listOf("30-second", "5-minute", "20-minute")

    /** One ride's figures worked out from its samples; null when the ride has too little of what a figure needs. */
    data class Figures(
        /** Highest average rider power over 30 s, 5 min and 20 min, in W. */
        val best: List<Double?> = listOf(null, null, null),
        /** Average heart rate while the rider pedals at 80-140 W. */
        val effortHr: Double? = null,
        /** The rider's part of rider and motor power on climbs, 0-1. */
        val riderShare: Double? = null,
        /** The part of the pedaling time on climbs below 60 rpm, 0-1. */
        val lowCadence: Double? = null,
    )

    /** A ride among others: what its summary says and its [Figures]. */
    data class Entry(
        val id: Long, val serial: String, val start: Long, val km: Double, val ascentM: Double, val movingS: Int,
        /** Battery used in %, a charge in a pause not counted as saved. */
        val batteryUsed: Int?, val figures: Figures,
        /** Averages of the ride, as on its page. */
        val riderW: Double? = null, val motorW: Double? = null, val heartRate: Double? = null,
    ) {
        val compared get() = km >= MIN_KM
    }

    /** [Figures] with what the card needs on top of them: the numbers behind one and when it was. */
    class Measured(
        val figures: Figures, val modes: Modes?,
        val bestAt: List<LongRange?>, val climbs: List<LongRange>, val slowClimbs: List<LongRange>,
        val effort: List<LongRange>,
    )

    /** Motor energy per km in two assist modes, on climbs of the same steepness. */
    data class Modes(val low: Int, val lowWhPerKm: Double, val high: Int, val highWhPerKm: Double)

    // ------------------------------------------------------------ one ride

    fun measure(r: Ride): Measured {
        val s = RideStats.stored(r)
        val moving = s.filter { it.speed >= 3 }
        val pedaling = moving.filter { it.cadence >= 20 && it.riderPower > 0 }
        val climbing = pedaling.filter { it.gradientPct >= CLIMB_PCT }
        val slow = climbing.filter { it.cadence < 60 }
        val enough = climbing.size >= 120
        val rider = climbing.sumOf { it.riderPower }
        val both = rider + climbing.sumOf { it.motorPower }
        val effort = pedaling.filter { it.riderPower in 80.0..140.0 && it.heartRate != null }
        val best = BEST_S.map { best(s, r.breaks, it) }
        return Measured(
            Figures(
                best = best.map { it?.first },
                effortHr = if (effort.size >= 120) effort.map { it.heartRate!! }.average() else null,
                riderShare = if (enough && both > 0) rider / both else null,
                lowCadence = if (enough) slow.size.toDouble() / climbing.size else null,
            ),
            modes(s), best.map { it?.second }, spans(climbing), slowClimbs(climbing), spans(effort),
        )
    }

    /**
     * The highest average rider power over [seconds] in a row, and when. Seconds without a sample
     * count as 0 W (up to 3 s are taken as the one before), and nothing runs across a [breaks] pause.
     */
    private fun best(s: List<Sample>, breaks: List<Pair<Long, Long>>, seconds: Int): Pair<Double, LongRange>? {
        var top: Pair<Double, LongRange>? = null
        val starts = breaks.map { it.second }
        var i = 0
        while (i < s.size) {
            var j = i + 1
            while (j < s.size && s[j].timestamp!! - s[j - 1].timestamp!! <= 1200 &&
                starts.none { s[j - 1].timestamp!! < it && it <= s[j].timestamp!! }
            ) j++
            val t0 = s[i].timestamp!!
            val w = DoubleArray((s[j - 1].timestamp!! - t0).toInt() + 1)
            for (k in i until j) {
                val at = (s[k].timestamp!! - t0).toInt()
                w[at] = s[k].riderPower
                val next = if (k + 1 < j) (s[k + 1].timestamp!! - t0).toInt() else at
                if (next - at <= 4) for (x in at + 1 until next) w[x] = s[k].riderPower
            }
            var sum = 0.0
            for (k in w.indices) {
                sum += w[k]
                if (k >= seconds) sum -= w[k - seconds]
                if (k >= seconds - 1 && sum > 0 && sum / seconds > (top?.first ?: 0.0)) top = sum / seconds to (t0 + k - seconds + 1)..(t0 + k)
            }
            i = j
        }
        return top
    }

    private val GRADES = doubleArrayOf(-3.0, -1.0, 1.0, 3.0, 5.0, 8.0, 12.0)
    private fun gradeBin(pct: Double) = GRADES.count { pct >= it }

    /** The two assist modes with the most climbing on the same gradients; null without at least 500 m of it. */
    private fun modes(s: List<Sample>): Modes? {
        val by = HashMap<Pair<Int, Int>, DoubleArray>() // (mode, gradient) -> Wh, km
        for ((x, y) in s.zipWithNext()) {
            val dt = y.timestamp!! - x.timestamp!!
            val km = y.distanceKm - x.distanceKm
            if (dt !in 1..5 || km !in 0.0..0.1 || x.assist !in 1..5 || x.gradientPct < CLIMB_PCT || x.speed < 3) continue
            val sum = by.getOrPut(x.assist to gradeBin(x.gradientPct)) { DoubleArray(2) }
            sum[0] += x.motorPower * dt / 3600
            sum[1] += km
        }
        var most = 0.5
        var out: Modes? = null
        for (a in 1..5) for (b in a + 1..5) {
            var km = 0.0
            var wa = 0.0
            var wb = 0.0
            for (g in 0..GRADES.size) {
                val x = by[a to g] ?: continue
                val y = by[b to g] ?: continue
                val n = minOf(x[1], y[1])
                if (n < 0.05) continue
                km += n
                wa += n * x[0] / x[1]
                wb += n * y[0] / y[1]
            }
            if (km < most || wa <= 0 || wb <= 0) continue
            most = km
            out = if (wa <= wb) Modes(a, wa / km, b, wb / km) else Modes(b, wb / km, a, wa / km)
        }
        return out
    }

    /** The times of [s] as stretches; ones up to [gap] s apart are one, ones under [min] s are left out. */
    private fun spans(s: List<Sample>, gap: Int = 10, min: Int = 5): List<LongRange> {
        val out = ArrayList<LongRange>()
        for (x in s) {
            val t = x.timestamp!!
            val last = out.lastOrNull()
            if (last != null && t - last.last <= gap) out[out.lastIndex] = last.first..t else out.add(t..t)
        }
        return out.filter { it.last - it.first >= min }
    }

    /** Whole climbs with more than half of the pedaling below 60 rpm: every slow moment on its own gives too many short parts to see. */
    private fun slowClimbs(climbing: List<Sample>) = spans(climbing, gap = 15, min = 15).filter { climb ->
        val s = climbing.filter { it.timestamp!! in climb }
        s.count { it.cadence < 60 } * 2 > s.size
    }

    // ------------------------------------------------------------ usual

    /** The middle 60 % of [v]: from the 20th to the 80th percentile. */
    internal fun usual(v: List<Double>): ClosedFloatingPointRange<Double>? {
        if (v.size < NEED) return null
        val s = v.sorted()
        fun at(q: Double): Double {
            val x = q * (s.size - 1)
            val i = floor(x).toInt()
            return s[i] + (x - i) * (s[minOf(i + 1, s.lastIndex)] - s[i])
        }
        return at(0.2)..at(0.8)
    }

    /** What this rider's rides take from the battery by distance and climb. */
    internal class Battery(private val perKm: Double, private val perM: Double, rides: List<Entry>) {
        fun expected(km: Double, ascentM: Double) = perKm * km + perM * ascentM
        private val ratio = usual(rides.map { it.batteryUsed!! / expected(it.km, it.ascentM) })!!
        fun usual(km: Double, ascentM: Double) = expected(km, ascentM).let { it * ratio.start..it * ratio.endInclusive }
    }

    /** Fitted to [earlier] rides on the same bike, least squares with each ride weighted by 1/km; null with too few. */
    internal fun battery(earlier: List<Entry>): Battery? {
        val r = earlier.filter { it.compared && (it.batteryUsed ?: 0) > 0 }.takeLast(USUAL_RIDES)
        if (r.size < NEED) return null
        val xx = r.sumOf { it.km }
        val xy = r.sumOf { it.ascentM }
        val yy = r.sumOf { it.ascentM * it.ascentM / it.km }
        val xu = r.sumOf { it.batteryUsed!!.toDouble() }
        val yu = r.sumOf { it.ascentM * it.batteryUsed!! / it.km }
        val det = xx * yy - xy * xy
        if (det > 1e-6 * xx * yy) {
            val a = (xu * yy - yu * xy) / det
            val b = (yu * xx - xu * xy) / det
            if (a > 0 && b >= 0) return Battery(a, b, r)
        }
        // All rides alike in climb per km, or a climb that seems to save battery: distance only.
        return Battery(xu / xx, 0.0, r)
    }

    // ------------------------------------------------------------ the card

    private fun f(s: String, vararg a: Any) = String.format(Locale.US, s, *a)

    fun modeName(level: Int) = when (level) { 1 -> "Eco"; 2 -> "Trail"; 3 -> "Turbo"; 4 -> "Auto"; 5 -> "Boost"; else -> "Off" }

    /**
     * The card's points, the most unusual first and at most three: battery always, the rest only when
     * outside the usual range (or a best in 90 days, or two assist modes at least 15 % apart).
     * [past] is every other ride; only earlier ones count. Distances are in km when [metric].
     */
    fun points(me: Entry, m: Measured, past: List<Entry>, metric: Boolean): List<Map<String, Any?>> {
        val before = past.filter { it.start < me.start && it.compared }.sortedBy { it.start }
        val bike = before.filter { it.serial == me.serial }
        val out = ArrayList<Pair<Double, Map<String, Any?>>>()
        batteryPoint(me, bike, metric)?.let(out::add)
        if (!me.compared) return out.map { it.second }

        fun range(v: Double?, scale: Int, of: (Figures) -> Double?): Triple<Int, IntRange, Double>? {
            val u = usual(bike.mapNotNull { of(it.figures) }.takeLast(USUAL_RIDES)) ?: return null
            val x = ((v ?: return null) * scale).roundToInt()
            val r = (u.start * scale).roundToInt()..(u.endInclusive * scale).roundToInt()
            return Triple(x, r, outside(x, r))
        }
        range(m.figures.lowCadence, 100) { it.lowCadence }?.takeIf { it.third > 0 }?.let { (v, r, score) ->
            out += score to point("cadence", "Slow pedaling for $v% of climbing", "Below 60 rpm, usually ${span(r)}%", "cadence", m.slowClimbs,
                "band" to band(v, r, 0, 100, "gear"), "bright" to "climbs mostly below 60 rpm")
        }
        range(m.figures.riderShare, 100) { it.riderShare }?.takeIf { it.third > 0 }?.let { (v, r, score) ->
            out += score to point("share", "${split(v)} on climbs", "Pedaling is usually ${span(r)}%", "power", m.climbs, "split" to v, "bright" to "climbs")
        }
        range(m.figures.effortHr, 1) { it.effortHr }?.takeIf { it.third > 0 }?.let { (v, r, score) ->
            out += score to point("heart", "Heart rate $v bpm, usually ${span(r)}", "During moderate pedaling, 80–140 W", "hr", m.effort,
                "band" to band(v, r, minOf(v, r.first) - 20, maxOf(v, r.last) + 20, "hr"), "bright" to "pedaling at 80–140 W")
        }
        bestPoint(me, m, before)?.let(out::add)
        m.modes?.let { x ->
            val more = ((x.highWhPerKm / x.lowWhPerKm - 1) * 100).roundToInt()
            val per = if (metric) 1.0 else 1.609344
            val unit = if (metric) "Wh/km" else "Wh/mi"
            if (more >= 15) out += 0.5 to point("modes", "${modeName(x.high)} used $more% more motor energy than ${modeName(x.low)}",
                "Per ${if (metric) "km" else "mile"}, on similar climbs", "assist", m.climbs,
                "bars" to listOf(bar(modeName(x.low), x.lowWhPerKm * per, unit, "assist${x.low}"), bar(modeName(x.high), x.highWhPerKm * per, unit, "assist${x.high}")), "bright" to "climbs")
        }
        val battery = out.firstOrNull { it.second["key"] == "battery" }
        val rest = out.filter { it !== battery }.sortedByDescending { it.first }.take(if (battery == null) 3 else 2)
        return (listOfNotNull(battery) + rest).sortedByDescending { it.first }.map { it.second }
    }

    private fun batteryPoint(me: Entry, bike: List<Entry>, metric: Boolean): Pair<Double, Map<String, Any?>>? {
        val used = me.batteryUsed?.takeIf { it > 0 } ?: return null
        val none = emptyList<LongRange>()
        if (!me.compared) return 0.0 to point("battery", "$used% battery used", "Too short to compare", "drain", none)
        val u = battery(bike)?.usual(me.km, me.ascentM)
        if (u == null) {
            val n = bike.count { (it.batteryUsed ?: 0) > 0 }
            // A few % used says too little about a whole battery.
            val range = if (used < 10) null else {
                val d = me.km / used * 100 / (if (metric) 1.0 else 1.609344)
                "Range at this rate: about ${if (d < 20) d.roundToInt() else (d / 5).roundToInt() * 5} ${if (metric) "km" else "miles"}"
            }
            return 0.0 to point("battery", "$used% battery used", range ?: "", "drain", none,
                "note" to "Needs $NEED earlier rides to compare, $n so far")
        }
        val r = u.start.roundToInt()..u.endInclusive.roundToInt()
        return outside(used, r) to point("battery", "$used% battery used, usually ${span(r)}%", "For this distance and climbing", "drain", none,
            "band" to band(used, r, 0, minOf(100, ceil(maxOf(used, r.last) * 1.35).toInt()), "drain"))
    }

    /** The longest-standing kind of best this ride beat, against the rides of the 90 days before it. */
    private fun bestPoint(me: Entry, m: Measured, before: List<Entry>): Pair<Double, Map<String, Any?>>? {
        if (before.size < NEED) return null
        val recent = before.filter { it.start >= me.start - 90 * DAY }
        val i = BEST_S.indices.filter { i ->
            val old = recent.mapNotNull { it.figures.best[i] }
            old.size >= 3 && (m.figures.best[i]?.roundToInt() ?: 0) > old.max().roundToInt()
        }.maxByOrNull { i -> m.figures.best[i]!! / recent.mapNotNull { it.figures.best[i] }.max() } ?: return null
        val old = recent.mapNotNull { it.figures.best[i] }.max()
        val now = m.figures.best[i]!!
        return 1.5 + (now / old - 1) * 10 to point("best", "Highest ${BEST_NAME[i]} pedaling power in 90 days", "", "power", listOfNotNull(m.bestAt[i]),
            "bars" to listOf(bar("This ride", now, "W", "you"), bar("Previous best", old, "W", "mute")), "bright" to "the ${BEST_NAME[i]} best")
    }

    /** How far [v] is outside [r], in halves of its width; 0 inside. */
    private fun outside(v: Int, r: IntRange): Double {
        val d = if (v < r.first) r.first - v else if (v > r.last) v - r.last else return 0.0
        return d / maxOf(1.0, (r.last - r.first) / 2.0)
    }

    private fun span(r: IntRange) = if (r.first == r.last) "${r.first}" else "${r.first}–${r.last}"

    /** The labels only name the colors: the title and the line under it have the numbers. */
    private fun band(v: Int, usual: IntRange, from: Int, to: Int, color: String) = linkedMapOf(
        "value" to v, "lo" to usual.first, "hi" to usual.last, "from" to from, "to" to to, "color" to color,
        "this" to "This ride", "usual" to "Usual",
    )

    private fun bar(label: String, v: Double, unit: String, color: String) =
        linkedMapOf("label" to label, "value" to v.roundToInt(), "unit" to unit, "color" to color)

    /** [chart] is the channel the point is about, [at] when in the ride it was; `bright` says what those parts are. */
    private fun point(key: String, title: String, sub: String, chart: String, at: List<LongRange>, vararg more: Pair<String, Any?>) =
        linkedMapOf<String, Any?>("key" to key, "title" to title, "sub" to sub, "chart" to chart, "spans" to at.map { listOf(it.first, it.last) })
            .also { it.putAll(more) }

    // ------------------------------------------------------------ trends

    /** One set of dots with its trend line. */
    private class Line(val name: String, val color: String, val value: (Entry) -> Double?)

    /** What a chart can show. Charts with more than one have a button for each, named [option]. */
    private class Kind(
        val key: String, val option: String, val title: String, val sub: String, val unit: String,
        /** The smallest change that is called one, and the least the axis covers. */
        val step: Double, val span: Double, val zero: Boolean, val decimals: Int, vararg val lines: Line,
    )

    private fun charts(metric: Boolean): List<List<Kind>> {
        val km = if (metric) 1.0 else 1.609344
        return listOf(
            listOf(Kind("battery", "", "Battery used per ${if (metric) "km" else "mile"}", "", "%", 0.1 * km, 2.0, true, 1,
                Line("Battery", "drain") { e -> e.batteryUsed?.takeIf { it > 0 }?.let { it / e.km * km } })),
            listOf(Kind("both", "", "Pedaling and motor power", "", "W", 5.0, 20.0, true, 0,
                Line("Pedaling", "you") { e -> e.riderW.takeIf { share(e) != null } }, Line("Motor", "motor") { e -> e.motorW.takeIf { share(e) != null } })),
            listOf(
                Kind("power", "Average", "Pedaling power", "Ride average", "W", 5.0, 20.0, false, 0, Line("Pedaling", "you") { it.riderW }),
                Kind("best", "Best 5 minutes", "Pedaling power", "Best 5 minutes of each ride", "W", 5.0, 20.0, false, 0, Line("Pedaling", "you") { it.figures.best[1] }),
            ),
            listOf(
                Kind("heart", "Average", "Heart rate", "Ride average", "bpm", 3.0, 20.0, false, 0, Line("Heart rate", "hr") { it.heartRate }),
                Kind("effort", "Same pedaling power", "Heart rate", "While pedaling at 80–140 W", "bpm", 3.0, 20.0, false, 0, Line("Heart rate", "hr") { it.figures.effortHr }),
            ),
        )
    }

    /** The pedaling part of all power, in %. */
    private fun share(e: Entry): Double? {
        val r = e.riderW ?: return null
        val m = e.motorW ?: return null
        return if (r + m > 0) r / (r + m) * 100 else null
    }

    private const val SAME = "About the same"
    private fun split(rider: Int) = "$rider% pedaling, ${100 - rider}% motor"

    /**
     * Every trend over [range] ("90", "year" or "all"). A direction is only given with ten rides or
     * more, and when the first and last third differ by more than their spread explains.
     */
    fun trends(all: List<Entry>, range: String, now: Long, zone: ZoneId, metric: Boolean): Map<String, Any?> {
        val rides = all.sortedBy { it.start }
        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val from = when (range) {
            "90" -> now - 90 * DAY
            "year" -> today.withDayOfYear(1).atStartOfDay(zone).toEpochSecond()
            else -> Long.MIN_VALUE
        }
        val compared = rides.filter { it.compared }
        val shown = compared.filter { it.start >= from }
        val summary = ArrayList<Map<String, Any?>>()
        val charts = charts(metric).mapNotNull { kinds ->
            // An option nothing was ever recorded for is left out, e.g. heart rate without a strap.
            val used = kinds.filter { k -> compared.any { e -> k.lines.all { it.value(e) != null } } }
            if (used.isEmpty()) return@mapNotNull null
            linkedMapOf("key" to kinds[0].key, "options" to used.mapIndexed { i, k -> option(k, shown, if (i == 0) summary else null) })
        }
        return linkedMapOf(
            "range" to range, "rides" to shown.size, "need" to NEED, "from" to shown.firstOrNull()?.start, "to" to shown.lastOrNull()?.start,
            "summary" to summary, "charts" to charts, "weeks" to weeks(rides, range, today, zone, metric),
        )
    }

    private fun option(k: Kind, shown: List<Entry>, summary: MutableList<Map<String, Any?>>?): Map<String, Any?> {
        val rides = shown.filter { e -> k.lines.all { it.value(e) != null } }
        val values = k.lines.map { l -> rides.map { l.value(it)!! } }
        // Two lines are summed up by the pedaling part of both.
        val both = k.lines.size > 1
        val v = if (both) rides.map { share(it)!! } else values[0]
        val unit = if (both || k.unit == "%") "%" else " ${k.unit}"
        val text = { x: Double -> f("%.${k.decimals}f", x) }
        val c = change(v, if (both) 3.0 else k.step)
        val now = c?.last ?: v.takeIf { it.isNotEmpty() }?.average()
        val way = c?.up?.let { if (it) "Up" else "Down" }
        if (c != null) summary?.add(linkedMapOf(
            "name" to when (k.key) { "both" -> "Pedaling part of all power"; "power" -> "Average pedaling power"; "heart" -> "Average heart rate"; else -> k.title },
            "text" to if (way == null) SAME else "$way from ${text(c.first)}${unit.takeIf { it == "%" } ?: ""} to ${text(c.last)}$unit"))
        return linkedMapOf(
            "key" to k.key, "option" to k.option, "title" to k.title, "unit" to k.unit,
            "sub" to if (both) now?.let { split(it.roundToInt()) } ?: "" else k.sub,
            // Two lines have no single number.
            "value" to if (both) "" else now?.let(text),
            "status" to when {
                now == null -> "No data"
                c == null -> if (v.size == 1) "1 ride" else "Average of ${v.size} rides"
                way == null -> SAME
                both -> "Pedaling ${way.lowercase()} from ${text(c.first)}%"
                else -> "$way from ${text(c.first)}$unit"
            },
            "rides" to rides.mapIndexed { i, e -> linkedMapOf("id" to e.id, "t" to e.start, "text" to
                if (both) "Pedaling ${text(values[0][i])} W, motor ${text(values[1][i])} W" else text(v[i]) + unit) },
            "lines" to k.lines.mapIndexed { i, l -> linkedMapOf("name" to l.name, "color" to l.color,
                "dots" to values[i].map { Py.round(it, 2) }, "line" to line(values[i]).map { Py.round(it, 2) }) },
            "axis" to axis(values.flatten(), k.zero, k.span),
        )
    }

    internal class Change(val first: Double, val last: Double, val up: Boolean?)

    /** The averages of the first and the last third of [v], and which way they differ; null under ten values. */
    internal fun change(v: List<Double>, step: Double): Change? {
        if (v.size < NEED) return null
        val n = v.size / 3
        val a = v.take(n)
        val b = v.takeLast(n)
        fun spread(x: List<Double>) = x.average().let { m -> x.sumOf { (it - m) * (it - m) } / (x.size - 1) / x.size }
        val d = b.average() - a.average()
        return Change(a.average(), b.average(), if (abs(d) >= step && abs(d) >= 2 * sqrt(spread(a) + spread(b))) d > 0 else null)
    }

    /** The average of each value and its neighbors: two to five on each side. Empty under five values. */
    private fun line(v: List<Double>): List<Double> {
        if (v.size < 5) return emptyList()
        val h = (v.size / 8).coerceIn(2, 5)
        return v.indices.map { i -> v.subList(maxOf(0, i - h), minOf(v.size, i + h + 1)).average() }
    }

    /** Round ends and steps for [v], at most five lines; from 0 when [zero]. At least [span] wide, so small differences look small. */
    internal fun axis(v: List<Double>, zero: Boolean, span: Double): Map<String, Any> {
        val a0 = if (zero) 0.0 else v.minOrNull() ?: 0.0
        val b0 = maxOf(v.maxOrNull() ?: 1.0, a0)
        val pad = maxOf(0.0, (span - (b0 - a0)) / 2)
        val lo = maxOf(0.0, a0 - pad)
        val hi = maxOf(b0 + pad, lo + span)
        for (step in listOf(0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 25.0, 50.0, 100.0, 200.0, 250.0, 500.0, 1000.0)) {
            val a = floor(lo / step) * step
            val b = ceil(hi / step) * step
            if ((b - a) / step <= 4) return linkedMapOf("lo" to a, "hi" to b, "step" to step)
        }
        return linkedMapOf("lo" to floor(lo), "hi" to ceil(hi), "step" to ceil(hi) - floor(lo))
    }

    /** Moving hours and distance per week, Monday first, every week from the first ride in the range to this one. Short rides count too. */
    private fun weeks(rides: List<Entry>, range: String, today: LocalDate, zone: ZoneId, metric: Boolean): Map<String, Any?>? {
        fun monday(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val by = rides.groupBy { monday(Instant.ofEpochSecond(it.start).atZone(zone).toLocalDate()) }
        val last = monday(today)
        val begin = when (range) { "90" -> last.minusWeeks(12); "year" -> monday(today.withDayOfYear(1)); else -> LocalDate.MIN }
        val first = maxOf(by.keys.minOrNull() ?: return null, begin)
        val weeks = (0..ChronoUnit.WEEKS.between(first, last)).map { first.plusWeeks(it) }
        if (weeks.isEmpty()) return null
        fun option(name: String, unit: String, of: (Entry) -> Double): Map<String, Any?> {
            val v = weeks.map { by[it].orEmpty().sumOf(of) }
            // This week is not over yet, so it does not count in the average.
            return linkedMapOf("option" to name, "unit" to unit, "average" to f("%.1f", v.dropLast(1).ifEmpty { v }.average()), "values" to v.map { Py.round(it, 2) })
        }
        return linkedMapOf(
            "starts" to weeks.map { it.toString() },
            "options" to listOf(option("Hours", "h") { it.movingS / 3600.0 },
                if (metric) option("Distance", "km") { it.km } else option("Miles", "mi") { it.km / 1.609344 }),
        )
    }
}
