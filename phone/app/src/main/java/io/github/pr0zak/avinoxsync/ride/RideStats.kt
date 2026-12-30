package io.github.pr0zak.avinoxsync.ride

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Ride summary, stored samples and the dashboard API's rounded summary.
 */

/** What the `rides` table stores for one ride, before rounding. */
data class RideSummary(
    val distanceKm: Double,
    val ascentM: Double,
    val descentM: Double,
    val batteryStart: Int?,
    val batteryEnd: Int?,
    val odometerEndKm: Double?,
    val maxSpeedKmh: Double?,
    val avgRiderPowerW: Double?,
    val avgMotorPowerW: Double?,
    val maxHeartRate: Int?,
    val avgHeartRate: Double?,
    val riderEnergyKj: Double?,
    val movingTimeS: Int,
    val avgSpeedKmh: Double?,
    val avgCadence: Double?,
    val maxRiderPowerW: Double?,
    val maxMotorPowerW: Double?,
    /** Moving seconds per assist level, keys as text in text order (as in the JSON). */
    val assistSeconds: Map<String, Int>,
    val sampleCount: Int,
)

object RideStats {

    fun summarize(r: Ride): RideSummary {
        val moving = r.samples.filter { it.speed > 0 }
        val pedalling = moving.map { it.cadence }.filter { it > 0 }
        val hrs = r.samples.mapNotNull { it.heartRate?.takeIf { hr -> hr != 0 } }
        // Each sample stands for ~1 s; count moving seconds per assist level.
        val assist = sortedMapOf<String, Int>()
        for (s in moving) assist.merge(s.assist.toString(), 1, Int::plus)
        // The bike's energy counter can carry on from the ride before, so only its rise counts.
        val energy = (Py.max(r.samples.map { it.riderEnergyKj }) ?: 0.0) - (r.samples.firstOrNull()?.riderEnergyKj ?: 0.0)
        return RideSummary(
            distanceKm = r.distanceKm,
            ascentM = r.ascentM,
            descentM = r.descentM,
            batteryStart = r.batteryStart,
            batteryEnd = r.batteryEnd,
            odometerEndKm = r.odometerEndKm,
            maxSpeedKmh = Py.max(r.samples.map { it.speed }),
            avgRiderPowerW = Py.mean(moving.map { it.riderPower }),
            avgMotorPowerW = Py.mean(moving.map { it.motorPower }),
            maxHeartRate = hrs.maxOrNull(),
            avgHeartRate = Py.meanOfInts(hrs),
            riderEnergyKj = energy.takeIf { it != 0.0 },
            movingTimeS = moving.size,
            avgSpeedKmh = Py.mean(moving.map { it.speed }),
            avgCadence = Py.mean(pedalling),
            maxRiderPowerW = Py.max(r.samples.map { it.riderPower }),
            maxMotorPowerW = Py.max(r.samples.map { it.motorPower }),
            assistSeconds = assist,
            sampleCount = r.samples.size,
        )
    }

    /**
     * Seconds (samples, about one a second) in each gear while moving, by gear number. 0 is what
     * the bike records before it knows the gear, so it is not counted.
     */
    fun gearSeconds(gears: List<Int?>, speeds: List<Float?>): Map<Int, Int> =
        movingSeconds(gears.map { g -> g?.takeIf { it > 0 } }, speeds)

    /** Seconds (samples) at each of [states] while moving, by state; null is not counted. */
    fun movingSeconds(states: List<Int?>, speeds: List<Float?>): Map<Int, Int> {
        val out = java.util.TreeMap<Int, Int>()
        states.forEachIndexed { i, g ->
            if (g != null && (speeds.getOrNull(i) ?: 0f) > 0f) out[g] = (out[g] ?: 0) + 1
        }
        return out
    }

    /** The first and last sample of every stretch in [state], in order; one sample is one entry. */
    fun stretchEnds(states: List<Int?>, state: Int): List<Int> {
        val out = ArrayList<Int>()
        for (i in states.indices) {
            if (states[i] != state) continue
            if (states.getOrNull(i - 1) != state || states.getOrNull(i + 1) != state) out.add(i)
        }
        return out
    }

