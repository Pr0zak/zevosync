package io.github.pr0zak.avinoxsync.ride

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToLong

/**
 * Writes a ride as a FIT activity file, the format Garmin Connect, Strava,
 * Intervals.icu, Komoot and TrainingPeaks import.
 *
 * Our own small encoder: Garmin's FIT SDK licence does not clearly allow
 * shipping it in an MIT-licensed app. Field numbers, types and scales are
 * from Garmin's FIT profile (FIT Java SDK 21.223.0). The file holds one
 * file_id, a timer start event, one record per second of the ride, a timer
 * stop event, one lap, one session and the activity message, in that order.
 *
 * The bike's serial number is never written; file_id.serial_number is the
 * ride id, so exporting the same ride again gives the same file.
 *
 * The temperature in the ride file is not known to be the air's, so it is left
 * out: Garmin Connect shows the record temperature as air temperature.
 */
object Fit {

    /** FIT time 0 is 1989-12-31T00:00:00Z. */
    private const val FIT_EPOCH = 631065600L

    // Base types (FIT protocol 2.0).
    private const val ENUM = 0x00
    private const val SINT8 = 0x01
    private const val UINT8 = 0x02
    private const val UINT16 = 0x84
    private const val SINT32 = 0x85
    private const val UINT32 = 0x86
    private const val UINT32Z = 0x8C

    // Global message numbers.
    private const val FILE_ID = 0
    private const val SESSION = 18
    private const val LAP = 19
    private const val RECORD = 20
    private const val EVENT = 21
    private const val ACTIVITY = 34

    const val SPORT_CYCLING = 2
    const val SUB_SPORT_E_BIKE_MOUNTAIN = 47
    private const val MANUFACTURER_DEVELOPMENT = 255

    private class Field(val num: Int, val type: Int) {
        val size: Int = when (type) {
            ENUM, SINT8, UINT8 -> 1
            UINT16 -> 2
            else -> 4
        }
        /** The "no value" marker for this type. */
        val invalid: Long = when (type) {
            ENUM, UINT8 -> 0xFF
            SINT8 -> 0x7F
            UINT16 -> 0xFFFF
            SINT32 -> 0x7FFFFFFF
            UINT32 -> 0xFFFFFFFFL
            else -> 0 // UINT32Z
        }
    }

    private class Writer {
        val out = ByteArrayOutputStream()
        private val defined = HashMap<Int, List<Field>>()

        fun define(local: Int, global: Int, fields: List<Field>) {
            out.write(0x40 or local)
            out.write(0)          // reserved
            out.write(0)          // little-endian
            le(global.toLong(), 2)
            out.write(fields.size)
            for (f in fields) { out.write(f.num); out.write(f.size); out.write(f.type) }
            defined[local] = fields
        }

        /** One data message; a null value is written as the type's "no value" marker. */
        fun data(local: Int, values: List<Long?>) {
            val fields = defined.getValue(local)
            require(values.size == fields.size)
            out.write(local)
            for ((f, v) in fields.zip(values)) le(fit(f, v), f.size)
        }

        private fun fit(f: Field, v: Long?): Long {
            if (v == null) return f.invalid
            val (lo, hi) = when (f.type) {
                ENUM, UINT8 -> 0L to 0xFEL
                SINT8 -> -0x7FL to 0x7EL
                UINT16 -> 0L to 0xFFFEL
                SINT32 -> -0x7FFFFFFFL to 0x7FFFFFFEL
                UINT32 -> 0L to 0xFFFFFFFEL
                else -> 1L to 0xFFFFFFFFL
            }
            return if (v < lo || v > hi) f.invalid else v
        }

        private fun le(v: Long, n: Int) {
            for (i in 0 until n) out.write(((v ushr (8 * i)) and 0xFF).toInt())
        }
    }

    private fun fitTime(epochS: Long): Long = epochS - FIT_EPOCH

    private fun semicircles(deg: Double?): Long? = deg?.let { (it * (2147483648.0 / 180.0)).roundToLong() }

