package io.github.pr0zak.avinoxsync.ride

import java.math.BigDecimal
import java.util.Locale

/**
 * Parser for Avinox Ride `cloud_ride_rec_*.proto` recordings.
 *
 * The format was reverse-engineered (docs/FINDINGS.md §4); field numbers are not official.
 *
 * A ride file is a 251-byte header followed by frames; each frame carries one
 * protobuf-encoded sample (~1 Hz). All integers are little-endian.
 *
 * Plain Kotlin with no Android dependencies, so it runs in JVM unit tests.
 */
object RideParser {
    /** Must equal `PARSER_VERSION` in proto.py; bumped together. */
    const val PARSER_VERSION = 2

    const val HEADER_SIZE = 251

    /** A ride at 1 Hz for 55 hours; longer files are refused (damaged or hostile, and too big for memory). */
    const val MAX_SAMPLES = 200_000

    /** Latest accepted sample time (9999-12-31T23:59:59Z); a later time fails the ride with "time out of range". */
    const val MAX_TIMESTAMP = 253_402_300_799L
    private const val MAGIC = 0xA5A5A5A5L
    private const val FRAME_TYPE = 0x02EB

    private const val WIRE_VARINT = 0
    private const val WIRE_I64 = 1
    private const val WIRE_LEN = 2
    private const val WIRE_I32 = 5

    class FormatException(message: String) : IllegalArgumentException(message)

    fun parse(data: ByteArray, fileName: String? = null): Ride {
        if (data.size < HEADER_SIZE || u32(data, 0) != MAGIC) {
            throw FormatException("not an Avinox cloud ride record")
        }
        val rideId = u32(data, 6)
        val start = u32(data, 10)
        val end = u32(data, 14)
        val ascent = Float.fromBits(u32(data, 22).toInt()).toDouble()
        val descent = Float.fromBits(u32(data, 26).toInt()).toDouble()
        if (!ascent.isFinite() || !descent.isFinite()) throw FormatException("ascent or descent is not a number")
        val serial = ascii(data, 110, 128)

        val samples = ArrayList<Sample>(data.size / 80)
        // Walk frames to EOF; do not trust any header sample count.
        var p = HEADER_SIZE
        val n = data.size
        while (p < n) {
            if (n - p < 4) throw FormatException("truncated frame header")
            val ftype = u16(data, p)
            val flen = u16(data, p + 2)
            if (ftype != FRAME_TYPE) {
                throw FormatException(String.format(Locale.ROOT, "unknown frame type 0x%04x at byte %d", ftype, p))
            }
            if (samples.size >= MAX_SAMPLES) throw FormatException("more than $MAX_SAMPLES samples")
            val from = p + 4
            val to = minOf(from + flen, n) // a slice past the end is cut short, as in Python
            samples.add(Sample.fromFields(decodeMessage(data, from, to)))
            // frame = [type:2][len:2][payload:flen][trailer:2]
            p += flen + 6
        }
        return Ride(rideId, start, end, ascent, descent, serial, samples, fileName)
    }

    /** Stands in for a length-delimited value; no field Sample reads may have one. */
    internal object Bytes

    /** Decode one protobuf message to field number → raw value (Long bit pattern, or [Bytes]). */
    internal fun decodeMessage(buf: ByteArray, from: Int, to: Int): Map<Long, Any> {
        val out = HashMap<Long, Any>()
        var p = from
        while (p < to) {
            val (tag, p1) = readVarint(buf, p, to)
            p = p1
            val fnum = tag ushr 3
            when ((tag and 7).toInt()) {
                WIRE_VARINT -> {
                    val (v, p2) = readVarint(buf, p, to)
                    out[fnum] = v
                    p = p2
                }
                WIRE_I64 -> {
                    if (to - p < 8) throw FormatException("truncated fixed64")
                    out[fnum] = u32(buf, p) or (u32(buf, p + 4) shl 32)
                    p += 8
                }
                WIRE_I32 -> {
                    if (to - p < 4) throw FormatException("truncated fixed32")
                    out[fnum] = u32(buf, p)
                    p += 4
                }
                WIRE_LEN -> {
                    val (ln, p2) = readVarint(buf, p, to)
                    // A length past the end takes what is there and ends the message.
                    out[fnum] = Bytes
                    p = if (ln < 0 || ln > (to - p2).toLong()) to else p2 + ln.toInt()
                }
                else -> throw FormatException("unsupported wire type ${tag and 7}")
            }
        }
        return out
    }

