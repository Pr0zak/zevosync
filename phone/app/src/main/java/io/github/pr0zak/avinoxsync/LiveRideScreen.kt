package io.github.pr0zak.avinoxsync

import android.app.Activity
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay

/** Where the power graph's scale starts; it grows with the ride's peaks. */
private const val GRAPH_MIN_W = 300f
/** Cogs drawn in the gear strip. The bike does not send how many it has. */
private const val COGS = 12
/** A higher gear number is taken as "not known". */
private const val MAX_GEAR = 20

/**
 * The ride as it happens: speed and gear, the battery, a minute of rider and
 * motor power, then cadence and torque. Runs only while it is in front, with the screen kept on.
 */
@Composable
fun LiveRideScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val st by LiveRide.state.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        // Turning the phone rebuilds the screen; the connection stays up meanwhile.
        fun leave() { if ((context as? Activity)?.isChangingConfigurations == true) LiveRide.stopSoon() else LiveRide.stop() }
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) LiveRide.start(context)
            if (e == Lifecycle.Event.ON_PAUSE) leave()
        }
        lifecycle.addObserver(obs)
        view.keepScreenOn = true
        onDispose {
            lifecycle.removeObserver(obs)
            view.keepScreenOn = false
            leave()
        }
    }
    val trace by LiveRide.trace.collectAsState()
    val c = Avx.c
    val m = st.motion
    Column(Modifier.fillMaxSize().background(c.app).systemBarsPadding()) {
        Bar("Live ride", onBack = onBack) {
            val (word, color) = when (st.link) {
                LiveRide.Link.CONNECTING -> "Connecting" to c.ink2
                LiveRide.Link.ON -> (if (m != null) "Live" else "No live data") to (if (m != null) c.accent else c.warn)
                LiveRide.Link.OFF -> "Bike off" to c.warn
                LiveRide.Link.AWAY -> "Not nearby" to c.ink2
                LiveRide.Link.BUSY -> "Bike busy" to c.ink2
                LiveRide.Link.NO_BLUETOOTH -> "No Bluetooth" to c.warn
                LiveRide.Link.UNSUPPORTED -> "Not available" to c.warn
            }
            Chip(word, color, c.panel2, Modifier.padding(end = 12.dp))
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Everything fits without scrolling: hands stay on the bars. Only very low windows scroll.
            val wide = maxWidth > maxHeight
            val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val fits = st.link != LiveRide.Link.UNSUPPORTED && maxHeight >= (if (wide) 250.dp else 600.dp) * font
            val scroll = rememberScrollState()
            if (wide) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpeedAndGear(m, Modifier.weight(0.9f).fillMaxHeight().padding(bottom = 8.dp))
                    Column(
                        Modifier.weight(1f).then(if (fits) Modifier.fillMaxHeight() else Modifier.verticalScroll(scroll)).padding(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { Panels(st, trace, if (fits) Modifier.weight(1f) else Modifier.height(170.dp * font), compact = true) }
                }
            } else {
                Column(
                    Modifier.then(if (fits) Modifier.fillMaxSize() else Modifier.verticalScroll(scroll))
                        .padding(horizontal = 16.dp).padding(bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SpeedAndGear(m, Modifier.fillMaxWidth().then(if (fits) Modifier.weight(1.15f) else Modifier.height(240.dp * font)))
                    Panels(st, trace, if (fits) Modifier.weight(1f) else Modifier.height(190.dp * font), compact = false)
                }
            }
        }
    }
}

private fun show(v: Int?): String = v?.toString() ?: "—"

/** Glides to each new value, or jumps when the phone's "Remove animations" is on. */
@Composable
private fun glide(target: Float): Float {
    val still = rememberReduceMotion()
    val v by animateFloatAsState(target, if (still) snap() else tween(220, easing = LinearEasing), label = "glide")
    return v
}

/**
 * The speed, centered and the largest thing on the screen, with the gear as a small number at its
 * foot, the assist mode above and the gear as a cassette below.
 */
