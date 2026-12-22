package io.github.pr0zak.avinoxsync

import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView

/*
 * Life-like adjuster dials.
 *
 * Every click adjuster is counted OUT (counter-clockwise) from fully
 * closed (the clockwise stop). The dial is drawn the way the rider sees the
 * knob, so the knob turns counter-clockwise as the click count grows: 0
 * clicks sits at the clockwise end of a 270 degree sweep and the maximum at
 * the counter-clockwise end. The sweep is a readable stand-in for the real
 * travel, not the knob's true angle per click.
 *
 * The drawing is flat: each knob is one solid fill of the hardware colour with
 * a white pointer notch. The fixed scale has exactly one tick per click at the
 * same angle the pointer uses, so the pointer lands on its tick. The base disc
 * and idle ticks take the app theme colours; the hardware colours do not change.
 */

/**
 * Knob colours, after the real parts (Zuspen's docs/PARTS.md, "Dial colors"): the flat fill, the scale accent, the rim when it
 * has one, and the pointer. The accent keeps to blue for compression and red for rebound on every knob, so the two
 * are told apart on the makers' all-black dials too. The same in both themes.
 */
enum class DialHue(val fill: Color, val accent: Color, val edge: Color? = null, val mark: Color = Color.White) {
    Blue(Color(0xFF2F6FE0), Color(0xFF5B9BFF)),
    Red(Color(0xFFD6352F), Color(0xFFFF6B62)),
    /** A black compression dial; the grey rim keeps it visible on the dark theme. */
    Black(Color(0xFF2A2D33), Color(0xFF5B9BFF), Color(0xFF7D8590)),
    /** A black compression dial with a blue rim. */
    BlackBlue(Color(0xFF2A2D33), Color(0xFF5B9BFF), Color(0xFF2F6FE0)),
    /** The gold lever of a Marzocchi GRIP fork. */
    Gold(Color(0xFFD99A1C), Color(0xFF5B9BFF), Color(0xFF8A5F0A), Color(0xFF1B1E23)),
    /** A black rebound dial. */
    BlackRebound(Color(0xFF2A2D33), Color(0xFFFF6B62), Color(0xFF7D8590)),
    /** A black rebound knob with a red rim (RockShox shocks). */
    BlackRed(Color(0xFF2A2D33), Color(0xFFFF6B62), Color(0xFFD6352F)),
    /** A plain gray metal compression knob. */
    Gray(Color(0xFF9299A2), Color(0xFF5B9BFF), Color(0xFF525860), Color(0xFF1B1E23)),
    /** Bare metal with a blue rim (the HSC socket on earlier RockShox shocks). */
    Silver(Color(0xFFB4BBC3), Color(0xFF5B9BFF), Color(0xFF2F6FE0), Color(0xFF1B1E23)),
}

/** Which knob of a concentric pair is being edited. */
enum class DialFocus { Outer, Inner }

private val StillGlow: State<Float> = mutableStateOf(0f)

private const val SWEEP = 270f
private const val A0 = 135f
private val NumIdle = Color(0xFF8A909A)
/** Gap between the outer ring and the inner knob (hardware, both themes). */
private val RingGap = Color(0xFF121418)

/** Theme colours the dial needs, read in composition and passed to the draw code. */
private class DialTheme(val base: Color, val line: Color, val tick: Color, val ink: Color, val dark: Boolean) {
    /** The lit mark and number on the scale: darker on the light theme, where the dark theme's tints are too pale. */
    fun lit(hue: DialHue): Color = if (dark) hue.accent else if (hue.accent == DialHue.Red.accent) Color(0xFFB4231E) else Color(0xFF1F57BD)
}

@Composable
private fun dialTheme(): DialTheme { val c = Avx.c; return DialTheme(c.panel2, c.line, c.mute, c.ink, c.dark) }

/** Degrees clockwise from 12 o'clock for a click count. */
fun dialAngle(clicks: Int, max: Int): Float = A0 - clicks * (SWEEP / max)

private fun polar(c: Offset, r: Float, deg: Float): Offset {
    val a = Math.toRadians(deg.toDouble())
    return Offset(c.x + r * sin(a).toFloat(), c.y - r * cos(a).toFloat())
}

/** Angle of a touch point, degrees clockwise from 12 o'clock, in (-180, 180]. */
private fun touchAngle(c: Offset, p: Offset): Float =
    Math.toDegrees(atan2((p.x - c.x).toDouble(), (c.y - p.y).toDouble())).toFloat()

/**
 * A flat knob: one solid fill and a white pointer notch from radius [from] to
 * [to], rotated to the setting so the notch points at that click's tick.
 */