    /** Returns (value as a 64-bit pattern, next position). Over 64 bits is an error. */
    private fun readVarint(buf: ByteArray, start: Int, end: Int): Pair<Long, Int> {
        var value = 0L
        var shift = 0
        var pos = start
        while (true) {
            if (pos >= end) throw FormatException("truncated varint")
            val b = buf[pos].toInt() and 0xFF
            pos++
            val bits = (b and 0x7F).toLong()
            if (bits != 0L && (shift >= 64 || (shift == 63 && bits > 1))) {
                throw FormatException("varint over 64 bits")
            }
            if (shift < 64) value = value or (bits shl shift)
            if (b and 0x80 == 0) return value to pos
            shift += 7
        }
    }

    private fun u16(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, p: Int): Long =
        ((b[p].toLong() and 0xFF)) or
            ((b[p + 1].toLong() and 0xFF) shl 8) or
            ((b[p + 2].toLong() and 0xFF) shl 16) or
            ((b[p + 3].toLong() and 0xFF) shl 24)

    /** Up to the first NUL; non-ASCII bytes become U+FFFD (Python's "replace"). */
    private fun ascii(b: ByteArray, from: Int, to: Int): String {
        val sb = StringBuilder()
        for (i in from until to) {
            val c = b[i].toInt() and 0xFF
            if (c == 0) break
            sb.append(if (c < 0x80) c.toChar() else '\uFFFD')
        }
        return sb.toString()
    }
}

private const val EXACT = 1L shl 53

/**
 * [v] / [divisor] rounded once, as Python's int / int does. Up to 2^53 a Long
 * converts to Double exactly; past that, the exact decimal quotient is parsed.
 */
private fun divide(v: Long, divisor: Int, signed: Boolean): Double {
    if (v in -EXACT..EXACT && (signed || v >= 0)) return v.toDouble() / divisor
    val exact = if (signed) BigDecimal.valueOf(v) else BigDecimal(v.toULong().toString())
    return exact.divide(BigDecimal.valueOf(divisor.toLong())).toPlainString().toDouble()
}

/** proto3 leaves zero values out of the message, so absent means 0. */
private fun zero(v: Any?, divisor: Int = 1, signed: Boolean = false): Double =
    if (v is Long) divide(v, divisor, signed) else 0.0

private fun scaled(v: Any?, divisor: Int, signed: Boolean = false): Double? =
    if (v is Long) divide(v, divisor, signed) else null

private fun asLong(v: Any?): Long? = v as? Long

/** GPS doubles arrive as a 64-bit pattern; NaN and infinity count as missing (as proto.py). */
private fun gps(v: Any?): Double? = asLong(v)?.let { Double.fromBits(it) }?.takeIf { it.isFinite() }

/** An integer field already range-checked by check(); null when absent. */
private fun asInt(v: Any?): Int? = (v as? Long)?.toInt()

/** Fields Sample reads, and the largest value each integer field may hold (as proto.py). */
private val KNOWN = longArrayOf(7, 8, 9, 10, 11, 12, 13, 14, 15, 22, 23, 31, 32, 39, 40, 41, 42, 51, 52, 71, 72, 73, 75)
private val INT_MAX = mapOf(
    8L to Int.MAX_VALUE.toLong(), 22L to Int.MAX_VALUE.toLong(), 51L to Int.MAX_VALUE.toLong(),
    71L to Int.MAX_VALUE.toLong(), 72L to RideParser.MAX_TIMESTAMP, 75L to Long.MAX_VALUE,
)