    private fun scaled(v: Double?, scale: Double, offset: Double = 0.0): Long? =
        v?.let { ((it + offset) * scale).roundToLong() }

    /**
     * The ride as FIT bytes. [zone] sets activity.local_timestamp (Garmin
     * Connect shows the ride's local time from it). Null when the ride has
     * no samples with a time.
     */
    fun of(r: Ride, zone: ZoneId = ZoneId.systemDefault()): ByteArray? {
        // One record per second: FIT readers expect rising timestamps.
        val samples = RideStats.stored(r).distinctBy { it.timestamp }
        if (samples.isEmpty()) return null
        val summary = RideStats.summarize(r)
        val start = minOf(r.start, samples.first().timestamp!!)
        val end = maxOf(r.end, samples.last().timestamp!!)
        val elapsedMs = (end - start) * 1000
        // The timer stops between the parts of a merged ride.
        val timerMs = elapsedMs - r.breaks.sumOf { (a, b) -> maxOf(0L, b - a) } * 1000
        val distanceCm = scaled(summary.distanceKm * 1000, 100.0)

        val w = Writer()

        w.define(0, FILE_ID, listOf(Field(0, ENUM), Field(1, UINT16), Field(2, UINT16), Field(3, UINT32Z), Field(4, UINT32)))
        w.data(0, listOf(4L /* activity */, MANUFACTURER_DEVELOPMENT.toLong(), 0L, (r.rideId and 0xFFFFFFFFL).takeIf { it != 0L } ?: 1L, fitTime(start)))

        w.define(1, EVENT, listOf(Field(253, UINT32), Field(0, ENUM), Field(1, ENUM)))
        w.data(1, listOf(fitTime(start), 0L /* timer */, 0L /* start */))

        w.define(2, RECORD, listOf(
            Field(253, UINT32),  // timestamp
            Field(0, SINT32),    // position_lat, semicircles
            Field(1, SINT32),    // position_long
            Field(2, UINT16),    // altitude, scale 5, offset 500 m
            Field(3, UINT8),     // heart_rate, bpm
            Field(4, UINT8),     // cadence, rpm
            Field(5, UINT32),    // distance, scale 100, m
            Field(6, UINT16),    // speed, scale 1000, m/s
            Field(7, UINT16),    // power (the rider's), W
            Field(82, UINT16),   // motor_power, W
            Field(118, UINT8),   // ebike_battery_level, %
            Field(119, UINT8),   // ebike_assist_mode (0 Off, 1 Eco, 2 Trail, 3 Turbo, 4 Auto, 5 Boost)
        ))
        val breaks = ArrayDeque(r.breaks)
        for (s in samples) {
            while (breaks.isNotEmpty() && s.timestamp!! >= breaks.first().second) {
                val (stop, go) = breaks.removeFirst()
                w.data(1, listOf(fitTime(stop), 0L /* timer */, 4L /* stop_all */))
                w.data(1, listOf(fitTime(go), 0L /* timer */, 0L /* start */))
            }
            w.data(2, listOf(
                fitTime(s.timestamp!!),
                semicircles(s.latitude),
                semicircles(s.longitude),
                scaled(s.altitudeM, 5.0, 500.0),
                s.heartRate?.toLong(),
                s.cadence.roundToLong(),
                scaled(s.distanceKm * 1000, 100.0),
                scaled(s.speed / 3.6, 1000.0),
                s.riderPower.roundToLong(),
                s.motorPower.roundToLong(),
                s.batteryPct?.takeIf { it != 0 }?.toLong(),
                s.assist.toLong(),
            ))
        }

        w.data(1, listOf(fitTime(end), 0L /* timer */, 4L /* stop_all */))

        w.define(3, LAP, listOf(
            Field(253, UINT32), Field(0, ENUM), Field(1, ENUM), Field(2, UINT32),
            Field(7, UINT32), Field(8, UINT32), Field(9, UINT32),
        ))
        w.data(3, listOf(fitTime(end), 9L /* lap */, 1L /* stop */, fitTime(start), elapsedMs, timerMs, distanceCm))

        w.define(4, SESSION, listOf(
            Field(253, UINT32),  // timestamp
            Field(0, ENUM),      // event
            Field(1, ENUM),      // event_type
            Field(2, UINT32),    // start_time
            Field(5, ENUM),      // sport
            Field(6, ENUM),      // sub_sport
            Field(7, UINT32),    // total_elapsed_time, scale 1000, s
            Field(8, UINT32),    // total_timer_time, scale 1000, s
            Field(9, UINT32),    // total_distance, scale 100, m
            Field(14, UINT16),   // avg_speed, scale 1000, m/s
            Field(15, UINT16),   // max_speed
            Field(16, UINT8),    // avg_heart_rate
            Field(17, UINT8),    // max_heart_rate
            Field(18, UINT8),    // avg_cadence
            Field(20, UINT16),   // avg_power
            Field(21, UINT16),   // max_power
            Field(22, UINT16),   // total_ascent, m
            Field(23, UINT16),   // total_descent, m
            Field(25, UINT16),   // first_lap_index
            Field(26, UINT16),   // num_laps
            Field(48, UINT32),   // total_work, J
        ))
        w.data(4, listOf(
            fitTime(end), 8L /* session */, 1L /* stop */, fitTime(start),
            SPORT_CYCLING.toLong(), SUB_SPORT_E_BIKE_MOUNTAIN.toLong(),
            elapsedMs, timerMs, distanceCm,
            scaled(summary.avgSpeedKmh?.div(3.6), 1000.0),
            scaled(summary.maxSpeedKmh?.div(3.6), 1000.0),
            summary.avgHeartRate?.roundToLong(),
            summary.maxHeartRate?.toLong(),
            summary.avgCadence?.roundToLong(),
            summary.avgRiderPowerW?.roundToLong(),
            summary.maxRiderPowerW?.roundToLong(),
            r.ascentM.roundToLong(),
            r.descentM.roundToLong(),
            0L, 1L,
            summary.riderEnergyKj?.let { (it * 1000).roundToLong() },
        ))

        val offsetS = zone.rules.getOffset(Instant.ofEpochSecond(end)).totalSeconds
        w.define(5, ACTIVITY, listOf(
            Field(253, UINT32), Field(0, UINT32), Field(1, UINT16), Field(2, ENUM),
            Field(3, ENUM), Field(4, ENUM), Field(5, UINT32),
        ))
        w.data(5, listOf(fitTime(end), timerMs, 1L, 0L /* manual */, 26L /* activity */, 1L /* stop */, fitTime(end) + offsetS))

        return file(w.out.toByteArray())
    }

