package io.github.pr0zak.avinoxsync

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pr0zak.avinoxsync.suspension.Adj
import io.github.pr0zak.avinoxsync.suspension.Drawing
import io.github.pr0zak.avinoxsync.suspension.Part

/*
 * Where a dial sits on the fork or shock: a small drawing of the part with that dial lit and
 * the rest dimmed, shown inside an open dial.
 *
 * The drawings are the app's own, simplified from the makers' manuals and photos, with no maker's
 * logo. Each is drawn in a space 300 wide and 556 high and scaled to fit. The fork is seen
 * from the saddle, so its right leg is on the right.
 */

private const val DRAW_W = 300f
private const val DRAW_H = 556f

private val DialBlue = Color(0xFF2F6FE0)
private val DialRed = Color(0xFFD6352F)
private val DialRedEdge = Color(0xFF7E1512)
private val ValveMetal = Color(0xFFB9C0C9)
private val Rubber = Color(0xFF14161B)

/** The metal and body greys, one set per theme, and the colour of the ring round the lit dial. */
private class PartInk(
    val body: Color, val body2: Color, val edge: Color, val metal: Color, val shine: Color, val cap: Color, val capEdge: Color, val hole: Color,
    val compression: Color, val rebound: Color,
)

private val DarkInk = PartInk(
    body = Color(0xFF515A68), body2 = Color(0xFF414956), edge = Color(0xFF8590A0), metal = Color(0xFF8E97A3), shine = Color(0xFFB9C0C9),
    cap = Color(0xFF15181C), capEdge = Color(0xFF6B7482), hole = Color(0xFF171A1F), compression = Color(0xFF5B9BFF), rebound = Color(0xFFFF6B62),
)
private val LightInk = PartInk(
    body = Color(0xFF59616C), body2 = Color(0xFF454C56), edge = Color(0xFF2F353D), metal = Color(0xFFB4BBC3), shine = Color(0xFFDDE1E5),
    cap = Color(0xFF22262C), capEdge = Color(0xFF22262C), hole = Color(0xFFFFFFFF), compression = Color(0xFF1F57BD), rebound = Color(0xFFB4231E),
)

/**
 * The drawing of [part] with [adj] lit, or with every dial shown alike when it is null. Nothing when the
 * catalog names no drawing for the part.
 */
@Composable
fun DialLocator(part: Part, adj: Adj?, modifier: Modifier = Modifier) {
    val drawing = part.drawing ?: return
    val c = Avx.c
    val ink = if (c.dark) DarkInk else LightInk
    // Decoration for TalkBack: the text above it already says where the dial is.
    Column(
        modifier.clearAndSetSemantics {}.clip(RoundedCornerShape(14.dp)).background(c.panel2).border(1.dp, c.line, RoundedCornerShape(14.dp)).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(DRAW_W / DRAW_H)) {
            val k = size.width / DRAW_W
            withTransform({ scale(k, k, Offset.Zero) }) {
                val pen = Pen(this, ink, reboundLit = adj?.rebound, lit = adj?.a?.id)
                fun hue(id: String) = part.adjuster(id)?.let { Adj(part.fork, it).hue }
                fun hue(rebound: Boolean) = part.adjusters.map { Adj(part.fork, it) }.firstOrNull { it.rebound == rebound }?.hue
                val lever = part.lever != null
                val compression = part.adjusters.any { it.id == "lsc" || it.id == "hsc" }
                when (drawing) {
                    Drawing.Fork -> pen.fork(compression, hue(false) ?: DialHue.Black, hue(true) ?: DialHue.Red, hueOf(part.airHue), hueOf(part.lever?.hue ?: "black"))
                    Drawing.DualCrown -> pen.dualCrown(hue("hsc"), hue("lsc") ?: DialHue.Black, hue(true) ?: DialHue.Red, hueOf(part.airHue))
                    // The Bomber Air has the Float X's shape, with a gray dial where that has a knob and a lever.
                    Drawing.FloatX -> pen.floatX(compression, lever, part.lever?.hue?.takeIf { it != "black" }?.let { hueOf(it) })
                    Drawing.FloatX2 -> pen.floatX2()
                    Drawing.Float -> pen.float(lever)
                    Drawing.SuperDeluxe -> pen.superDeluxe(ring = true, hue("hsc"), hue("lsc"), lscByLever = false, lever, hue(true) ?: DialHue.BlackRebound)
                    // Without an HSC dial, the LSC dial of the newer shocks is behind the lever.
                    Drawing.SuperDeluxe2027 -> pen.superDeluxe(ring = false, hue("hsc"), hue("lsc"), lscByLever = hue("hsc") == null, lever, hue(true) ?: DialHue.BlackRed)
                    Drawing.Vivid -> pen.vivid(hue("hsc"), hue("lsc"), lscByLever = hue("hsc") == null, lever, hue(true) ?: DialHue.BlackRed)
                    Drawing.Deluxe -> pen.deluxe(lever, hue(true) ?: DialHue.BlackRed)
                }
            }
        }
        val view = when (drawing) {
            Drawing.Fork, Drawing.DualCrown -> "From the saddle"
            Drawing.SuperDeluxe, Drawing.SuperDeluxe2027, Drawing.Vivid -> "From the reservoir side"
            else -> null
        }
        if (view != null) Text(view, fontSize = 10.5.sp, lineHeight = 13.sp, color = c.ink2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 7.dp))
    }
}