/** Refuse a known field with the wrong wire type or an out-of-range integer, as proto.py does. */
private fun check(f: Map<Long, Any>) {
    for (k in KNOWN) {
        val v = f[k] ?: continue
        if (v !is Long) throw RideParser.FormatException("field $k has the wrong wire type")
        val max = INT_MAX[k] ?: continue
        // Stored as a bit pattern: negative means 2^63 or more as unsigned.
        if (v < 0 || v > max) throw RideParser.FormatException("field $k out of range")
    }
}

/**
 * One ~1 Hz sample.
 *
 * Motion, power, torque, assist, gear, distance and gradient are proto3 fields
 * that the bike omits when zero, so they are never null (0 = stopped, coasting
 * or flat). GPS, heart rate and temperature can be missing (no fix, no strap,
 * no reading) and are null then.
 */
data class Sample(
    val timestamp: Long? = null,
    val speed: Double = 0.0,           // km/h
    val assist: Int = 0,               // 0-5
    val cadence: Double = 0.0,         // rpm
    val motorTorque: Double = 0.0,     // Nm
    val riderTorque: Double = 0.0,     // Nm
    val totalTorque: Double = 0.0,     // Nm
    val riderPower: Double = 0.0,      // W
    val motorPower: Double = 0.0,      // W
    val totalPower: Double = 0.0,      // W
    val gear: Int = 0,
    val distanceKm: Double = 0.0,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeM: Double? = null,
    val gradientPct: Double = 0.0,
    val temperatureC: Double? = null,
    val pressureKpa: Double? = null,
    val heartRate: Int? = null,
    val riderEnergyKj: Double = 0.0,
    val batteryPct: Int? = null,
    val odometerKm: Double? = null,
    val event: Long? = null,
) {
    companion object {
        internal fun fromFields(f: Map<Long, Any>): Sample {
            check(f)
            val temp = asLong(f[41L]) // signed 64-bit
            val hr = asInt(f[51L])
            return Sample(
                timestamp = asLong(f[72L]),
                speed = zero(f[7L], 100),
                assist = asInt(f[8L]) ?: 0,
                cadence = zero(f[9L], 100),
                motorTorque = zero(f[10L], 100),
                riderTorque = zero(f[11L], 100),
                totalTorque = zero(f[12L], 100),
                riderPower = zero(f[13L], 100),
                motorPower = zero(f[14L], 100),
                totalPower = zero(f[15L], 100),
                gear = asInt(f[22L]) ?: 0,
                distanceKm = zero(f[23L], 1000),
                latitude = gps(f[31L]),
                longitude = gps(f[32L]),
                altitudeM = scaled(f[39L], 100, signed = true),
                gradientPct = zero(f[40L], 100, signed = true),
                // -99900 is the "no reading" sentinel
                temperatureC = if (temp == null || temp == -99900L) null else divide(temp, 100, signed = true),
                pressureKpa = scaled(f[42L], 100),
                heartRate = hr?.takeIf { it != 0 },
                riderEnergyKj = zero(f[52L], 1000),
                batteryPct = asInt(f[71L]),
                odometerKm = scaled(f[73L], 1000),
                event = asLong(f[75L]),
            )
        }
    }
}

data class Ride(
    val rideId: Long,
    val start: Long,
    val end: Long,
    val ascentM: Double,
    val descentM: Double,
    val serial: String,
    val samples: List<Sample>,
    val fileName: String? = null,
) {
    val durationS: Long get() = end - start

    val distanceKm: Double get() = samples.maxOfOrNull { it.distanceKm } ?: 0.0

    /** First non-zero battery reading (0 counts as missing, as in proto.py). */
    val batteryStart: Int? get() = samples.firstOrNull { (it.batteryPct ?: 0) != 0 }?.batteryPct

    val batteryEnd: Int? get() = samples.lastOrNull { (it.batteryPct ?: 0) != 0 }?.batteryPct

    val odometerEndKm: Double? get() = samples.lastOrNull { (it.odometerKm ?: 0.0) != 0.0 }?.odometerKm
}