    /** The first of [stops] after [from], the first of all after the last one or without [from]. */
    fun nextStop(stops: List<Int>, from: Int?): Int? =
        stops.firstOrNull { from != null && it > from } ?: stops.firstOrNull()

    /** At most one sample per [strideS] seconds (by timestamp); 1 keeps every sample. */
    fun thin(r: Ride, strideS: Int): List<Sample> {
        if (strideS <= 1) return r.samples
        val kept = ArrayList<Sample>()
        var last: Long? = null
        for (s in r.samples) {
            val ts = s.timestamp ?: continue
            if (last == null || ts - last >= strideS) {
                kept.add(s)
                last = ts
            }
        }
        return kept
    }

    /**
     * The samples kept for charts, in order: thinned, without those that have
     * no timestamp, sorted by time (stable, so equal times keep file order).
     */
    fun stored(r: Ride, strideS: Int = 1): List<Sample> =
        thin(r, strideS).filter { it.timestamp != null }.sortedBy { it.timestamp }

    private val ISO = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'+00:00'", Locale.ROOT)
        .withZone(ZoneOffset.UTC)

    /** A UTC time as Python's `datetime.isoformat()` writes it (whole seconds, years 1970-9999). */
    fun iso(epochS: Long): String {
        require(epochS in 0..RideParser.MAX_TIMESTAMP) { "time out of range: $epochS" }
        return ISO.format(Instant.ofEpochSecond(epochS))
    }

    private fun round0(v: Double?): Long? = v?.let { Py.roundInt(it) }

    private fun round(v: Double?, nd: Int): Double? = v?.let { Py.round(it, nd) }

    /** Python truthiness of a float: None and 0.0 are false. */
    private fun truthy(v: Double?): Double? = v?.takeIf { it != 0.0 }

    /**
     * The summary fields of `GET /api/rides` and `GET /api/rides/{id}`, same
     * keys, order, rounding and types (Long where the JSON has an int).
     */
    fun apiSummary(
        id: Long,
        rideId: Long,
        serial: String,
        start: Long,
        end: Long,
        durationS: Long,
        s: RideSummary,
    ): LinkedHashMap<String, Any?> = linkedMapOf(
        "id" to id,
        "ride_id" to rideId,
        "serial" to serial,
        "start" to iso(start),
        "end" to iso(end),
        "duration_s" to durationS,
        "distance_km" to Py.round(s.distanceKm, 2),
        "ascent_m" to Py.round(s.ascentM, 1),
        "descent_m" to Py.round(s.descentM, 1),
        "battery_start" to s.batteryStart?.toLong(),
        "battery_end" to s.batteryEnd?.toLong(),
        "odometer_end_km" to round(truthy(s.odometerEndKm), 1),
        "max_speed_kmh" to round(truthy(s.maxSpeedKmh), 1),
        "avg_rider_power_w" to round0(truthy(s.avgRiderPowerW)),
        "avg_motor_power_w" to round0(truthy(s.avgMotorPowerW)),
        "max_heart_rate" to s.maxHeartRate?.toLong(),
        "avg_heart_rate" to round0(s.avgHeartRate),
        "rider_energy_kj" to round0(truthy(s.riderEnergyKj)),
        "moving_time_s" to s.movingTimeS.toLong(),
        "avg_speed_kmh" to round(s.avgSpeedKmh, 1),
        "avg_cadence" to round0(s.avgCadence),
        "max_rider_power_w" to round0(s.maxRiderPowerW),
        "max_motor_power_w" to round0(s.maxMotorPowerW),
        "assist_seconds" to s.assistSeconds.mapValues { it.value.toLong() },
        "sample_count" to s.sampleCount.toLong(),
        // Whole-ride battery use per distance; per-stretch figures are in the drain.
        "battery_pct_per_km" to
            if (s.batteryStart != null && s.batteryEnd != null && s.distanceKm >= 0.5) {
                Py.round((s.batteryStart.toLong() - s.batteryEnd.toLong()) / s.distanceKm, 3)
            } else {
                null
            },
    )

