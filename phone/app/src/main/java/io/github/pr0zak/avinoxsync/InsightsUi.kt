package io.github.pr0zak.avinoxsync

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * "Ride insights" on a ride's page and "Trends" on the Rides tab. The figures and their texts
 * come from ride/Insights.kt, the same as on the web dashboard.
 */

private fun JSONArray?.objects(): List<JSONObject> = this?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
private fun JSONObject.text(k: String): String? = if (isNull(k)) null else getString(k).ifEmpty { null }

/** The color a figure is drawn in, by the name the figures give it. */
private fun AvxColors.named(name: String): Color = when (name) {
    "you" -> you; "motor" -> motor; "hr" -> hr; "gear" -> gear; "drain" -> drain
    else -> name.removePrefix("assist").toIntOrNull()?.let { AssistColors.of(it) } ?: mute
}

/** A choice of a few words side by side. */
@Composable
internal fun Segments(labels: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val c = Avx.c
    Row(modifier.clip(RoundedCornerShape(10.dp)).background(c.panel2).padding(3.dp)) {
        labels.forEachIndexed { i, s ->
            Box(
                Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(8.dp)).background(if (i == selected) c.app else Color.Transparent)
                    .selectable(selected = i == selected, role = Role.Tab) { onSelect(i) }.padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(s, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (i == selected) c.ink else c.ink2, maxLines = 1) }
        }
    }
}

// ---------------------------------------------------------------- one ride

/** One point of the card and when in the ride it was, as sample indices. */
internal class InsightPick(val key: String, val chart: String, val marks: List<IntRange>)