@Composable
private fun SpeedAndGear(m: Motion?, modifier: Modifier) {
    val c = Avx.c
    val gear = m?.gear?.takeIf { it in 1..MAX_GEAR }
    val shape = RoundedCornerShape(22.dp)
    BoxWithConstraints(
        modifier.clip(shape).background(c.panel).border(1.dp, c.line, shape).topo(c.topo, 3),
    ) {
        // As large as the card allows, with room for two digits and the gear beside them.
        val low = maxHeight < 240.dp
        val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
        // The bike sends whole km/h, so there is no decimal to show.
        val speed = m?.let { "%.0f".format(Units.speed(it.speedKmh.toDouble())) } ?: "—"
        val width = maxWidth * if (speed.length > 2) 0.42f else 0.64f
        val big = minOf(width, (maxHeight - 88.dp - 24.dp * font) / DIGIT_HEIGHT).coerceAtLeast(40.dp)
        Column(Modifier.fillMaxSize().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                if (m != null) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(AssistColors.of(m.mode)))
                    Spacer(Modifier.width(6.dp))
                    Text(AssistColors.name(m.mode), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                // Equal space on both sides keeps the speed in the middle; the gear hangs off its foot.
                Row(Modifier.height(IntrinsicSize.Min)) {
                    Spacer(Modifier.weight(1f))
                    Digits(speed, big, c.ink)
                    Column(Modifier.weight(1f).fillMaxHeight().padding(start = 10.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Text(Units.speedUnit, fontSize = 17.sp, lineHeight = 17.sp, color = c.ink2)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Lbl("Gear")
                            Digits(show(gear), big * 0.32f, if (gear == null) c.ink2 else c.gear)
                        }
                    }
                }
            }
            Cassette(gear, Modifier.fillMaxWidth().height(if (low) 24.dp else 32.dp))
        }
    }
}

/** Height of the number font's digits, as a part of the font size. */
private const val DIGIT_HEIGHT = 0.71f

/**
 * A number that takes only the height of its digits, without the font's space above and below, so
 * it can fill a card and line up with what is beside it. Sized in dp: the card sets the size.
 */
@Composable
private fun Digits(text: String, size: Dp, color: Color) {
    val sp = with(LocalDensity.current) { size.toSp() }
    Text(
        text, maxLines = 1, softWrap = false, color = color,
        style = AvxType.num(10, FontWeight.Bold).copy(fontSize = sp, lineHeight = sp),
        modifier = Modifier.layout { measurable, constraints ->
            val p = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
            val h = (size.toPx() * DIGIT_HEIGHT).toInt()
            layout(p.width, h) { p.place(0, h - p[FirstBaseline]) }
        },
    )
}

/** One bar per cog, tallest in the easiest gear, with the gear in use lit. */
@Composable
private fun Cassette(gear: Int?, modifier: Modifier) {
    val c = Avx.c
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        val n = maxOf(COGS, gear ?: 0)
        for (g in 1..n) {
            val lit = g == gear
            val tint by animateColorAsState(if (lit) c.gear else c.panel2, tween(180), label = "cog")
            Box(
                Modifier.weight(1f).fillMaxHeight(1f - 0.62f * (g - 1) / (n - 1))
                    .clip(RoundedCornerShape(4.dp)).background(tint)
                    .border(1.dp, if (lit) c.gear else c.line, RoundedCornerShape(4.dp)),
            )
        }
    }
}

@Composable
private fun Panels(st: LiveRide.State, trace: List<PowerPoint>, power: Modifier, compact: Boolean) {
    val c = Avx.c
    val m = st.motion
    if (st.link == LiveRide.Link.UNSUPPORTED) {
        Panel { Text("No live data from this bike.", fontSize = 14.sp, color = c.ink) }
    }
    BatteryBar(st.batteryPct, compact)
    PowerGraph(m, trace, power, compact)
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile("Cadence", show(m?.cadence), "rpm", Modifier.weight(1f))
        Tile("Rider torque", show(m?.riderTorque), "Nm", Modifier.weight(1f), c.you)
        Tile("Motor torque", show(m?.motorTorque), "Nm", Modifier.weight(1f), c.motor)
    }
    // Keeps its line while empty, so nothing moves when the values start.
    if (!compact) Text(if (st.link == LiveRide.Link.ON) "The bike's live data setting is on while this screen is open." else "", fontSize = 12.sp, color = c.mute,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

/** The battery as a large number and the ten cells from Home. */
@Composable
private fun BatteryBar(pct: Int?, compact: Boolean) {
    val c = Avx.c
    val level by animateColorAsState(batteryColor(pct, c), tween(400), label = "battery")
    Panel(padding = if (compact) 8.dp else 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.widthIn(min = if (compact) 72.dp else 116.dp).padding(end = 8.dp)) {
                Lbl("Battery")
                Num(show(pct), if (compact) 28 else 44, unit = "%".takeIf { pct != null }, color = if (pct == null) c.ink2 else level,
                    weight = FontWeight.Bold)
            }
            Cells(pct, level, charging = false, draining = pct != null, limit = null, Modifier.weight(1f),
                height = if (compact) 28.dp else 40.dp)
        }
    }
}