private fun DrawScope.knob(
    center: Offset, r: Float, deg: Float, hue: DialHue, from: Float, to: Float, alpha: Float,
    notchW: Float = r * 0.18f, fillAlpha: Float = alpha,
) {
    drawCircle(hue.fill, r, center, alpha = fillAlpha)
    hue.edge?.let { val w = (r * 0.06f).coerceAtLeast(1.5f); drawCircle(it, r - w / 2, center, alpha = fillAlpha, style = Stroke(w)) }
    rotate(deg, center) {
        val w = notchW.coerceAtLeast(2f)
        drawRoundRect(hue.mark, Offset(center.x - w / 2, center.y - to), Size(w, to - from), CornerRadius(w / 2), alpha = alpha)
    }
}

/** A hex socket of corner radius [r], turned to [deg]; [hue] tints its edge. */
private fun DrawScope.hexSocket(c: Offset, r: Float, deg: Float, hue: DialHue, alpha: Float) {
    val path = Path().apply {
        for (i in 0 until 6) polar(c, r, deg + i * 60f).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
        close()
    }
    drawPath(path, RingGap)
    drawPath(path, hue.accent, alpha = alpha * 0.8f, style = Stroke((r * 0.08f).coerceAtLeast(1.5f)))
}

private fun DrawScope.centeredText(tm: TextMeasurer, text: String, at: Offset, style: TextStyle, align: Int = 0) {
    val l = tm.measure(text, style)
    val x = when (align) { -1 -> at.x - l.size.width; 1 -> at.x; else -> at.x - l.size.width / 2f }
    drawText(l, topLeft = Offset(x, at.y - l.size.height / 2f))
}

/** The fixed scale: one tick per click, 0..max, at the angle the pointer uses. */
private fun DrawScope.bezel(
    tm: TextMeasurer, t: DialTheme, c: Offset, r: Float, max: Int, value: Int, profile: Int?, accent: Color, every: Int, numbers: Boolean,
    numColor: Color = NumIdle, alpha: Float = 1f,
) {
    val u = size.minDimension / 250f
    for (i in 0..max) {
        val a = dialAngle(i, max)
        val on = i == value
        drawLine(
            if (on) accent else t.tick, polar(c, r, a), polar(c, r + (if (on) 10f else 5f) * u.coerceAtLeast(0.6f), a),
            strokeWidth = (if (on) 3f else 1.5f) * u.coerceAtLeast(0.8f) * density / 2.6f, cap = StrokeCap.Round, alpha = alpha,
        )
        if (numbers && (i % every == 0 || i == max)) {
            centeredText(
                tm, "$i", polar(c, r + 19f * u, a),
                TextStyle(fontSize = (if (on) minOf(13.sp.toPx(), size.minDimension * 0.058f) else minOf(11.sp.toPx(), size.minDimension * 0.05f)).toSp(), fontFamily = if (on) NumFont else MonoFont, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = (if (on) accent else numColor).let { it.copy(alpha = it.alpha * alpha) }),
            )
        }
    }
    if (profile != null && profile != value) {
        // Dashed ring around the profile's tick, in the theme ink so it shows on light and dark.
        drawCircle(
            t.ink, radius = 4.5f * u.coerceAtLeast(0.7f) * density / 2.6f * 1.4f, center = polar(c, r + 3f * u, dialAngle(profile, max)),
            style = Stroke(width = 1.6f * density / 2.6f * 1.6f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))), alpha = alpha,
        )
    }
}

/**
 * The inner knob's scale, printed on the ring face just outside the inner
 * knob: one tick per click, static (it does not turn with the ring), white so
 * it reads on the blue or red ring.
 */
private fun DrawScope.innerScale(c: Offset, r: Float, len: Float, max: Int, value: Int, profile: Int?, alpha: Float) {
    val sw = (size.minDimension / 250f).coerceAtLeast(0.8f) * density / 2.6f
    for (i in 0..max) {
        val a = dialAngle(i, max)
        val on = i == value
        drawLine(
            Color.White, polar(c, r, a), polar(c, r + if (on) len * 1.7f else len, a),
            strokeWidth = (if (on) 2.4f else 1.2f) * sw, cap = StrokeCap.Round, alpha = (if (on) 1f else 0.7f) * alpha,
        )
    }
    if (profile != null && profile != value) {
        drawCircle(
            Color.White, radius = len * 0.75f, center = polar(c, r + len * 0.6f, dialAngle(profile, max)),
            style = Stroke(width = 1.4f * sw * 1.6f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f))), alpha = alpha,
        )
    }
}