/** [points] from `LocalApi.insights`; [picked] is the one shown in the chart and on the map. */
@Composable
internal fun RideInsightsCard(points: List<JSONObject>, t: List<Long>, picked: String?, onPick: (InsightPick?) -> Unit) {
    if (points.isEmpty()) return
    val c = Avx.c
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.panel).border(1.dp, c.line, RoundedCornerShape(18.dp)).padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Ride insights", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink, modifier = Modifier.weight(1f))
            Text("Tap for chart and map", fontSize = 12.sp, color = c.mute)
        }
        points.forEachIndexed { i, p ->
            if (i > 0) Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(1.dp).background(c.line))
            val key = p.getString("key")
            val on = key == picked
            Column(
                Modifier.fillMaxWidth().background(if (on) c.panel2 else Color.Transparent)
                    .clickable(onClickLabel = if (on) "Remove from the chart and map" else "Show in the chart and on the map", role = Role.Button) {
                        onPick(if (on) null else InsightPick(key, p.getString("chart"), marks(p.getJSONArray("spans"), t)))
                    }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                Text(p.getString("title"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                p.text("sub")?.let { Text(it, fontSize = 13.sp, color = c.ink2, modifier = Modifier.padding(top = 2.dp)) }
                p.text("note")?.let { Text(it, fontSize = 12.sp, color = c.mute, modifier = Modifier.padding(top = 2.dp)) }
                p.optJSONObject("band")?.let { Band(it, on) }
                p.optJSONArray("bars")?.let { Bars(it.objects(), on) }
                if (p.has("split")) Split(p.getInt("split"))
                val bright = p.optString("bright").takeIf { on && it.isNotEmpty() && p.getJSONArray("spans").length() > 0 }
                if (bright != null) Text("Bright: $bright. Tap again to clear.", fontSize = 12.5.sp, color = c.ink2, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

/** Times in the ride as sample indices. */
private fun marks(spans: JSONArray, t: List<Long>): List<IntRange> = (0 until spans.length()).mapNotNull { k ->
    val s = spans.getJSONArray(k)
    val a = t.binarySearch(s.getLong(0)).let { if (it < 0) -it - 1 else it }
    val b = t.binarySearch(s.getLong(1)).let { if (it < 0) -it - 2 else it }
    if (b > a) a..b else null
}

/** The usual range in gray with this ride's mark on the same scale. */
@Composable
private fun Band(b: JSONObject, on: Boolean) {
    val c = Avx.c
    val color = c.named(b.getString("color"))
    val from = b.getDouble("from").toFloat()
    val to = b.getDouble("to").toFloat()
    Canvas(Modifier.fillMaxWidth().padding(top = 9.dp).height(16.dp)) {
        val x = { v: Float -> ((v - from) / (to - from)).coerceIn(0f, 1f) * size.width }
        val h = 6.dp.toPx()
        val y = (size.height - h) / 2
        val r = CornerRadius(h / 2)
        drawRoundRect(if (on) c.line else c.panel2, Offset(0f, y), Size(size.width, h), r)
        val lo = x(b.getDouble("lo").toFloat())
        val hi = maxOf(x(b.getDouble("hi").toFloat()), lo + h)
        drawRoundRect(c.mute.copy(alpha = 0.75f), Offset(lo, y), Size(hi - lo, h), r)
        val w = 4.dp.toPx()
        val gap = 2.dp.toPx()
        val at = x(b.getDouble("value").toFloat()).coerceIn(w / 2, size.width - w / 2)
        drawRect(if (on) c.panel2 else c.panel, Offset(at - w / 2 - gap, 0f), Size(w + 2 * gap, size.height))
        drawRoundRect(color, Offset(at - w / 2, 0f), Size(w, size.height), CornerRadius(w / 2))
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Key(color, b.getString("this")); Key(c.mute, b.getString("usual"))
    }
}

@Composable
private fun Key(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(text, fontSize = 12.5.sp, color = Avx.c.ink2, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun Bars(rows: List<JSONObject>, on: Boolean) {
    val c = Avx.c
    val max = rows.maxOf { it.getInt("value") }.coerceAtLeast(1)
    rows.forEach { b ->
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(b.getString("label"), fontSize = 13.sp, color = c.ink2, modifier = Modifier.width(96.dp))
            Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(if (on) c.line else c.panel2)) {
                Box(Modifier.fillMaxWidth(b.getInt("value").toFloat() / max).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(c.named(b.getString("color"))))
            }
            Row(Modifier.width(80.dp), horizontalArrangement = Arrangement.End) { Num("${b.getInt("value")}", 17, unit = b.getString("unit"), onBaseline = true) }
        }
    }
}

/** The rider's and the motor's part of one bar. */
@Composable
private fun Split(rider: Int) {
    val c = Avx.c
    Row(Modifier.fillMaxWidth().padding(top = 10.dp).height(8.dp).clip(RoundedCornerShape(4.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(Modifier.weight(rider.coerceIn(1, 99).toFloat()).fillMaxHeight().background(c.you))
        Box(Modifier.weight((100 - rider).coerceIn(1, 99).toFloat()).fillMaxHeight().background(c.motor))
    }
    Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Key(c.you, "Pedaling $rider%"); Key(c.motor, "Motor ${100 - rider}%")
    }
}

/** Fades the parts of a chart outside [marks]; [x] gives the place of a sample. */
internal fun DrawScope.fadeOutside(marks: List<IntRange>, over: Color, x: (Int) -> Float) {
    if (marks.isEmpty()) return
    var from = 0f
    for (m in marks) {
        val a = x(m.first)
        if (a > from) drawRect(over, Offset(from, 0f), Size(a - from, size.height))
        from = maxOf(from, x(m.last), a + 2.dp.toPx())
    }
    if (from < size.width) drawRect(over, Offset(from, 0f), Size(size.width - from, size.height))
}

// ---------------------------------------------------------------- trends

internal val TREND_RANGES = listOf("90" to "90 days", "year" to "This year", "all" to "All time")

/** The Trends page's items: a short summary, then a chart per figure and the moving time per week. */
internal fun LazyListScope.trends(t: JSONObject?, failed: Boolean, range: String, onRange: (String) -> Unit, onRide: (Int) -> Unit) {
    item(key = "trend-range") {
        Column {
            Segments(TREND_RANGES.map { it.second }, TREND_RANGES.indexOfFirst { it.first == range }.coerceAtLeast(0)) { onRange(TREND_RANGES[it].first) }
            if (t != null && t.getInt("rides") > 0) Text(
                "${t.getInt("rides")} ${if (t.getInt("rides") == 1) "ride" else "rides"}. Each dot is a ride. The line is the trend.",
                fontSize = 12.5.sp, color = Avx.c.mute, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
    if (t == null) {
        item(key = "trend-wait") {
            Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (failed) Text("Could not read the rides on this phone", color = Avx.c.ink2, fontSize = 13.sp)
                else { CircularProgressIndicator(); Text("Reading the rides", color = Avx.c.ink2, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp)) }
            }
        }
        return
    }
    if (t.getInt("rides") == 0) item(key = "trend-none") {
        Text("No rides of ${if (Units.metric) "3.2 km" else "2 miles"} or more in these dates", color = Avx.c.ink2, fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 24.dp).fillMaxWidth(), textAlign = TextAlign.Center)
    } else {
        item(key = "trend-sum") { TrendSummary(t, TREND_RANGES.first { it.first == range }) }
        t.getJSONArray("charts").objects().forEach { s -> item(key = "trend-${s.getString("key")}") { TrendCard(s.getJSONArray("options").objects(), t, onRide) } }
    }
    t.optJSONObject("weeks")?.let { w -> item(key = "trend-weeks") { WeeksPanel(w) } }
    if (t.getInt("rides") > 0) item(key = "trend-foot") {
        Text("Rides under ${if (Units.metric) "3.2 km" else "2 miles"} only count toward riding per week.", fontSize = 12.sp, color = Avx.c.mute)
    }
}

@Composable
private fun TrendSummary(t: JSONObject, range: Pair<String, String>) {
    val c = Avx.c
    val rows = t.getJSONArray("summary").objects()
    Panel {
        Text(if (range.first == "90") "Last 90 days" else range.second, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
        if (rows.isEmpty()) Text("Needs ${t.getInt("need")} rides to show changes", fontSize = 13.sp, color = c.ink2, modifier = Modifier.padding(top = 4.dp))
        rows.forEachIndexed { i, r ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(r.getString("name"), fontSize = 13.5.sp, color = c.ink, modifier = Modifier.weight(1f))
                Text(r.getString("text"), fontSize = 13.5.sp, color = c.ink2, textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun TrendHead(title: String, sub: String, value: String?, unit: String, status: String) {
    val c = Avx.c
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
            if (sub.isNotEmpty()) Text(sub, fontSize = 12.5.sp, color = c.ink2, modifier = Modifier.padding(top = 2.dp))
        }
        Column(Modifier.padding(start = 10.dp), horizontalAlignment = Alignment.End) {
            if (value == null) Text("—", style = AvxType.num(24), color = c.mute) else if (value.isNotEmpty()) Num(value, 24, unit = unit, onBaseline = true)
            Text(status, fontSize = 12.5.sp, color = c.ink2)
        }
    }
}

private class Dot(val id: Int, val t: Long, val text: String)
private class Line(val name: String, val color: Color, val dots: List<Float>, val line: List<Float>)

private fun JSONArray.floats() = (0 until length()).map { getDouble(it).toFloat() }

/** The buttons of a chart that can show more than one thing. */
@Composable
private fun Options(options: List<JSONObject>, at: Int, onPick: (Int) -> Unit) {
    if (options.size > 1) Segments(options.map { it.getString("option") }, at, Modifier.padding(top = 10.dp), onPick)
}

/** One figure, or one of several to pick from: a dot per ride and the trend line. A tap picks the nearest ride, which can then be opened. */
@Composable
private fun TrendCard(options: List<JSONObject>, t: JSONObject, onRide: (Int) -> Unit) {
    val c = Avx.c
    var option by rememberSaveable { mutableStateOf(0) }
    val s = options[option.coerceIn(options.indices)]
    val dots = remember(s) { s.getJSONArray("rides").objects().map { Dot(it.getInt("id"), it.getLong("t"), it.getString("text")) } }
    val lines = s.getJSONArray("lines").objects().let { l -> remember(s, c) {
        l.map { Line(it.getString("name"), c.named(it.getString("color")), it.getJSONArray("dots").floats(), it.getJSONArray("line").floats()) }
    } }
    var picked by remember(s) { mutableStateOf<Int?>(null) }
    Panel {
        TrendHead(s.getString("title"), s.getString("sub"), if (s.isNull("value")) null else s.getString("value"), s.getString("unit"), s.getString("status"))
        Options(options, options.indexOf(s)) { option = it }
        if (dots.isEmpty()) return@Panel
        if (lines.size > 1) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) { lines.forEach { Key(it.color, "${it.name}, ${s.getString("unit")}") } }
        val ax = s.getJSONObject("axis")
        val lo = ax.getDouble("lo").toFloat()
        val hi = ax.getDouble("hi").toFloat()
        val step = ax.getDouble("step").toFloat()
        val t0 = t.getLong("from")
        val t1 = t.getLong("to")
        val measure = rememberTextMeasurer()
        Canvas(
            Modifier.fillMaxWidth().padding(top = 10.dp).height(136.dp)
                .semantics { contentDescription = "${s.getString("title")}: ${dots.size} rides, ${s.getString("status")}" }
                .pointerInput(s) {
                    detectTapGestures { p ->
                        val a = area()
                        val near = dots.indices.minBy { i -> lines.minOf { (Offset(a.x(dots[i].t, t0, t1), a.y(it.dots[i], lo, hi)) - p).getDistance() } }
                        picked = near.takeIf { it != picked && abs(a.x(dots[it].t, t0, t1) - p.x) <= 32.dp.toPx() }
                    }
                },
        ) {
            val a = area()
            grid(measure, a, lo, hi, step, c)
            dates(measure, a, t0, t1, c)
            for (l in lines) {
                l.dots.forEachIndexed { i, v -> drawCircle(l.color.copy(alpha = 0.5f), 3.dp.toPx(), Offset(a.x(dots[i].t, t0, t1), a.y(v, lo, hi))) }
                if (l.line.isEmpty()) continue
                val path = Path()
                l.line.forEachIndexed { i, v -> val x = a.x(dots[i].t, t0, t1); val y = a.y(v, lo, hi); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                drawPath(path, l.color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            picked?.let { i -> for (l in lines) {
                val at = Offset(a.x(dots[i].t, t0, t1), a.y(l.dots[i], lo, hi))
                drawCircle(c.panel, 7.dp.toPx(), at); drawCircle(c.ink, 5.dp.toPx(), at)
            } }
        }
        picked?.let { dots[it] }?.let { d ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${Units.date(d.t * 1000)}: ${d.text}", fontSize = 13.sp, color = c.ink, modifier = Modifier.weight(1f))
                TextButton(onClick = { onRide(d.id) }) { Text("Open ride") }
            }
        }
    }
}

/** Hours or distance per week. */
@Composable
private fun WeeksPanel(w: JSONObject) {
    val c = Avx.c
    var option by rememberSaveable { mutableStateOf(0) }
    val options = w.getJSONArray("options").objects()
    val s = options[option.coerceIn(options.indices)]
    val starts = remember(w) { w.getJSONArray("starts").let { a -> (0 until a.length()).map { LocalDate.parse(a.getString(it)) } } }
    val values = remember(s) { s.getJSONArray("values").floats() }
    Panel {
        TrendHead("Riding per week", "", s.getString("average"), s.getString("unit"), "Average")
        Options(options, options.indexOf(s)) { option = it }
        val top = values.max()
        val step = listOf(1, 2, 5, 10, 20, 50, 100, 200, 500).first { top / it <= 4 }
        val hi = maxOf(1, kotlin.math.ceil(top / step).toInt()) * step
        val measure = rememberTextMeasurer()
        val zone = ZoneId.systemDefault()
        Canvas(Modifier.fillMaxWidth().padding(top = 10.dp).height(136.dp)
            .semantics { contentDescription = "Riding per week in ${s.getString("unit")}, oldest first: " + values.joinToString(", ") { "%.1f".format(Locale.US, it) } }) {
            val a = area()
            grid(measure, a, 0f, hi.toFloat(), step.toFloat(), c)
            val bw = (a.right - a.left) / values.size
            val gap = minOf(4.dp.toPx(), bw * 0.3f)
            val wide = minOf(bw - gap, 24.dp.toPx())
            values.forEachIndexed { i, h ->
                if (h <= 0f) return@forEachIndexed
                val x = a.left + bw * i + (bw - wide) / 2
                val y = minOf(a.y(h, 0f, hi.toFloat()), a.bottom - 1.dp.toPx())
                val r = minOf(3.dp.toPx(), wide / 2, a.bottom - y)
                val p = Path().apply {
                    moveTo(x, a.bottom); lineTo(x, y + r); quadraticTo(x, y, x + r, y); lineTo(x + wide - r, y); quadraticTo(x + wide, y, x + wide, y + r); lineTo(x + wide, a.bottom); close()
                }
                drawPath(p, c.accent)
            }
            dates(measure, a, starts.first().atStartOfDay(zone).toEpochSecond(), starts.last().atStartOfDay(zone).toEpochSecond(), c)
        }
    }
}

// ---- the charts' shared frame

private class Area(val left: Float, val top: Float, val right: Float, val bottom: Float, private val inset: Float) {
    fun x(t: Long, t0: Long, t1: Long) = if (t1 <= t0) (left + right) / 2 else left + inset + (t - t0).toFloat() / (t1 - t0) * (right - left - 2 * inset)
    fun y(v: Float, lo: Float, hi: Float) = bottom - (v - lo) / (hi - lo) * (bottom - top)
}

private fun androidx.compose.ui.unit.Density.area(w: Float, h: Float) = Area(32.dp.toPx(), 7.dp.toPx(), w, h - 20.dp.toPx(), 5.dp.toPx())
private fun DrawScope.area() = area(size.width, size.height)
private fun androidx.compose.ui.input.pointer.PointerInputScope.area() = area(size.width.toFloat(), size.height.toFloat())

private fun DrawScope.grid(m: TextMeasurer, a: Area, lo: Float, hi: Float, step: Float, c: AvxColors) {
    for (i in 0..((hi - lo) / step).roundToInt()) {
        val v = lo + i * step
        val y = a.y(v, lo, hi)
        drawLine(c.line, Offset(a.left, y), Offset(a.right, y), 1.dp.toPx())
        val s = m.measure("%.${if (step < 1) 1 else 0}f".format(Locale.US, v), AvxType.mono.copy(fontSize = 11.sp, color = c.mute))
        drawText(s, topLeft = Offset(a.left - 6.dp.toPx() - s.size.width, y - s.size.height / 2f))
    }
}

/** Three dates under the chart: its first, middle and last. */
private fun DrawScope.dates(m: TextMeasurer, a: Area, t0: Long, t1: Long, c: AvxColors) {
    val f = SimpleDateFormat(if (t1 - t0 > 300 * 86_400L) "MMM yyyy" else "MMM d", Locale.US)
    val at = if (t1 - t0 < 3 * 86_400L) listOf(0.5f) else listOf(0f, 0.5f, 1f)
    for (q in at) {
        val s = m.measure(f.format(Date((t0 + ((t1 - t0) * q.toDouble()).toLong()) * 1000)), AvxType.mono.copy(fontSize = 11.sp, color = c.mute))
        drawText(s, topLeft = Offset(a.left + (a.right - a.left - s.size.width) * q, size.height - s.size.height))
    }
}