/** Rider and motor power now, over a graph of the last minute. */
@Composable
private fun PowerGraph(m: Motion?, trace: List<PowerPoint>, modifier: Modifier, compact: Boolean) {
    val c = Avx.c
    Panel(modifier, padding = if (compact) 10.dp else 14.dp) { Column(Modifier.fillMaxSize()) {
        Row {
            Column(Modifier.weight(1f)) {
                Lbl("Rider power")
                Num(show(m?.riderPower), if (compact) 28 else 36, unit = "W", color = if (m == null) c.ink2 else c.you, weight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f)) {
                Lbl("Motor power")
                Num(show(m?.motorPower), if (compact) 28 else 36, unit = "W", color = if (m == null) c.ink2 else c.motor, weight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
        val top = glide(maxOf(GRAPH_MIN_W, (trace.maxOfOrNull { maxOf(it.rider, it.motor) } ?: 0) * 1.1f))
        // The graph moves on by itself, so power from before a lost connection does not stand at "now".
        val now by produceState(SystemClock.elapsedRealtime()) { while (true) { value = SystemClock.elapsedRealtime(); delay(200) } }
        Canvas(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            for (k in 0..2) {
                val y = size.height * k / 2
                drawLine(c.line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
            if (trace.isEmpty()) return@Canvas
            val end = maxOf(now, trace.last().at)
            fun curve(color: Color, of: (PowerPoint) -> Int) {
                val x = { p: PowerPoint -> size.width * (1 - (end - p.at) / LiveRide.TRACE_MS.toFloat()) }
                val y = { p: PowerPoint -> size.height * (1 - of(p) / top) }
                val line = Path()
                val area = Path()
                var last: PowerPoint? = null
                for (p in trace) {
                    val before = last
                    if (before == null || p.at - before.at > 1_500) {
                        if (before != null) { area.lineTo(x(before), size.height); area.close() }
                        line.moveTo(x(p), y(p)); area.moveTo(x(p), size.height)
                    } else line.lineTo(x(p), y(p))
                    area.lineTo(x(p), y(p))
                    last = p
                }
                last?.let { area.lineTo(x(it), size.height); area.close() }
                drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), color.copy(alpha = 0.02f))))
                drawPath(line, color, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (m != null) last?.let {
                    drawCircle(color.copy(alpha = 0.25f), 7.dp.toPx(), Offset(minOf(x(it), size.width - 4.dp.toPx()), y(it)))
                    drawCircle(color, 3.5.dp.toPx(), Offset(minOf(x(it), size.width - 4.dp.toPx()), y(it)))
                }
            }
            curve(c.motor) { it.motor }
            curve(c.you) { it.rider }
        }
        if (!compact) Row(Modifier.padding(top = 4.dp)) {
            Text("1 min ago", style = AvxType.mono, fontSize = 11.sp, color = c.mute, modifier = Modifier.weight(1f))
            Text("now", style = AvxType.mono, fontSize = 11.sp, color = c.mute)
        }
    } }
}

@Composable
private fun Tile(label: String, value: String, unit: String, modifier: Modifier, color: Color = Avx.c.ink) {
    Panel(modifier, padding = 9.dp) {
        Lbl(label)
        Spacer(Modifier.height(3.dp))
        Num(value, 24, unit = unit, color = color)
    }
}