private fun DrawScope.baseDisc(t: DialTheme, c: Offset, r: Float) {
    drawCircle(t.base, r, c)
    drawCircle(t.line, r, c, style = Stroke(1f * density / 1.5f))
}

/** Curved arrows: counter-clockwise (clicks out) on the left, clockwise (clicks in) on the right. */
private fun DrawScope.turnArrows(tm: TextMeasurer, c: Offset, r: Float, outWord: String, inWord: String, col: Color = Color(0xFF9AA1AB)) {
    val sw = 2f * density / 1.5f
    fun arc(from: Float, to: Float) {
        val left = minOf(from, to)
        drawArc(col, startAngle = left - 90f, sweepAngle = abs(to - from), useCenter = false,
            topLeft = Offset(c.x - r, c.y - r), size = Size(2 * r, 2 * r), style = Stroke(sw, cap = StrokeCap.Round))
        val p = polar(c, r, to)
        val a = Math.toRadians(to.toDouble())
        var dir = Offset(cos(a).toFloat(), sin(a).toFloat()) // clockwise tangent
        if (to < from) dir = Offset(-dir.x, -dir.y)
        val n = Offset(-dir.y, dir.x)
        val h = 7f * density / 1.5f
        val path = Path().apply {
            moveTo(p.x + dir.x * h, p.y + dir.y * h)
            lineTo(p.x + n.x * h * 0.6f, p.y + n.y * h * 0.6f)
            lineTo(p.x - n.x * h * 0.6f, p.y - n.y * h * 0.6f)
            close()
        }
        drawPath(path, col)
    }
    arc(-20f, -60f)
    arc(20f, 60f)
    val full = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = MonoFont, color = col)
    // Smaller when the words would run past the side of a small dial (a narrow phone, large text).
    val room = size.width / 2f + 2f * density - (polar(c, r + 12f * density / 1.5f, 42f).x - c.x)
    val widest = maxOf(tm.measure("↺ $outWord", full).size.width, tm.measure("$inWord ↻", full).size.width)
    val st = if (widest > room && room > 0f) full.copy(fontSize = full.fontSize * (room / widest)) else full
    centeredText(tm, "↺ $outWord", polar(c, r + 12f * density / 1.5f, -42f), st, align = -1)
    centeredText(tm, "$inWord ↻", polar(c, r + 12f * density / 1.5f, 42f), st, align = 1)
}

/**
 * Turns a drag around the dial centre into click changes, like turning the
 * real knob: clockwise drag = clicks in, counter-clockwise = clicks out.
 */
private fun Modifier.turnable(enabled: Boolean, key: Any, max: Int, value: () -> Int, onChange: (Int) -> Unit): Modifier =
    if (!enabled) this else this.semantics {
        // TalkBack: the dial is a slider of clicks out from fully closed.
        stateDescription = "${value()} of $max clicks out"
        progressBarRangeInfo = ProgressBarRangeInfo(value().toFloat(), 0f..max.toFloat(), steps = (max - 1).coerceAtLeast(0))
        setProgress { target ->
            val v = target.roundToInt().coerceIn(0, max)
            if (v != value()) { onChange(v); true } else false
        }
    }.pointerInput(key, max) {
        val step = SWEEP / max
        awaitEachGesture {
            val down = awaitFirstDown()
            val c = Offset(size.width / 2f, size.height / 2f)
            if ((down.position - c).getDistance() < size.width * 0.12f) return@awaitEachGesture
            val start = value()
            var last = touchAngle(c, down.position)
            var acc = 0f
            down.consume()
            while (true) {
                val ev = awaitPointerEvent()
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) break
                val now = touchAngle(c, ch.position)
                var d = now - last
                if (d > 180f) d -= 360f
                if (d < -180f) d += 360f
                acc += d
                last = now
                val v = (start - (acc / step).roundToInt()).coerceIn(0, max)
                if (v != value()) onChange(v)
                ch.consume()
            }
        }
    }

/**
 * Feedback for a dial being edited: a slow glow pulse (0..1) on the part in focus, and on
 * each click a click sound, a clock-tick vibration and a short brighter flash (0..1). The
 * first value shown makes no sound. Returns (pulse, flash) to be read while drawing, so the
 * glow redraws the dial without composing it again.
 */