/** Outlines already parsed, by their path data; only touched while drawing, on the main thread. */
private val PATHS = HashMap<String, Path>()

/** Shape helpers in the drawing's own space. [reboundLit]: the rebound dial is the lit one, or the compression dial, or (null) neither. [lit] is that dial's id. */
private class Pen(val s: DrawScope, val ink: PartInk, val reboundLit: Boolean?, val lit: String? = null) {
    /** Opacity of the shapes drawn next: the body is a little dim, the dials not in use more so. */
    private var alpha = 1f

    private fun body(draw: () -> Unit) { alpha = 0.85f; draw() }
    private fun compression(draw: () -> Unit) { alpha = if (reboundLit == true) 0.45f else 1f; draw() }
    private fun rebound(draw: () -> Unit) { alpha = if (reboundLit == false) 0.45f else 1f; draw() }
    /** One dial by its id, for shocks whose compression dials are apart. */
    private fun dial(id: String, draw: () -> Unit) { alpha = if (lit == null || lit == id) 1f else 0.45f; draw() }
    /** The body where its shapes overlap, so none shows through another. */
    private fun solid(draw: () -> Unit) { alpha = 1f; draw() }
    private fun other(draw: () -> Unit) { alpha = if (reboundLit == null) 1f else 0.45f; draw() }

    private fun rect(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Color, edge: Color? = null, edgeW: Float = 1.5f) {
        s.drawRoundRect(fill, Offset(x, y), Size(w, h), CornerRadius(r), alpha = alpha)
        if (edge != null) s.drawRoundRect(edge, Offset(x, y), Size(w, h), CornerRadius(r), alpha = alpha, style = Stroke(edgeW))
    }

    private fun circle(x: Float, y: Float, r: Float, fill: Color, edge: Color? = null) {
        s.drawCircle(fill, r, Offset(x, y), alpha = alpha)
        if (edge != null) s.drawCircle(edge, r, Offset(x, y), alpha = alpha, style = Stroke(1.5f))
    }

    /** A filled outline from SVG path data. */
    private fun shape(d: String, fill: Color) {
        val p = path(d)
        s.drawPath(p, fill, alpha = alpha)
        s.drawPath(p, ink.edge, alpha = alpha, style = Stroke(1.5f, join = StrokeJoin.Round))
    }