    /** Header (14 bytes, with its own CRC) + records + file CRC. */
    private fun file(records: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val header = ByteArray(12)
        header[0] = 14
        header[1] = 0x20                       // protocol 2.0
        val profile = 21223                    // profile 21.223
        header[2] = (profile and 0xFF).toByte(); header[3] = (profile shr 8).toByte()
        for (i in 0 until 4) header[4 + i] = ((records.size ushr (8 * i)) and 0xFF).toByte()
        header[8] = '.'.code.toByte(); header[9] = 'F'.code.toByte(); header[10] = 'I'.code.toByte(); header[11] = 'T'.code.toByte()
        out.write(header)
        val hcrc = crc(header, 0, header.size)
        out.write(hcrc and 0xFF); out.write(hcrc shr 8)
        out.write(records)
        val all = out.toByteArray()
        val fcrc = crc(all, 0, all.size)
        out.write(fcrc and 0xFF); out.write(fcrc shr 8)
        return out.toByteArray()
    }

    private val CRC_TABLE = intArrayOf(
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400,
    )

    /** The FIT CRC-16, as in Garmin's protocol description. */
    fun crc(b: ByteArray, from: Int, to: Int): Int {
        var crc = 0
        for (i in from until to) {
            val byte = b[i].toInt() and 0xFF
            var tmp = CRC_TABLE[crc and 0xF]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[byte and 0xF]
            tmp = CRC_TABLE[crc and 0xF]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[(byte shr 4) and 0xF]
        }
        return crc
    }
}