    /**
     * The ride detail's `series`: one list per channel over the stored
     * samples, keys in the dashboard's order (before
     * `battery_drain_pct_per_km` is added).
     */
    fun series(stored: List<Sample>): LinkedHashMap<String, List<Any?>> = linkedMapOf(
        "t" to stored.map { it.timestamp },
        "distance_km" to stored.map { it.distanceKm },
        "speed_kmh" to stored.map { it.speed },
        "assist" to stored.map { it.assist.toLong() },
        "gear" to stored.map { it.gear.toLong() },
        "cadence" to stored.map { it.cadence },
        "rider_power_w" to stored.map { it.riderPower },
        "motor_power_w" to stored.map { it.motorPower },
        "rider_torque_nm" to stored.map { it.riderTorque },
        "motor_torque_nm" to stored.map { it.motorTorque },
        "altitude_m" to stored.map { it.altitudeM },
        "gradient_pct" to stored.map { it.gradientPct },
        "heart_rate" to stored.map { it.heartRate?.toLong() },
        "battery_pct" to stored.map { it.batteryPct?.toLong() },
        "temperature_c" to stored.map { it.temperatureC },
        "lat" to stored.map { it.latitude },
        "lon" to stored.map { it.longitude },
    )

    /**
     * The channels the dashboard's "What the bike records" page counts, as in
     * api/fields.py: (column, counted when non-zero). Zero-omitted channels
     * count non-zero samples; the rest count samples that have a value.
     */
    val FIELDS: List<Pair<String, Boolean>> = listOf(
        "speed_kmh" to true, "distance_km" to true, "assist" to true, "gear" to true,
        "cadence" to true, "rider_power_w" to true, "motor_power_w" to true,
        "rider_torque_nm" to true, "motor_torque_nm" to true, "altitude_m" to false,
        "gradient_pct" to true, "latitude" to false, "heart_rate" to false,
        "battery_pct" to false, "odometer_km" to false, "temperature_c" to false,
    )

    private fun column(s: Sample, field: String): Number? = when (field) {
        "speed_kmh" -> s.speed
        "distance_km" -> s.distanceKm
        "assist" -> s.assist
        "gear" -> s.gear
        "cadence" -> s.cadence
        "rider_power_w" -> s.riderPower
        "motor_power_w" -> s.motorPower
        "rider_torque_nm" -> s.riderTorque
        "motor_torque_nm" -> s.motorTorque
        "altitude_m" -> s.altitudeM
        "gradient_pct" -> s.gradientPct
        "latitude" -> s.latitude
        "heart_rate" -> s.heartRate
        "battery_pct" -> s.batteryPct
        "odometer_km" -> s.odometerKm
        "temperature_c" -> s.temperatureC
        else -> error("unknown field $field")
    }

    /** Samples carrying each channel, for one ride's stored samples. */
    fun fieldCounts(stored: List<Sample>): LinkedHashMap<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for ((field, zeroIsMissing) in FIELDS) {
            out[field] = stored.count { s ->
                val v = column(s, field)
                v != null && (!zeroIsMissing || v.toDouble() != 0.0)
            }
        }
        return out
    }

    /** Samples per heart rate (bpm), for zones at any max HR without re-reading the ride. */
    fun hrCounts(stored: List<Sample>): Map<Int, Int> {
        val out = sortedMapOf<Int, Int>()
        for (s in stored) s.heartRate?.let { out.merge(it, 1, Int::plus) }
        return out
    }

    /** The ride detail's map track: [lat, lon] rounded to 6 places, samples with both only. */
    fun track(stored: List<Sample>): List<List<Double>> = stored.mapNotNull { s ->
        val lat = s.latitude ?: return@mapNotNull null
        val lon = s.longitude ?: return@mapNotNull null
        listOf(Py.round(lat, 6), Py.round(lon, 6))
    }
}