    private fun stroke(d: String, color: Color, w: Float) =
        s.drawPath(path(d), color, alpha = alpha, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))

    private fun path(d: String): Path = PATHS.getOrPut(d) { PathParser().parsePathString(d).toPath() }

    /** The ridges of a knob seen from the side; [down] for a knob whose axis lies across the drawing. */
    private fun ridges(x: Float, y: Float, w: Float, h: Float, n: Int, down: Boolean = false) {
        for (i in 0 until n) {
            val t = (i + 0.5f) / n
            val a = if (down) Offset(x + 2, y + h * t) else Offset(x + w * t, y + 2)
            val b = if (down) Offset(x + w - 2, y + h * t) else Offset(x + w * t, y + h - 2)
            s.drawLine(Color.White, a, b, strokeWidth = 1.4f, alpha = alpha * 0.35f)
        }
    }

    /** A bright strip along a tube. */
    private fun gloss(x: Float, y: Float, w: Float, h: Float) = rect(x, y, w, h, w / 2, Color.White.copy(alpha = 0.10f))

    private fun tube(cx: Float, y: Float, w: Float, h: Float) {
        rect(cx - w / 2, y, w, h, 2f, ink.metal, ink.edge)
        rect(cx - w * 0.3f, y + 6, w * 0.2f, h - 12, 3f, ink.shine)
    }

    /** The rings round the lit dial. */
    private fun halo(cx: Float, cy: Float, rx: Float, ry: Float) {
        val col = if (reboundLit ?: return) ink.rebound else ink.compression
        for ((k, a, w) in listOf(Triple(0f, 1f, 5f), Triple(8f, 0.4f, 7f), Triple(17f, 0.16f, 9f))) {
            s.drawOval(col, Offset(cx - rx - k, cy - ry - k), Size(2 * (rx + k), 2 * (ry + k)), alpha = a, style = Stroke(w))
        }
    }

    /** [outer]: the HSC ring; the LSC knob in it is black on every fork so far. [cap]: over the air valve. */
    fun fork(dials: Boolean, outer: DialHue, rebound: DialHue, cap: DialHue, lever: DialHue) {
        val arm = if (lever == DialHue.Black) ink.cap else lever.fill
        val armEdge = if (lever == DialHue.Black) ink.capEdge else lever.edge ?: ink.capEdge
        val capEdge = cap.edge ?: ink.capEdge
        val l = 70f; val r = 230f
        body {
            shape("M78 338 C84 262 216 262 222 338 L222 366 C196 296 104 296 78 366 Z", ink.body2) // arch
            rect(137f, 8f, 26f, 72f, 4f, ink.metal, ink.edge) // steerer
            for (x in listOf(l, r)) {
                tube(x, 104f, 32f, 206f)
                rect(x - 18, 272f, 36f, 5f, 2.5f, Rubber) // sag ring
            }
            shape("M40 84 Q40 74 52 74 L122 74 Q132 60 150 60 Q168 60 178 74 L248 74 Q260 74 260 84 L257 116 Q255 126 242 126 L216 126 Q204 126 196 114 Q150 92 104 114 Q96 126 84 126 L58 126 Q45 126 43 116 Z", ink.body) // crown
            for (x in listOf(l, r)) {
                rect(x - 22, 300f, 44f, 13f, 4f, ink.cap, ink.capEdge)
                shape("M${x - 23} 313 L${x + 23} 313 L${x + 20} 486 Q${x + 20} 500 ${x + 16} 512 L${x - 16} 512 Q${x - 20} 500 ${x - 20} 486 Z", ink.body)
                gloss(x - 13, 322f, 5f, 162f)
                circle(x, 488f, 10f, ink.body2, ink.edge); circle(x, 488f, 4f, ink.hole) // axle
            }
            shape("M48 408 L35 413 L35 427 L48 430 M49 448 L35 453 L35 467 L49 469", ink.body) // brake mounts
        }
        other {
            rect(l - 17, 60f, 34f, 15f, 4f, cap.fill, capEdge); rect(l - 8, 53f, 16f, 8f, 3f, cap.fill, capEdge)
            if (!dials) { rect(r - 19, 60f, 38f, 15f, 4f, arm, armEdge); rect(r - 9, 50f, 40f, 10f, 5f, arm, armEdge) } // lever
        }
        if (dials) compression {
            rect(r - 19, 58f, 38f, 17f, 4f, outer.fill, outer.edge); ridges(r - 19, 58f, 38f, 17f, 8)
            rect(r - 12, 44f, 24f, 15f, 4f, ink.cap, ink.capEdge); ridges(r - 12, 44f, 24f, 15f, 5)
        }
        rebound {
            rect(r - 14, 512f, 28f, 14f, 3f, rebound.fill, rebound.edge); ridges(r - 14, 512f, 28f, 14f, 6)
            rect(r - 9, 526f, 18f, 12f, 3f, rebound.fill, rebound.edge ?: DialRedEdge); ridges(r - 9, 526f, 18f, 12f, 4)
        }
        if (reboundLit == true) halo(r, 525f, 27f, 23f) else halo(r, 59f, 32f, 26f)
    }

    /** [leverDial]: a dial of this colour on the reservoir in place of the lever. */
    fun floatX(dial: Boolean, lever: Boolean, leverDial: DialHue? = null) {
        val cx = 95f; val rx = 227f; val kx = 151f; val ky = 134f
        body {
            tube(cx, 372f, 30f, 104f)
            rect(cx - 18, 428f, 36f, 6f, 3f, Rubber) // sag ring
            shape("M65 470 L125 470 L125 486 Q125 540 95 540 Q65 540 65 486 Z", ink.body)
            circle(cx, 508f, 13f, ink.hole, ink.edge)
            shape("M135 118 Q183 128 193 150 L193 200 L145 206 Z", ink.body2) // bridge
            shape("M189 214 L265 214 L265 372 Q265 392 245 392 L209 392 Q189 392 189 372 Z", ink.body2) // reservoir
            gloss(rx - 29, 226f, 7f, 146f)
            shape("M205 116 L249 116 L251 146 Q271 156 271 178 L271 208 Q271 218 261 218 L193 218 Q183 218 183 208 L183 178 Q183 156 203 146 Z", ink.body)
            rect(cx - 72, 198f, 144f, 178f, 14f, ink.body2, ink.edge) // air can
            gloss(cx - 60, 214f, 9f, 146f)
            shape("M63 58 Q63 22 95 22 Q127 22 127 58 L131 92 Q175 112 175 150 L175 194 Q175 206 163 206 L27 206 Q15 206 15 194 L15 150 Q15 112 59 92 Z", ink.body)
            circle(cx, 54f, 14f, ink.hole, ink.edge)
        }
        other {
            if (lever && leverDial == null) stroke("M249 134 L261 132 Q271 150 289 172", DialBlue, 11f)
            circle(kx, 180f, 11f, ink.cap, ink.capEdge); circle(kx, 180f, 4f, ValveMetal)
            if (leverDial != null) {
                rect(rx - 27, 96f, 54f, 21f, 4f, leverDial.fill, leverDial.edge); rect(rx - 7, 86f, 14f, 31f, 4f, leverDial.fill, leverDial.edge)
            } else if (!dial) rect(rx - 27, 100f, 54f, 17f, 5f, ink.cap, ink.capEdge)
        }
        if (dial) compression { rect(rx - 31, 90f, 62f, 27f, 6f, DialBlue); ridges(rx - 31, 90f, 62f, 27f, 11) }
        rebound { faceKnob(kx, ky, 20f) }
        if (reboundLit == true) halo(kx, ky, 28f, 28f) else halo(rx, 103f, 42f, 24f)
    }

    fun floatX2() {
        val cx = 110f
        body {
            tube(cx, 108f, 66f, 146f)
            rect(cx - 36, 206f, 72f, 6f, 3f, Rubber) // sag ring
            shape("M130 58 L176 44 L190 104 L146 108 Z", ink.body2) // bridge
            shape("M158 78 Q176 104 175 138 A42 42 0 1 0 246 108 Q228 98 227 72 Z", ink.body2) // reservoir
            circle(192f, 72f, 35f, ink.body, ink.edge)
            shape("M86 34 Q86 10 110 10 Q134 10 134 34 L137 58 Q154 62 154 78 L154 98 Q154 112 142 112 L78 112 Q66 112 66 98 L64 76 Q66 62 83 58 Z", ink.body)
            circle(cx, 33f, 10f, ink.hole, ink.edge)
            shape("M86 468 L134 468 L134 522 Q134 546 110 546 Q86 546 86 522 Z", ink.body)
            circle(cx, 520f, 11f, ink.hole, ink.edge)
            shape("M46 440 L174 440 L170 458 Q160 474 146 476 L74 476 Q60 474 50 458 Z", ink.body)
            rect(cx - 60, 250f, 120f, 24f, 6f, ink.body, ink.edge)
            rect(cx - 66, 268f, 132f, 178f, 10f, ink.body2, ink.edge) // air can
            gloss(cx - 54, 282f, 9f, 150f)
        }
        other { rect(154f, 254f, 16f, 26f, 5f, ink.cap, ink.capEdge) } // air valve
        compression {
            circle(192f, 72f, 23f, DialBlue)
            circle(192f, 72f, 14f, Rubber)
            circle(192f, 72f, 8f, ink.shine)
        }
        rebound {
            rect(135f, 476f, 18f, 36f, 4f, DialRed, DialRedEdge); ridges(135f, 476f, 18f, 36f, 6, down = true)
            rect(153f, 480f, 18f, 28f, 4f, DialRed, DialRedEdge); ridges(153f, 480f, 18f, 28f, 5, down = true)
        }
        if (reboundLit == true) halo(153f, 494f, 28f, 28f) else halo(192f, 72f, 32f, 32f)
    }

    fun float(lever: Boolean) {
        val cx = 150f
        body {
            tube(cx, 340f, 66f, 160f)
            rect(cx - 36, 404f, 72f, 6f, 3f, Rubber) // sag ring
            rect(cx - 34, 494f, 68f, 8f, 3f, ink.metal, ink.edge)
            shape("M130 502 L170 502 L168 546 L132 546 Z", ink.metal)
            rect(cx - 27, 512f, 9f, 34f, 2f, Rubber); rect(cx + 18, 512f, 9f, 34f, 2f, Rubber)
            shape("M94 318 L206 318 L196 332 L192 346 L108 346 L104 332 Z", ink.body)
            rect(cx - 50, 108f, 100f, 176f, 4f, ink.body2, ink.edge) // air can
            gloss(cx - 40, 120f, 8f, 152f)
            rect(cx - 57, 280f, 114f, 40f, 5f, ink.body, ink.edge)
            rect(cx - 24, 10f, 48f, 40f, 6f, ink.metal, ink.edge) // eyelet, seen from its side
            shape("M100 34 Q102 28 112 28 L188 28 Q198 28 201 34 Q209 40 209 60 L211 98 Q211 114 196 114 L104 114 Q89 114 89 98 L91 60 Q91 40 100 34 Z", ink.body)
        }
        other {
            rect(70f, 44f, 26f, 18f, 5f, ink.cap, ink.capEdge) // air valve
            if (lever) { stroke("M156 62 L188 100", ink.capEdge, 13f); stroke("M156 62 L188 100", DialBlue, 10f) }
            circle(cx, 54f, 31f, ink.cap, ink.capEdge)
        }
        rebound { faceKnob(cx, 54f, 23f) }
        halo(cx, 54f, 33f, 33f)
    }

    /** [hsc]: null on a fork with one compression knob, which is then drawn in [lsc]. */
    fun dualCrown(hsc: DialHue?, lsc: DialHue, rebound: DialHue, cap: DialHue) {
        val l = 70f; val r = 230f
        val capEdge = cap.edge ?: ink.capEdge
        solid {
            shape("M78 348 C84 272 216 272 222 348 L222 376 C196 306 104 306 78 376 Z", ink.body2) // arch
            rect(137f, 12f, 26f, 160f, 4f, ink.metal, ink.edge) // steerer
            for (x in listOf(l, r)) {
                tube(x, 50f, 34f, 270f)
                rect(x - 19, 290f, 38f, 5f, 2.5f, Rubber) // sag ring
            }
            shape("M42 64 L98 64 Q124 56 150 56 Q176 56 202 64 L258 64 L258 84 L202 84 Q176 80 150 80 Q124 80 98 84 L42 84 Z", ink.body)
            shape("M40 150 L100 150 Q126 142 150 142 Q174 142 200 150 L260 150 L260 180 L200 180 Q174 174 150 174 Q126 174 100 180 L40 180 Z", ink.body)
            for (x in listOf(l, r)) {
                rect(x - 23, 312f, 46f, 13f, 4f, ink.cap, ink.capEdge)
                shape("M${x - 24} 325 L${x + 24} 325 L${x + 20} 486 Q${x + 20} 500 ${x + 16} 512 L${x - 16} 512 Q${x - 20} 500 ${x - 20} 486 Z", ink.body)
                gloss(x - 13, 334f, 5f, 150f)
                circle(x, 488f, 10f, ink.body2, ink.edge); circle(x, 488f, 4f, ink.hole) // axle
            }
            shape("M48 408 L35 413 L35 427 L48 430 M49 448 L35 453 L35 467 L49 469", ink.body) // brake mounts
        }
        other { rect(l - 17, 37f, 34f, 14f, 4f, cap.fill, capEdge); rect(l - 8, 30f, 16f, 8f, 3f, cap.fill, capEdge) }
        compression {
            val ring = hsc ?: lsc
            rect(r - 19, 34f, 38f, 17f, 4f, ring.fill, ring.edge); ridges(r - 19, 34f, 38f, 17f, 8)
            if (hsc != null) { rect(r - 12, 20f, 24f, 15f, 4f, ink.cap, ink.capEdge); ridges(r - 12, 20f, 24f, 15f, 5) }
        }
        rebound {
            rect(r - 14, 512f, 28f, 14f, 3f, rebound.fill, rebound.edge); ridges(r - 14, 512f, 28f, 14f, 6)
            rect(r - 9, 526f, 18f, 12f, 3f, rebound.fill, rebound.edge ?: DialRedEdge); ridges(r - 9, 526f, 18f, 12f, 4)
        }
        if (reboundLit == true) halo(r, 525f, 27f, 23f) else halo(r, 38f, 30f, 21f)
    }

    /** [ring]: the rebound dial goes round the shock below the eyelet; otherwise it is a knob at the side. */
    fun superDeluxe(ring: Boolean, hsc: DialHue?, lsc: DialHue?, lscByLever: Boolean, lever: Boolean, rebound: DialHue) {
        solid {
            tube(150f, 350f, 76f, 150f)
            rect(108f, 372f, 84f, 6f, 3f, Rubber) // sag ring
            rect(130f, 494f, 40f, 54f, 6f, ink.body, ink.edge); rect(130f, 10f, 40f, 60f, 6f, ink.body, ink.edge) // eyelets, seen from the side
            shape("M62 98 L238 98 L238 150 L226 162 L226 300 L216 318 L212 356 L88 356 L84 318 L74 300 L74 162 L62 150 Z", ink.body2) // air can
            gloss(82f, 168f, 7f, 128f)
            if (!ring) shape("M72 98 Q72 62 92 62 L208 62 Q228 62 228 98 Z", ink.body)
        }
        if (ring) dial("lsr") { rect(56f, 80f, 188f, 20f, 4f, rebound.fill, rebound.edge); ridges(56f, 80f, 188f, 20f, 20) }
        solid {
            rect(94f, 96f, 112f, 170f, 10f, ink.body, ink.edge); gloss(104f, 110f, 8f, 140f) // reservoir
            rect(120f, 266f, 60f, 9f, 3f, ink.cap, ink.capEdge)
            shape("M110 66 L190 66 L203 102 L97 102 Z", ink.body)
        }
        // The Base R to 2026 has no housing across the top.
        if (lever || lsc != null || !ring) housing(26f, 50f, lever, lsc, lscByLever)
        other { rect(48f, 106f, 20f, 22f, 5f, ink.cap, ink.capEdge) } // air valve
        if (hsc != null) hscSocket(86f, hsc)
        if (!ring) dial("lsr") {
            rect(226f, 96f, 14f, 14f, 2f, ink.cap, ink.capEdge)
            rect(238f, 88f, 26f, 30f, 5f, rebound.fill, rebound.edge); ridges(238f, 88f, 26f, 30f, 5, down = true)
        }
        when (lit) {
            "hsc" -> halo(150f, 86f, 21f, 21f)
            "lsc" -> halo(if (lscByLever) 211f else 69f, 51f, if (lscByLever) 16f else 20f, 34f)
            "lsr" -> if (ring) halo(150f, 90f, 102f, 19f) else halo(250f, 103f, 24f, 26f)
        }
    }

    fun vivid(hsc: DialHue?, lsc: DialHue?, lscByLever: Boolean, lever: Boolean, rebound: DialHue) {
        solid {
            tube(150f, 190f, 96f, 76f)
            rect(98f, 222f, 104f, 6f, 3f, Rubber) // sag ring
            rect(128f, 484f, 44f, 64f, 6f, ink.body, ink.edge) // eyelet, seen from its side
            shape("M74 408 L226 408 L226 478 Q226 490 214 490 L86 490 Q74 490 74 478 Z", ink.body)
            rect(66f, 400f, 168f, 14f, 4f, ink.body2, ink.edge)
            rect(56f, 262f, 188f, 142f, 8f, ink.body2, ink.edge); gloss(68f, 276f, 9f, 116f) // air can
            rect(70f, 250f, 160f, 13f, 4f, ink.metal, ink.edge)
            rect(94f, 88f, 112f, 106f, 10f, ink.body, ink.edge); gloss(104f, 100f, 8f, 80f) // reservoir
            rect(120f, 194f, 60f, 9f, 3f, ink.cap, ink.capEdge)
            shape("M108 62 L192 62 L202 94 L98 94 Z", ink.body)
        }
        housing(24f, 48f, lever, lsc, lscByLever)
        other { rect(220f, 234f, 22f, 32f, 5f, ink.cap, ink.capEdge) } // air valve
        if (hsc != null) hscSocket(82f, hsc)
        dial("lsr") { faceKnob(150f, 516f, 19f, rebound.fill, rebound.edge) }
        when (lit) {
            "hsc" -> halo(150f, 82f, 21f, 21f)
            "lsc" -> halo(if (lscByLever) 211f else 69f, 48f, if (lscByLever) 16f else 20f, 33f)
            "lsr" -> halo(150f, 516f, 27f, 27f)
        }
    }

    fun deluxe(lever: Boolean, rebound: DialHue) {
        solid {
            tube(150f, 350f, 62f, 136f)
            rect(116f, 372f, 68f, 6f, 3f, Rubber) // sag ring
            shape("M124 480 L176 480 L176 520 Q176 548 150 548 Q124 548 124 520 Z", ink.body)
            circle(150f, 520f, 13f, ink.hole, ink.edge)
            shape("M122 72 L126 34 Q128 8 150 8 Q172 8 174 34 L178 72 Z", ink.body)
            circle(150f, 36f, 14f, ink.hole, ink.edge)
            shape("M96 140 L204 140 L200 318 L190 332 L188 354 L112 354 L110 332 L100 318 Z", ink.body2) // air can
            gloss(110f, 152f, 9f, 156f)
            shape("M94 70 Q98 62 110 62 L190 62 Q202 62 206 70 L212 132 Q212 144 200 144 L100 144 Q88 144 88 132 Z", ink.body)
        }
        other { rect(112f, 72f, 22f, 20f, 6f, ink.cap, ink.capEdge) } // air valve
        dial("lsr") { faceKnob(194f, 100f, 27f, rebound.fill, rebound.edge) }
        if (lever) other {
            stroke("M194 100 L200 148", ink.capEdge, 15f); stroke("M194 100 L200 148", ink.cap, 12f)
            circle(194f, 100f, 12f, ink.cap, ink.capEdge)
        }
        halo(194f, 100f, 35f, 35f)
    }

    /**
     * The damper housing across the top of a RockShox shock, from [y] down over [h]: the lever at its right end, and the
     * LSC dial at the left end or, when [lscByLever], behind the lever.
     */
    private fun housing(y: Float, h: Float, lever: Boolean, lsc: DialHue?, lscByLever: Boolean) {
        if (lever) other {
            rect(214f, y + 4, 16f, h - 4, 4f, ink.cap, ink.capEdge); rect(222f, y - 4, 16f, h + 20, 6f, ink.cap, ink.capEdge)
        }
        solid { rect(80f, y, 128f, h, 10f, ink.body, ink.edge); gloss(96f, y + 8, 100f, 6f) }
        if (lsc == null || lscByLever) other { rect(68f, y + 2, 12f, h - 4, 4f, ink.cap, ink.capEdge) }
        if (lsc != null) dial("lsc") {
            if (lscByLever) { rect(205f, y - 3, 12f, h + 6, 4f, lsc.fill, lsc.edge); ridges(205f, y - 3, 12f, h + 6, 9, down = true) }
            else { rect(58f, y - 2, 22f, h + 4, 5f, lsc.fill, lsc.edge); ridges(58f, y - 2, 22f, h + 4, 8, down = true) }
        }
    }

    /** The HSC hex socket above the reservoir, centred at [y]. */
    private fun hscSocket(y: Float, hue: DialHue) {
        solid { shape("M132 ${y - 26} L168 ${y - 26} L174 ${y + 20} L126 ${y + 20} Z", ink.body2) }
        dial("hsc") { circle(150f, y, 14f, hue.fill, hue.edge); circle(150f, y, 6.5f, Rubber) }
    }

    /** A knob seen from the front, with its dots and pointer. */
    private fun faceKnob(x: Float, y: Float, r: Float, fill: Color = DialRed, edge: Color? = DialRedEdge) {
        circle(x, y, r, fill, edge)
        for (i in 0 until 12) s.rotate(i * 30f, Offset(x, y)) { drawCircle(Color.White, 1.7f, Offset(x, y - r * 0.75f), alpha = alpha * 0.6f) }
        s.rotate(35f, Offset(x, y)) { drawRoundRect(Color.White, Offset(x - 2, y - r * 0.6f), Size(4f, r * 0.55f), CornerRadius(2f), alpha = alpha) }
    }
}
