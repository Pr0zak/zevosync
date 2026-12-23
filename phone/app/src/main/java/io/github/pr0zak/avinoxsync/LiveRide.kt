package io.github.pr0zak.avinoxsync

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One live ride message from the bike (57/84, ten a second; docs/FINDINGS.md). */
data class Motion(
    /** Assist level, numbered as in ride files. */
    val mode: Int,
    val motorPower: Int,
    val riderPower: Int,
    val motorTorque: Int,
    val riderTorque: Int,
    val speedKmh: Int,
    val cadence: Int,
    /** 0 until the bike knows the gear. */
    val gear: Int,
) {
    companion object {
        fun parse(p: ByteArray): Motion? {
            if (p.size < 35) return null
            fun u16(o: Int) = (p[o].toInt() and 0xFF) or ((p[o + 1].toInt() and 0xFF) shl 8)
            return Motion(
                mode = p[9].toInt() and 0xFF,
                motorPower = u16(14), riderPower = u16(16),
                motorTorque = u16(22), riderTorque = u16(24),
                speedKmh = u16(30), cadence = u16(32),
                gear = p[34].toInt() and 0xFF,
            )
        }
    }
}

/**
 * The newest message with power and torque averaged over the last second: they change with every
 * part of a pedal turn, too fast to read. Speed, cadence, gear and assist are the newest values.
 */
class MotionSmoother(private val windowMs: Long = 1_000) {
    private val recent = ArrayDeque<Pair<Long, Motion>>()

    fun add(at: Long, m: Motion): Motion {
        if (recent.isNotEmpty() && at < recent.last().first) recent.clear()
        recent.addLast(at to m)
        while (at - recent.first().first >= windowMs) recent.removeFirst()
        fun avg(of: (Motion) -> Int) = Math.round(recent.sumOf { of(it.second) }.toDouble() / recent.size).toInt()
        return m.copy(
            motorPower = avg { it.motorPower }, riderPower = avg { it.riderPower },
            motorTorque = avg { it.motorTorque }, riderTorque = avg { it.riderTorque },
        )
    }

    fun clear() = recent.clear()
}

/** Rider and motor power at one moment; [at] counts from the phone's start. */
data class PowerPoint(val at: Long, val rider: Int, val motor: Int)

/** The trace with [m] added (if any) and everything older than [keepMs] dropped. */
fun List<PowerPoint>.plusPower(at: Long, m: Motion?, keepMs: Long): List<PowerPoint> {
    val kept = filter { at - it.at in 0..keepMs }
    return if (m == null) kept else kept + PowerPoint(at, m.riderPower, m.motorPower)
}

/**
 * The bike's setting that turns the live ride messages on. Its own value is stored before the
 * first change and stays stored until it is back on the bike, so a lost connection or a killed
 * app does not lose it: the next connection restores it.
 *
 * [read] and [write] talk to the bike and throw when it does not answer; [read] gives null when
 * the bike answers without a usable value, [write] tells whether the bike then reports the value.
 */
class LiveDataSwitch(
    private val stored: () -> Int?,
    private val store: (Int?) -> Boolean,
    private val read: suspend () -> Int?,
    private val write: suspend (Int) -> Boolean,
) {
    enum class On { YES, REFUSED, UNSUPPORTED }

    suspend fun turnOn(): On {
        if (stored() == null) {
            val now = read() ?: return On.UNSUPPORTED
            if (now == 1) return On.YES              // already on: nothing to change or restore
            check(store(now)) { "The bike's setting could not be stored on the phone." }
        }
        return if (write(1)) On.YES else On.REFUSED
    }

    /** True when the bike has its own value again. */
    suspend fun restore(): Boolean {
        val own = stored() ?: return true
        if (!write(own)) return false
        return store(null)
    }
}

/**
 * The live ride view's connection. It runs outside the screen, because putting the bike's setting
 * back takes a moment after the screen has closed.
 */
object LiveRide {
    enum class Link { CONNECTING, ON, OFF, AWAY, BUSY, NO_BLUETOOTH, UNSUPPORTED }

    data class State(
        val link: Link = Link.CONNECTING,
        /** Null when no message came in the last seconds: old numbers are never shown as live. */
        val motion: Motion? = null,
        val batteryPct: Int? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    /** The last minute of power. Kept here so that turning the phone does not clear the graph. */
    const val TRACE_MS = 60_000L
    private val _trace = MutableStateFlow(emptyList<PowerPoint>())
    val trace: StateFlow<List<PowerPoint>> = _trace

    @Volatile private var job: Job? = null
    private var lateStop: Job? = null

    /** Held by a run until the bike's setting is back, so the next run cannot start before that. */
    private val running = Mutex()

    /** True while the live view uses the bike, the restore after it included. */
    val active: Boolean get() = running.isLocked || job?.isActive == true

    /** Debug builds: made-up values, no bike needed. */
    @Volatile var demo = false

    /** Goes on with the run in progress, or starts one. */
    @Synchronized fun start(context: Context) {
        lateStop?.cancel()
        if (job?.isActive == true) return
        val app = context.applicationContext
        _state.value = State()
        lateinit var mine: Job
        mine = scope.launch(start = CoroutineStart.LAZY) {
            running.withLock {
                if (BuildConfig.DEBUG && demo) demoRun { show(mine, it) } else BikeBle.liveRide(app) { show(mine, it) }
            }
        }
        job = mine
        mine.start()
    }

    /** Values from a run that was stopped are dropped: they are not live any more. */
    @Synchronized private fun show(from: Job, s: State) {
        if (job !== from || !from.isActive) return
        _state.value = s
        _trace.value = _trace.value.plusPower(SystemClock.elapsedRealtime(), s.motion, TRACE_MS)
    }

    @Synchronized fun stop() {
        lateStop?.cancel()
        job?.cancel()
        _state.value = State()
    }

    /** The phone is being turned: the screen is back in a moment, and stops as usual if it is not. */
    @Synchronized fun stopSoon() {
        lateStop?.cancel()
        lateinit var mine: Job
        mine = scope.launch(start = CoroutineStart.LAZY) { delay(5_000); stopIfStill(mine) }
        lateStop = mine
        mine.start()
    }

    /** [start] may have cancelled the timer at the moment it ran out. */
    @Synchronized private fun stopIfStill(timer: Job) { if (lateStop === timer && timer.isActive) stop() }

    /** A minute and a half of rolling trail, repeated: climbs, shifts and a burst in Turbo. */
    private suspend fun demoRun(report: (State) -> Unit) {
        var i = 0
        val smooth = MotionSmoother()
        while (true) {
            val t = i / 5.0
            val hill = Math.sin(t / 9)
            val turbo = (t % 90) in 30.0..48.0
            val pedal = 0.5 + 0.5 * Math.sin(t * 7)
            val m = Motion(
                mode = if (turbo) 3 else 2,
                motorPower = ((if (turbo) 520 else 270) + 110 * hill + 60 * pedal).toInt(),
                riderPower = (135 + 55 * hill + 45 * pedal).toInt(),
                motorTorque = ((if (turbo) 62 else 34) + 10 * hill).toInt(), riderTorque = (21 + 9 * hill).toInt(),
                speedKmh = ((if (turbo) 33 else 25) - 7 * hill).toInt(), cadence = (78 - 6 * hill).toInt(),
                gear = ((if (turbo) 9 else 8) - 2 * hill).toInt(),
            )
            report(State(Link.ON, smooth.add((t * 1000).toLong(), m), (78 - t).toInt().coerceAtLeast(12)))
            i++
            delay(200)
        }
    }
}
