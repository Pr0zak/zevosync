package io.github.pr0zak.avinoxsync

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Where the power graph's scale starts; it grows with the ride's peaks. */
private const val GRAPH_MIN_W = 300f
private const val GRAPH_MS = 60_000L
/** Cogs drawn in the gear strip. The bike does not send how many it has. */
private const val COGS = 12

private class Point(val at: Long, val rider: Int, val motor: Int)

/**
 * The ride as it happens: a speed dial in the assist mode's color, the gear, a minute of rider and
 * motor power, then cadence, torque and battery. Runs only while it is in front, with the screen kept on.
 */
@Composable
fun LiveRideScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val st by LiveRide.state.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) LiveRide.start(context)
            if (e == Lifecycle.Event.ON_PAUSE) LiveRide.stop()
        }
        lifecycle.addObserver(obs)
        view.keepScreenOn = true
        onDispose {
            lifecycle.removeObserver(obs)
            view.keepScreenOn = false
            LiveRide.stop()
        }
    }
    // The last minute of power. A gap in the messages stays a gap in the graph.
    val trace = remember { mutableStateListOf<Point>() }
    LaunchedEffect(Unit) {
        LiveRide.state.collect { s ->
            val now = System.currentTimeMillis()
            s.motion?.let { trace.add(Point(now, it.riderPower, it.motorPower)) }
            while (trace.isNotEmpty() && now - trace.first().at > GRAPH_MS) trace.removeAt(0)
        }
    }
    val c = Avx.c
    val m = st.motion
    Column(Modifier.fillMaxSize().background(c.app).systemBarsPadding()) {
        Bar("Live ride", onBack = onBack) {
            val (word, color) = when (st.link) {
                LiveRide.Link.CONNECTING -> "Connecting" to c.ink2
                LiveRide.Link.ON -> (if (m != null) "Live" else "No live data") to (if (m != null) c.accent else c.warn)
                LiveRide.Link.OFF -> "Bike off" to c.warn
                LiveRide.Link.AWAY -> "Not nearby" to c.ink2
                LiveRide.Link.BUSY -> "Syncing" to c.ink2
                LiveRide.Link.UNSUPPORTED -> "Not available" to c.warn
            }
            Chip(word, color, c.panel2, Modifier.padding(end = 12.dp))
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Everything fits without scrolling: hands stay on the bars. Only very low windows scroll.
            val wide = maxWidth > maxHeight
            val fits = maxHeight >= if (wide) 250.dp else 600.dp
            val scroll = rememberScrollState()
            if (wide) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpeedDial(m, Modifier.weight(0.8f).fillMaxHeight().padding(bottom = 8.dp))
                    Column(
                        Modifier.weight(1f).then(if (fits) Modifier.fillMaxHeight() else Modifier.verticalScroll(scroll)).padding(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { Panels(st, trace, if (fits) Modifier.weight(1f) else Modifier.height(170.dp), compact = true) }
                }
            } else {
                Column(
                    Modifier.then(if (fits) Modifier.fillMaxSize() else Modifier.verticalScroll(scroll))
                        .padding(horizontal = 16.dp).padding(bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SpeedDial(m, Modifier.fillMaxWidth().then(if (fits) Modifier.weight(1.5f) else Modifier.height(280.dp)))
                    Panels(st, trace, if (fits) Modifier.weight(1f) else Modifier.height(190.dp), compact = false)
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

/** A 260-degree dial with the speed in the middle and the assist mode under it. */
@Composable
private fun SpeedDial(m: Motion?, modifier: Modifier) {
    val c = Avx.c
    val full = if (Units.metric) 60 else 40
    val speed = m?.let { Units.speed(it.speedKmh.toDouble()).toFloat() }
    val frac = glide(((speed ?: 0f) / full).coerceIn(0f, 1f))
    val mode by animateColorAsState(if (m == null) c.mute else AssistColors.of(m.mode), tween(400), label = "mode")
    val measurer = rememberTextMeasurer()
    val tickText = AvxType.mono.copy(color = c.mute, fontSize = 12.sp)
    Box(
        modifier.clip(RoundedCornerShape(22.dp)).background(c.panel)
            .border(1.dp, c.line, RoundedCornerShape(22.dp)).topo(c.topo, 5)
            .semantics(mergeDescendants = true) {},
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val start = 140f
            val sweep = 260f
            val band = 16.dp.toPx()
            // The dial is open at the bottom, so its middle sits a little low.
            val r = minOf(size.width / 2, size.height / 1.82f) - band
            val mid = Offset(size.width / 2, band * 1.1f + r)
            val box = Offset(mid.x - r, mid.y - r)
            val round = Stroke(band, cap = StrokeCap.Round)
            drawArc(c.panel2, start, sweep, false, box, Size(r * 2, r * 2), style = round)
            if (frac > 0.002f) {
                // A soft glow under the lit part.
                for (k in 3 downTo 1) {
                    drawArc(mode.copy(alpha = 0.07f), start, sweep * frac, false, box, Size(r * 2, r * 2),
                        style = Stroke(band + k * 7.dp.toPx(), cap = StrokeCap.Round))
                }
                drawArc(mode, start, sweep * frac, false, box, Size(r * 2, r * 2), style = round)
            }
            for (i in 0..full step 5) {
                val a = Math.toRadians((start + sweep * i / full).toDouble())
                val dir = Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
                val major = i % 10 == 0
                val outer = r - band * 0.95f
                drawLine(if (major) c.ink2 else c.line, mid + dir * outer,
                    mid + dir * (outer - (if (major) 9 else 5).dp.toPx()), strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round)
                if (major) {
                    val t = measurer.measure("$i", tickText)
                    val at = mid + dir * (outer - 21.dp.toPx())
                    drawText(t, topLeft = Offset(at.x - t.size.width / 2, at.y - t.size.height / 2))
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 34.dp)) {
            // The bike sends whole km/h, so there is no decimal to show.
            Text(speed?.let { "%.0f".format(it) } ?: "—", style = AvxType.num(104, FontWeight.Bold), color = c.ink, maxLines = 1)
            Text(Units.speedUnit, fontSize = 16.sp, color = c.ink2)
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(mode.copy(alpha = 0.18f))
                    .border(1.dp, mode.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 18.dp, vertical = 6.dp),
            ) {
                Text(if (m == null) "—" else AssistColors.name(m.mode), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
            }
        }
    }
}

@Composable
private fun Panels(st: LiveRide.State, trace: List<Point>, power: Modifier, compact: Boolean) {
    val c = Avx.c
    val m = st.motion
    if (st.link == LiveRide.Link.UNSUPPORTED) {
        Panel { Text("This bike did not turn on live ride data.", fontSize = 14.sp, color = c.ink) }
    }
    GearStrip(m?.gear?.takeIf { it > 0 }, compact)
    PowerGraph(m, trace, power, compact)
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile("Cadence", show(m?.cadence), "rpm", Modifier.weight(1f))
        Tile("Rider", show(m?.riderTorque), "Nm", Modifier.weight(1f), c.you)
        Tile("Motor", show(m?.motorTorque), "Nm", Modifier.weight(1f), c.motor)
        Tile("Battery", show(st.batteryPct), "%", Modifier.weight(1f))
    }
    if (!compact) Text("The bike's live data setting is on while this screen is open.", fontSize = 12.sp, color = c.mute,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

/** The gear as a number and as a cassette: one bar per cog, tallest in the easiest gear. */
@Composable
private fun GearStrip(gear: Int?, compact: Boolean) {
    val c = Avx.c
    Panel(padding = if (compact) 8.dp else 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Lbl("Gear", Modifier.width(38.dp))
            Text(show(gear), style = AvxType.num(if (compact) 40 else 56, FontWeight.Bold), color = if (gear == null) c.ink2 else c.gear,
                maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.width(if (compact) 62.dp else 84.dp))
            Row(
                Modifier.weight(1f).height(if (compact) 38.dp else 56.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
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
    }
}

/** Rider and motor power now, over a graph of the last minute. */
@Composable
private fun PowerGraph(m: Motion?, trace: List<Point>, modifier: Modifier, compact: Boolean) {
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
        Canvas(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            for (k in 0..2) {
                val y = size.height * k / 2
                drawLine(c.line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
            val end = trace.lastOrNull()?.at ?: return@Canvas
            fun curve(color: Color, of: (Point) -> Int) {
                val x = { p: Point -> size.width * (1 - (end - p.at) / GRAPH_MS.toFloat()) }
                val y = { p: Point -> size.height * (1 - of(p) / top) }
                val line = Path()
                val area = Path()
                var last: Point? = null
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
                last?.let {
                    drawCircle(color.copy(alpha = 0.25f), 7.dp.toPx(), Offset(size.width - 4.dp.toPx(), y(it)))
                    drawCircle(color, 3.5.dp.toPx(), Offset(size.width - 4.dp.toPx(), y(it)))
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