@Composable
private fun clickFeedback(value: Int, enabled: Boolean): Pair<State<Float>, State<Float>> {
    if (!enabled) return StillGlow to StillGlow
    val view = LocalView.current
    val audio = remember { view.context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager }
    val pulse = rememberInfiniteTransition(label = "glow").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "pulse",
    )
    val flash = remember { Animatable(0f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(value) {
        if (first) { first = false; return@LaunchedEffect }
        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        audio.playSoundEffect(android.media.AudioManager.FX_KEY_CLICK, 0.6f)
        flash.snapTo(1f)
        flash.animateTo(0f, tween(320))
    }
    return pulse to flash.asState()
}

/** A glowing ring at radius [r] around the part being edited. */
private fun DrawScope.focusGlow(c: Offset, r: Float, color: Color, pulse: Float, flash: Float, width: Float) {
    // A soft ring in the part's own colour that breathes: faint at rest, bright at the top
    // of each pulse, and brighter still for a moment on each click.
    val a = (0.12f + 0.62f * pulse + 0.5f * flash).coerceAtMost(1f)
    drawCircle(color.copy(alpha = a * 0.35f), r, c, style = Stroke(width * (2.2f + 1.8f * pulse + 1.5f * flash)))
    drawCircle(color.copy(alpha = a), r, c, style = Stroke(width))
}

/** One knob on its scale (shock LSC / LSR). */
@Composable
fun AdjusterDial(
    value: Int,
    max: Int,
    hue: DialHue,
    modifier: Modifier = Modifier,
    profile: Int? = null,
    numbers: Boolean = true,
    every: Int = 2,
    /** A hex socket instead of a knob. */
    hex: Boolean = false,
    arrows: Pair<String, String>? = null,
    /** Scale numbers and turn arrows; defaults suit the dark theme. */
    labelColor: Color = NumIdle,
    onValueChange: ((Int) -> Unit)? = null,
) {
    val tm = rememberTextMeasurer(cacheSize = 32)
    val t = dialTheme()
    val cur by rememberUpdatedState(value)
    val cb by rememberUpdatedState(onValueChange)
    val (pulse, flash) = clickFeedback(value, onValueChange != null)
    Canvas(
        modifier.turnable(onValueChange != null, "single", max, { cur }) { cb?.invoke(it) },
    ) {
        val d = size.minDimension
        val s = if (arrows != null) d * 0.74f else d
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = s * 0.27f
        baseDisc(t, c, r + s * 0.025f)
        bezel(tm, t, c, r + s * 0.035f, max, value, profile, t.lit(hue), every, numbers, labelColor)
        knob(c, r, dialAngle(value, max), hue, r * if (hex) 0.62f else 0.28f, r * 0.9f, 1f)
        if (hex) hexSocket(c, r * 0.5f, dialAngle(value, max), hue, 1f)
        if (onValueChange != null) focusGlow(c, r + s * 0.012f, hue.accent, pulse.value, flash.value, s * 0.012f)
        if (arrows != null) turnArrows(tm, c, s * 0.5f + d * 0.03f, arrows.first, arrows.second, labelColor)
    }
}

/** A concentric pair: outer = high speed, inner = low speed; each a knob or a hex socket. */
@Composable
fun ConcentricDial(
    outer: Int,
    outerMax: Int,
    inner: Int,
    innerMax: Int,
    hue: DialHue,
    modifier: Modifier = Modifier,
    outerProfile: Int? = null,
    innerProfile: Int? = null,
    innerHue: DialHue = hue,
    focus: DialFocus? = null,
    /** Turned with a hex key: drawn as a socket. */
    outerHex: Boolean = false,
    innerHex: Boolean = false,
    numbers: Boolean = true,
    arrows: Pair<String, String>? = null,
    /** Scale numbers and turn arrows; defaults suit the dark theme. */
    labelColor: Color = NumIdle,
    onValueChange: ((Int) -> Unit)? = null,
) {
    val tm = rememberTextMeasurer(cacheSize = 32)
    val t = dialTheme()
    val curOuter by rememberUpdatedState(outer)
    val curInner by rememberUpdatedState(inner)
    val cb by rememberUpdatedState(onValueChange)
    val editMax = if (focus == DialFocus.Inner) innerMax else outerMax
    val editing = onValueChange != null && focus != null
    val (pulse, flash) = clickFeedback(if (focus == DialFocus.Inner) inner else outer, editing)
    Canvas(
        modifier.turnable(onValueChange != null && focus != null, focus ?: "none", editMax, {
            if (focus == DialFocus.Inner) curInner else curOuter
        }) { cb?.invoke(it) },
    ) {
        val d = size.minDimension
        val s = if (arrows != null) d * 0.74f else d
        val c = Offset(size.width / 2f, size.height / 2f)
        val bigR = s * 0.30f
        val smallR = s * 0.16f
        // A hex recess reaches further out at its corners than the round gap does.
        val hole = if (outerHex) smallR * 1.17f else smallR + s * 0.01f
        val len = s * 0.03f
        val dimO = if (focus == DialFocus.Inner) 0.45f else 1f
        val dimI = if (focus == DialFocus.Outer) 0.45f else 1f
        // Both scales always show: the outer ring's outside the ring, the inner
        // knob's on the ring face. The ring is only lightly dimmed while the
        // inner knob is edited so the inner scale on it stays readable.
        baseDisc(t, c, bigR + s * 0.025f)
        // The numbered scale belongs to the adjuster being edited: the inner
        // knob's clicks while it has focus, otherwise the outer ring's.
        if (focus == DialFocus.Inner) bezel(tm, t, c, bigR + s * 0.035f, innerMax, inner, innerProfile, t.lit(innerHue), 4, numbers, labelColor, 1f)
        else bezel(tm, t, c, bigR + s * 0.035f, outerMax, outer, outerProfile, t.lit(hue), if (outerMax <= 8) 1 else 2, numbers, labelColor, dimO)
        knob(c, bigR, dialAngle(outer, outerMax), hue, hole + len * 1.7f + s * 0.015f, bigR - s * 0.012f, dimO,
            notchW = s * 0.026f, fillAlpha = if (focus == DialFocus.Inner) 0.75f else 1f)
        innerScale(c, hole + s * 0.006f, len, innerMax, inner, innerProfile, dimI)
        if (outerHex) hexSocket(c, hole, dialAngle(outer, outerMax), hue, dimO) else drawCircle(RingGap, hole, c)
        knob(c, smallR, dialAngle(inner, innerMax), innerHue, if (innerHex) smallR * 0.62f else smallR * 0.28f, smallR * 0.9f, dimI)
        if (innerHex) hexSocket(c, smallR * 0.52f, dialAngle(inner, innerMax), innerHue, dimI)
        // The part being edited glows: the outer ring's rim, or a ring round the inner knob.
        if (editing) {
            if (focus == DialFocus.Inner) focusGlow(c, smallR + s * 0.012f, innerHue.accent, pulse.value, flash.value, s * 0.012f)
            else focusGlow(c, bigR + s * 0.004f, hue.accent, pulse.value, flash.value, s * 0.012f)
        }
        if (arrows != null) turnArrows(tm, c, s * 0.5f + d * 0.03f, arrows.first, arrows.second, labelColor)
    }
}

/** A lever that turns around a cap, pointing at [angle] (degrees clockwise from 12 o'clock); [angles] are its positions. */
@Composable
fun LeverCap(angle: Float, angles: List<Float>, modifier: Modifier = Modifier, hue: DialHue = DialHue.Black) {
    val fill = hue.fill
    val rim = hue.edge ?: fill
    val t = dialTheme()
    val turned by androidx.compose.animation.core.animateFloatAsState(angle, tween(220), label = "lever")
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.27f
        baseDisc(t, c, r * 1.12f)
        for (a in angles) drawLine(t.tick, polar(c, r * 1.66f, a), polar(c, r * 1.8f, a), strokeWidth = r * 0.07f, cap = StrokeCap.Round)
        drawCircle(fill, r, c)
        if (hue != DialHue.Black) drawCircle(rim, r, c, style = Stroke(r * 0.07f))
        // The arm: a lighter edge, so it shows on the dark panel as well as the light one.
        drawLine(rim, c, polar(c, r * 1.36f, turned), strokeWidth = r * 0.62f, cap = StrokeCap.Round)
        drawLine(fill, c, polar(c, r * 1.36f, turned), strokeWidth = r * 0.5f, cap = StrokeCap.Round)
        drawLine(hue.mark, polar(c, r * 0.55f, turned), polar(c, r * 1.4f, turned), strokeWidth = r * 0.12f, cap = StrokeCap.Round)
        drawCircle(RingGap, r * 0.2f, c)
    }
}

/** The cap over the air valve, in the part's colour, with the cross-shaped grip the makers use. */
@Composable
fun AirCap(hue: DialHue, modifier: Modifier = Modifier) {
    val t = dialTheme()
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.33f
        baseDisc(t, c, r * 1.18f)
        drawCircle(hue.fill, r, c)
        hue.edge?.let { drawCircle(it, r * 0.97f, c, style = Stroke(r * 0.06f)) }
        // Solid colours, so the arms do not show through each other where they cross.
        val groove = lerp(hue.fill, Color.Black, 0.35f)
        val grip = lerp(hue.fill, Color.White, 0.16f)
        for ((color, w) in listOf(groove to 0.5f, grip to 0.36f)) for (i in 0 until 4)
            drawLine(color, c, polar(c, r * 0.66f, 45f + i * 90f), strokeWidth = r * w, cap = StrokeCap.Round)
    }
}
