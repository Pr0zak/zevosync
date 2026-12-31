package io.github.pr0zak.avinoxsync

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.rememberCoroutineScope
import io.github.pr0zak.avinoxsync.store.LocalApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.minimumInteractiveComponentSize
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pr0zak.avinoxsync.ride.Buckets
import io.github.pr0zak.avinoxsync.ride.Profile
import io.github.pr0zak.avinoxsync.ride.RideStats
import org.json.JSONObject
import kotlin.math.roundToInt

// ---------------------------------------------------------------- data

/** The ride's per-sample channels in display units; null = no reading. */
internal class RideData(r: JSONObject) {
    private val s = r.optJSONObject("series") ?: JSONObject()
    private fun f(k: String, conv: (Double) -> Double = { it }): List<Float?> =
        s.optJSONArray(k)?.let { a -> (0 until a.length()).map { if (a.isNull(it)) null else conv(a.optDouble(it)).toFloat() } }
            ?: emptyList()
    val t: List<Long> = s.optJSONArray("t")?.let { a -> (0 until a.length()).map { a.optLong(it) } } ?: emptyList()
    val n = t.size
    val speed = f("speed_kmh") { Units.speed(it) }
    val alt = f("altitude_m") { Units.elev(it) }
    val hr = f("heart_rate")
    val rider = f("rider_power_w")
    val motor = f("motor_power_w")
    val cadence = f("cadence")
    /** Rear gear, 1 = easiest. 0 in the file means the bike did not know it yet. */
    val gear: List<Float?> = f("gear").map { g -> g?.takeIf { it > 0f } }
    val battery = f("battery_pct")
    /** Battery drain in % per mile, measured between the gauge's 1 % steps (ride/Drain.kt). */
    val drain = f("battery_drain_pct_per_km") { Units.perDist(it) }
    val grade = f("gradient_pct")
    val temp = f("temperature_c") { Units.temp(it.toFloat()).toDouble() }
    val dist = f("distance_km") { Units.dist(it) }
    val assist: List<Int?> = s.optJSONArray("assist")?.let { a -> (0 until a.length()).map { if (a.isNull(it)) null else a.optInt(it) } } ?: emptyList()
    /** The channel [mode] plots; assist is drawn on the elevation. */
    fun channel(mode: MapMode): List<Float?> = when (mode) {
        MapMode.ASSIST, MapMode.ELEVATION -> alt
        MapMode.SPEED -> speed
        MapMode.HR -> hr
        MapMode.GEAR -> gear
        MapMode.DRAIN -> drain
    }
    /** The channel of [mode] by distance; null when the ride has no readings of it. */
    fun profile(mode: MapMode): Profile? {
        val v = channel(mode)
        if (n < 2 || v.all { it == null }) return null
        // Gears are whole numbers: each step takes the gear used most in it, not an average.
        return Profile(v, assist, dist, wholeSteps = mode == MapMode.GEAR)
    }
    /** The modes this ride has readings for. Assist needs a route or an elevation line to color. */
    val modes: List<MapMode> by lazy {
        MapMode.entries.filter { m ->
            if (m == MapMode.ASSIST) assist.any { it != null } && (gps.size > 1 || alt.any { it != null })
            else channel(m).any { it != null }
        }
    }
    val lat = f("lat")
    val lon = f("lon")
    /** Sample indices with a GPS fix, in order. */
    val gps: List<Int> = lat.indices.filter { lat[it] != null && lon.getOrNull(it) != null }
    /** About-a-mile stretches with their battery use, from the ride's "drain". */
    val stretches: List<Stretch> = r.optJSONObject("drain")?.optJSONArray("stretches")?.let { a ->
        (0 until a.length()).mapNotNull { k ->
            val o = a.getJSONObject(k)
            if (o.isNull("pct_per_km")) null else Stretch(
                i0 = o.optInt("i0"), i1 = o.optInt("i1"), t0 = o.optInt("t0"), t1 = o.optInt("t1"),
                mi0 = Units.dist(o.optDouble("km0")), mi1 = Units.dist(o.optDouble("km1")),
                drop = o.optInt("drop_pct"), perMi = Units.perDist(o.optDouble("pct_per_km")),
                grade = o.doubleOrNull("avg_gradient_pct"), motor = o.doubleOrNull("avg_motor_w"),
                rider = o.doubleOrNull("avg_rider_w"), assist = if (o.isNull("main_assist")) null else o.optInt("main_assist"),
            )
        }
    } ?: emptyList()
}

internal data class Stretch(
    val i0: Int, val i1: Int, val t0: Int, val t1: Int, val mi0: Double, val mi1: Double,
    val drop: Int, val perMi: Double, val grade: Double?, val motor: Double?, val rider: Double?, val assist: Int?,
)

/** The 5th and 95th percentile of the known values, so one spike doesn't flatten the scale. */
private fun spread(v: List<Float?>): Pair<Float, Float> {
    val k = v.filterNotNull().sorted()
    if (k.isEmpty()) return 0f to 1f
    val lo = k[(k.size * 0.05).toInt()]
    val hi = k[minOf(k.size - 1, (k.size * 0.95).toInt())]
    return lo to if (hi - lo < 0.1f) lo + 0.1f else hi
}

internal enum class MapMode(val label: String) { SPEED("Speed"), ASSIST("Assist"), HR("Heart rate zone"), ELEVATION("Elevation"), GEAR("Gear"), DRAIN("Battery drain") }

/** The charts the chip row switches between. */
private enum class Series(val label: String) {
    POWER("Power"), SPEED("Speed"), HEART("Heart rate"), ALTITUDE("Elevation"),
    CADENCE("Cadence"), GEAR("Gear"), BATTERY("Battery"), DRAIN("Battery drain"), TEMP("Temperature"),
}

private fun zoneOf(bpm: Float?, bounds: List<Int>): Int? {
    if (bpm == null || bounds.size < 4) return null
    var z = 0
    while (z < 4 && bpm >= bounds[z]) z++
    return z
}

/** Interpolates along [stops] for 0..1. */
private fun ramp(f: Float, stops: List<Color>): Color {
    val x = f.coerceIn(0f, 1f) * (stops.size - 1)
    val i = x.toInt().coerceAtMost(stops.size - 2)
    return lerp(stops[i], stops[i + 1], x - i)
}

// ---------------------------------------------------------------- screen

/**
 * One ride: the map on top (coloured by assist, speed, heart-rate zone or
 * elevation), the same value over the distance, six numbers, and one chart
 * picked with tabs. The map, the profile and the charts share one selected moment.
 */
@Composable
fun RideScreen(id: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val c = Avx.c
    var ride by remember { mutableStateOf<JSONObject?>(null) }
    // Holds values in the shown units, so it is built again when the units change.
    val data = remember(ride, Units.metric) { ride?.let { RideData(it) } }
    var bounds by remember { mutableStateOf<List<Int>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var sel by remember { mutableStateOf<Int?>(null) }
    var mode by remember { mutableStateOf(MapMode.ASSIST) }
    var series by remember { mutableStateOf(Series.POWER) }
    var pinned by remember { mutableStateOf(false) }
    // The insights card: null while its figures are worked out, and the point of it that is shown in the chart and on the map.
    var insights by remember(id) { mutableStateOf<List<JSONObject>?>(null) }
    var insight by remember(id) { mutableStateOf<InsightPick?>(null) }
    val scope = rememberCoroutineScope()
    var fitNote by remember { mutableStateOf<String?>(null) }
    // What the ride file is wanted for, while its contents are shown: "Share" or "Save".
    var askFile by remember(id) { mutableStateOf<String?>(null) }
    // Read when the place is chosen and not before: turning the phone while choosing starts this page anew.
    fun save(uri: android.net.Uri?, read: suspend LocalApi.() -> Pair<String, ByteArray>?) {
        if (uri == null) return
        scope.launch {
            fitNote = withContext(Dispatchers.IO) {
                val f = LocalApi(context).read()
                val ok = f != null && runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(f.second) } != null }.getOrDefault(false)
                when { f == null -> "The ride file could not be read."; ok -> "Saved ${f.first}."; else -> "Could not write the file." }
            }
        }
    }
    val saveFit = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.ant.fit")) { uri -> save(uri) { fit(id.toLong()) } }
    val saveRaw = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> save(uri) { raw(id.toLong())?.let(LocalApi::oneFile) } }
    val saveZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> save(uri) { raw(id.toLong())?.let(LocalApi::oneFile) } }
    LaunchedEffect(id, attempt) {
        failed = false
        ride = Syncer.fetchRide(context, id)
        failed = ride == null
        bounds = Syncer.fetchHrBounds(context)
    }
    LaunchedEffect(id, attempt, Units.metric) {
        val o = Syncer.fetchInsights(context, id, Units.metric)?.getJSONArray("points")
        insights = o?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
        if (insights!!.none { it.getString("key") == insight?.key }) insight = null
    }
    LaunchedEffect(data) {
        data?.let { d -> if (mode !in d.modes) mode = d.modes.firstOrNull() ?: MapMode.SPEED }
    }
    val r = ride
    val d = data
    if (r == null || d == null) {
        Column(Modifier.fillMaxSize()) {
            Bar("Ride", null, onBack)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (failed) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text("Could not load the ride", color = c.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text("The ride file could not be read.",
                        color = c.ink2, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                    TextButton(onClick = { attempt++ }, modifier = Modifier.padding(top = 8.dp)) { Text("Try again") }
                    SplitUnreadable(id) { attempt++ }
                } else CircularProgressIndicator()
            }
        }
        return
    }
    val start = rideStartMs(r)
    val hasMap = d.gps.size > 1
    // The same colours as the web dashboard: zones are one red, ramps are one hue each,
    // scaled to the 5th–95th percentile so one spike does not flatten the ride.
    val zoneColors = c.zones
    val drainColor = c.drain
    val drainRange = remember(d) { spread(d.drain) }
    val speedRange = remember(d) { spread(d.speed.map { v -> v?.takeIf { it > 0f } }) }
    val altRange = remember(d) { spread(d.alt) }
    // Lowest and highest gear used, not percentiles: every gear is a real value.
    val gearRange = remember(d) {
        val g = d.gear.filterNotNull()
        val lo = g.minOrNull() ?: 1f
        lo to (g.maxOrNull() ?: lo)
    }
    // One shade per gear, the same on the map, in the chart and in the time list.
    val gearColor = { g: Float ->
        val span = gearRange.second - gearRange.first
        ramp(if (span > 0f) (g - gearRange.first) / span else 0f, c.gearRamp)
    }
    val gearSecs = remember(d) { RideStats.gearSeconds(d.gear.map { it?.toInt() }, d.speed) }
    val perMi = r.doubleOrNull("battery_pct_per_km")?.let { Units.perDist(it) }
    // The color of a value of the picked channel, the same on the map and in the profile.
    val valueColor = { v: Float? ->
        val within = { range: Pair<Float, Float>, stops: List<Color> -> ramp((v!! - range.first) / (range.second - range.first), stops) }
        if (v == null) c.assist[0] else when (mode) {
            MapMode.ASSIST -> c.assist[0]
            MapMode.SPEED -> within(speedRange, c.speedRamp)
            MapMode.HR -> zoneOf(v, bounds)?.let { zoneColors[it] } ?: c.assist[0]
            MapMode.ELEVATION -> within(altRange, c.altRamp)
            MapMode.GEAR -> gearColor(v)
            MapMode.DRAIN -> within(drainRange, c.drainRamp)
        }
    }
    val profile = remember(d, mode) { d.profile(mode) }
    val zoneSecs = remember(d, bounds) { RideStats.movingSeconds(d.hr.map { v -> zoneOf(v, bounds)?.plus(1) }, d.speed) }
    val marks = insight?.marks.orEmpty()
    val marked = remember(marks, d) { BooleanArray(d.n).also { on -> marks.forEach { m -> for (i in m) if (i < on.size) on[i] = true } } }
    val mapHero: @Composable (Modifier) -> Unit = { mod ->
        Box(mod) {
            StreetMap(
                d.lat, d.lon, d.gps, colorKey = listOf(mode, bounds, c.dark, marks, AssistModes.custom),
                colorAt = { i -> if (marks.isNotEmpty() && !marked[i]) c.mute.copy(alpha = 0.35f) else if (mode == MapMode.ASSIST) AssistColors.of(d.assist.getOrNull(i)) else valueColor(d.channel(mode).getOrNull(i)) },
                sel = sel, onSelect = { sel = it }, oneFingerPan = pinned,
                modifier = Modifier.fillMaxSize(),
            )
            MapButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.align(Alignment.TopStart).padding(12.dp), onClick = onBack)
            Row(Modifier.align(Alignment.TopEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (d.modes.isNotEmpty()) ModePicker(mode, d.modes) { mode = it }
                MapButton(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    if (pinned) "Unpin the map" else "Pin the map while scrolling", tint = if (pinned) c.accent else c.ink) { pinned = !pinned }
            }
            when (mode) {
                MapMode.SPEED -> if (MapMode.SPEED in d.modes) GradientLegend("%.0f".format(speedRange.first), "%.0f %s".format(speedRange.second, Units.speedUnit), c.speedRamp, Modifier.align(Alignment.BottomEnd).padding(10.dp))
                MapMode.ELEVATION -> if (d.alt.any { it != null }) GradientLegend("%,d".format(altRange.first.toInt()), "%,d %s".format(altRange.second.toInt(), Units.elevUnit), c.altRamp,
                    Modifier.align(Alignment.BottomEnd).padding(10.dp))
                MapMode.GEAR -> if (d.gear.any { it != null }) GradientLegend("Gear ${gearRange.first.toInt()}", "${gearRange.second.toInt()}", c.gearRamp,
                    Modifier.align(Alignment.BottomEnd).padding(10.dp))
                MapMode.DRAIN -> if (d.drain.any { it != null }) GradientLegend("%.1f".format(drainRange.first), "%.1f %%/%s".format(drainRange.second, Units.distUnit), c.drainRamp,
                    Modifier.align(Alignment.BottomEnd).padding(10.dp))
                else -> Unit
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        // Pinned: the map stays above the scrolling content.
        if (pinned && hasMap) mapHero(Modifier.fillMaxWidth().height(260.dp))
        val scroll = rememberScrollState()
        // The profile has its own readout; the full one covers the top once the profile is scrolled away.
        var profileEnd by remember { mutableStateOf(0) }
        val profileGone by remember { derivedStateOf { scroll.value > profileEnd } }
        Box {
        Column(Modifier.verticalScroll(scroll)) {
            if (!hasMap) {
                // Without a map the picker still chooses what the chart shows.
                Bar("Ride", null, onBack) { if (d.modes.isNotEmpty()) ModePicker(mode, d.modes) { mode = it } }
            } else if (!pinned) {
                mapHero(Modifier.fillMaxWidth().height(240.dp))
            }
            RideHead(r, start)
            profile?.let { p ->
                Column(Modifier.onGloballyPositioned { profileEnd = (it.positionInParent().y + it.size.height * 0.6f).toInt() }) {
                    RideProfile(p, d, mode, bounds, valueColor, marks, sel, onSelect = { sel = it }, onClear = { sel = null })
                }
                when (mode) {
                    MapMode.ASSIST -> ModeShares(r, d, sel) { sel = it }
                    MapMode.HR -> ZoneShares(zoneSecs, bounds, zoneColors)
                    else -> Unit
                }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if ((mode == MapMode.HR && zoneSecs.isEmpty() && (hasMap || profile != null)) || (hasMap && mode == MapMode.ASSIST && profile == null)) RouteLegend(mode, bounds, zoneColors, d.assist)
                StatGrid(r)
                if (hasMap && mode == MapMode.DRAIN) Text(
                    "Battery drain per ${if (Units.metric) "km" else "mile"}, measured between the battery reading's 1% steps. Grey: before the first or after the last step.",
                    fontSize = 11.5.sp, color = c.mute,
                )

                insights?.let { points ->
                    RideInsightsCard(points, d.t, insight?.key) { pick ->
                        insight = pick
                        // The chart below shows what the point is about, and the map where it was.
                        when (pick?.chart) {
                            "drain" -> { series = Series.DRAIN; if (MapMode.DRAIN in d.modes) mode = MapMode.DRAIN }
                            "hr" -> { series = Series.HEART; if (MapMode.HR in d.modes) mode = MapMode.HR }
                            "cadence" -> { series = Series.CADENCE; if (MapMode.ELEVATION in d.modes) mode = MapMode.ELEVATION }
                            "power", "assist" -> { series = Series.POWER; if (MapMode.ASSIST in d.modes) mode = MapMode.ASSIST }
                        }
                    }
                } ?: Text("Comparing with earlier rides", fontSize = 12.5.sp, color = c.mute)

                val available = Series.entries.filter { s ->
                    when (s) {
                        Series.POWER -> d.motor.any { it != null } || d.rider.any { it != null }
                        Series.SPEED -> d.speed.any { it != null }
                        Series.HEART -> d.hr.any { it != null }
                        Series.ALTITUDE -> d.alt.any { it != null }
                        Series.CADENCE -> d.cadence.any { it != null }
                        Series.GEAR -> d.gear.any { it != null }
                        Series.BATTERY -> d.battery.any { it != null }
                        Series.DRAIN -> d.drain.any { it != null }
                        Series.TEMP -> d.temp.any { it != null }
                    }
                }
                if (available.isNotEmpty()) {
                    val shown = if (series in available) series else available.first()
                    SeriesTabs(available.map { it.label }, available.indexOf(shown)) { series = available[it] }
                    val pick = { i: Int -> sel = i }
                    when (shown) {
                        Series.POWER -> Chart("Power", "W", d.motor, d, sel, pick, marks = marks, color = c.motor, second = d.rider, secondColor = c.you,
                            legend = listOf("Motor" to c.motor, "Rider" to c.you))
                        Series.SPEED -> Chart("Speed", Units.speedUnit, d.speed, d, sel, pick, marks = marks, color = c.accent, digits = 1,
                            summary = listOfNotNull(
                                r.doubleOrNull("avg_speed_kmh")?.let { "avg %.1f".format(Units.speed(it)) },
                                r.doubleOrNull("max_speed_kmh")?.let { "max %.1f %s".format(Units.speed(it), Units.speedUnit) },
                            ).joinToString(" · ").ifBlank { null })
                        Series.HEART -> Chart("Heart rate", "bpm", d.hr, d, sel, pick, marks = marks, color = c.hr, zero = false,
                            extra = { i -> zoneOf(d.hr.getOrNull(i), bounds)?.let { "Z${it + 1}" } })
                        Series.ALTITUDE -> Chart("Elevation", Units.elevUnit, d.alt, d, sel, pick, marks = marks, color = c.alt, fill = true, zero = false)
                        Series.CADENCE -> Chart("Cadence", "rpm", d.cadence, d, sel, pick, marks = marks, color = c.ink2)
                        Series.GEAR -> Chart("Gear", "", d.gear, d, sel, pick, marks = marks, color = c.gear, bars = gearColor,
                            summary = gearSecs.maxByOrNull { it.value }?.let { "most used ${it.key}" } ?: "")
                        Series.BATTERY -> Chart("Battery", "%", d.battery, d, sel, pick, marks = marks, color = c.accent)
                        Series.DRAIN -> Chart("Battery drain", "%/${Units.distUnit}", d.drain, d, sel, pick, marks = marks, color = drainColor, fill = true, digits = 1,
                            summary = perMi?.let { "whole ride %.1f %%/%s".format(it, Units.distUnit) })
                        Series.TEMP -> Chart("Temperature", Units.tempUnit, d.temp, d, sel, pick, marks = marks, color = c.warn, zero = false, digits = 1)
                    }
                }
                if (d.n < 2 || MapMode.ELEVATION !in d.modes) AssistRibbon(r, d)
                GearTimes(gearSecs, gearColor)
                DrainStretches(d, drainColor) { sel = it }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(shape = AvxButtonShape, onClick = {
                        fitNote = null
                        scope.launch {
                            val f = LocalApi(context).fit(id.toLong())
                            if (f == null) fitNote = "The ride file could not be read."
                            else saveFit.launch(f.first)
                        }
                    }) { Text("Save as FIT file") }
                    OutlinedButton(shape = AvxButtonShape, onClick = { fitNote = null; askFile = "Save" }) { Text(if (mergedNumbers(r).size > 1) "Save ride files" else "Save ride file") }
                    OutlinedButton(shape = AvxButtonShape, onClick = { fitNote = null; askFile = "Share" }) { Text(if (mergedNumbers(r).size > 1) "Share ride files" else "Share ride file") }
                    MergeButtons(id, r) { sel = null; attempt++ }
                }
                askFile?.let { what -> AlertDialog(
                    onDismissRequest = { askFile = null },
                    title = { Text(if (mergedNumbers(r).size > 1) "$what ride files?" else "$what ride file?") },
                    text = { Text((if (mergedNumbers(r).size > 1) (if (what == "Save") "They are saved as one zip. " else "") + "Each file is one part of the ride" else "The file is the ride") + " as the bike recorded it (.proto). It includes the exact route with times, your heart rate if it was recorded, and the bike's serial number.") },
                    confirmButton = {
                        TextButton(onClick = {
                            askFile = null
                            scope.launch {
                                val f = LocalApi(context).raw(id.toLong())
                                if (f == null) fitNote = "The ride file could not be read."
                                else if (what == "Save") {
                                    (if (f.size > 1) saveZip else saveRaw).launch(LocalApi.oneFileName(f))
                                } else if (!withContext(Dispatchers.IO) { AppLog.shareFiles(context, "Share ride file", "application/octet-stream", f) }) {
                                    fitNote = "Could not open the share menu."
                                }
                            }
                        }) { Text(what) }
                    },
                    dismissButton = { TextButton(onClick = { askFile = null }) { Text("Cancel") } },
                ) }
                fitNote?.let { Text(it, fontSize = 12.sp, color = c.ink2) }
                if (hasMap) Text(
                    "Tap the route or drag across the profile or a chart to see that moment everywhere. Two fingers move the map. Map © OpenStreetMap contributors.",
                    fontSize = 11.5.sp, color = c.mute,
                )
                Spacer(Modifier.height(8.dp))
            }
        }
        sel?.let { if (profile == null || profileGone) Readout(d, it, bounds, zoneColors) { sel = null } }
        }
    }
}

// ---------------------------------------------------------------- pieces

/** Date, then the distance large with the moving time beside it. */
@Composable
private fun RideHead(r: JSONObject, start: Long?) {
    val c = Avx.c
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Row {
            Text(start?.let { "${Units.weekdayDate(it)}, ${Units.time(it)}" } ?: "Ride", fontSize = 14.sp, color = c.ink2, modifier = Modifier.weight(1f))
            (mergedNumbers(r).takeIf { it.size > 1 }?.let { n -> "#${n.first()} to ${n.last()}" } ?: r.intOrNull("ride_id")?.let { "#$it" })?.let { Text(it, fontSize = 12.sp, color = c.mute) }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
            val mi = r.doubleOrNull("distance_km")?.let { "%.1f".format(Units.dist(it)) }
            Text(mi ?: "—", style = AvxType.num(68, FontWeight.Bold), color = c.ink, modifier = Modifier.alignByBaseline())
            Text(Units.distUnit, fontSize = 24.sp, color = c.ink2, modifier = Modifier.padding(start = 4.dp).weight(1f).alignByBaseline())
            r.intOrNull("moving_time_s")?.let {
                Column(horizontalAlignment = Alignment.End) {
                    Text(hmm(it), style = AvxType.num(30, FontWeight.Bold), color = c.ink)
                    Text("moving", fontSize = 13.sp, color = c.ink2)
                }
            }
        }
    }
}

/**
 * What the map is colored by, over the distance and in the map's colors: heart rate by zone,
 * speed, gear, battery drain or elevation. Assist is a mode, not an amount, so it colors the
 * elevation. A tap or a sideways drag selects a moment; the two lines above say what the bike
 * did there.
 */
@Composable
private fun RideProfile(
    p: Profile, d: RideData, mode: MapMode, bounds: List<Int>, valueColor: (Float?) -> Color,
    marks: List<IntRange>, sel: Int?, onSelect: (Int) -> Unit, onClear: () -> Unit,
) {
    val c = Avx.c
    val known = remember(p) { p.values.filterNotNull() }
    if (known.isEmpty()) return
    // Speed and drain are read against zero; elevation and heart rate against their own lowest.
    // Gears start one below the lowest used, so that one still has a height. They come from the
    // readings: a gear used too briefly to fill a step still belongs on the scale.
    val gears = remember(d) { d.gear.filterNotNull() }
    val lo = when (mode) {
        MapMode.SPEED, MapMode.DRAIN -> minOf(0f, known.min())
        MapMode.GEAR -> gears.min() - 1f
        else -> known.min()
    }
    val hi = maxOf(if (mode == MapMode.GEAR) gears.max() else known.max(), lo + 1f)
    val elev = { v: Float -> "%,d %s".format(v.roundToInt(), Units.elevUnit) }
    val text = { v: Float ->
        when (mode) {
            MapMode.ASSIST, MapMode.ELEVATION -> elev(v)
            MapMode.SPEED -> "%.1f %s".format(v, Units.speedUnit)
            MapMode.HR -> "${v.roundToInt()} bpm"
            MapMode.GEAR -> "Gear ${v.roundToInt()}"
            MapMode.DRAIN -> "%.1f %%/%s".format(v, Units.distUnit)
        }
    }
    val title = when (mode) {
        MapMode.ASSIST -> "Elevation and assist"
        MapMode.HR -> "Heart rate"
        else -> mode.label
    }
    // From the readings themselves, so the highest here is the highest in the numbers below.
    val range = remember(p, mode, Units.metric) {
        val v = d.channel(mode).filterNotNull()
        // The unit once: "95 to 161 bpm". Gears have none, and the title says what they are: "3 to 11".
        if (mode == MapMode.GEAR) listOf(v.min(), v.max()).map { it.roundToInt() }.distinct().joinToString(" to ")
        else "${text(v.min()).substringBefore(' ')} to ${text(v.max())}"
    }
    val total = remember(d) { d.dist.lastOrNull { it != null } }
    // Both states are two lines high, so the page does not move when a point is picked.
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 14.dp).heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (sel == null) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                Text(range, fontSize = 13.sp, color = c.ink2)
            } else {
                val into = ((d.t.getOrNull(sel) ?: 0L) - (d.t.firstOrNull() ?: 0L)).toInt()
                Row {
                    Text(d.dist.getOrNull(sel)?.let { "At %.1f %s".format(it, Units.distUnit) } ?: "At ${hmm(into)}",
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                    if (mode == MapMode.ASSIST) d.assist.getOrNull(sel)?.let {
                        Text(AssistColors.name(it), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (it == 0) c.ink2 else AssistColors.of(it),
                            modifier = Modifier.padding(start = 10.dp))
                    }
                    else if (mode != MapMode.ELEVATION) {
                        val v = d.channel(mode).getOrNull(sel)
                        val zone = if (mode == MapMode.HR) zoneOf(v, bounds)?.let { " Z${it + 1}" }.orEmpty() else ""
                        Text(v?.let { text(it) + zone } ?: "—", fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            color = when (mode) { MapMode.HR -> c.hr; MapMode.SPEED -> c.accent; MapMode.GEAR -> c.gear; else -> c.drain },
                            modifier = Modifier.padding(start = 10.dp))
                    }
                    d.alt.getOrNull(sel)?.let { Text(elev(it), fontSize = 15.sp, color = c.ink2, modifier = Modifier.padding(start = 10.dp)) }
                }
                Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (mode != MapMode.SPEED) d.speed.getOrNull(sel)?.let { Text("%.0f %s".format(it, Units.speedUnit), fontSize = 13.sp, color = c.ink2, maxLines = 1) }
                    d.grade.getOrNull(sel)?.let { Text("${it.roundToInt()}% grade".replace("-", "−"), fontSize = 13.sp, color = c.ink2, maxLines = 1) }
                    d.rider.getOrNull(sel)?.let { Text("You ${it.roundToInt()} W", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.you, maxLines = 1) }
                    d.motor.getOrNull(sel)?.let { Text("Motor ${it.roundToInt()} W", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.motor, maxLines = 1) }
                }
            }
        }
        if (sel != null) IconButton(onClick = onClear) { Icon(Icons.Filled.Close, "Clear selection", tint = c.ink2) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp).height(170.dp)) {
        val wPx = constraints.maxWidth.toFloat()
        val pick = { x: Float -> onSelect(p.sampleAt((x / wPx).coerceIn(0f, 1f))) }
        val colors = remember(p, mode, bounds, c.dark, AssistModes.custom) {
            p.values.indices.map { i ->
                if (mode == MapMode.ASSIST) AssistColors.of(p.assist[i]) else valueColor(p.values[i])
            }
        }
        // Modes and zones fill in their own color; a ramp has a new shade in nearly every step, which
        // would fill as stripes, so those fill in one color.
        val fill = when (mode) {
            MapMode.ASSIST, MapMode.HR -> null
            MapMode.SPEED -> c.accent
            MapMode.ELEVATION -> c.alt
            MapMode.GEAR -> c.gear
            MapMode.DRAIN -> c.drain
        }
        // The chart itself is built once and kept: a drag only moves the cursor.
        // A shift is instant, so gears are drawn as steps: level across each part, then straight up or down.
        val steps = mode == MapMode.GEAR
        val chart = remember(p, colors, fill, lo, hi, steps) {
            Modifier.drawWithCache {
                val y = { v: Float -> profileY(v, lo, hi, size.height, density) }
                val dx = size.width / (if (steps) p.values.size else p.values.size - 1)
                val areas = mutableListOf<Pair<Path, Color>>()
                val lines = mutableListOf<Pair<Path, Color>>()
                val ground = Path()
                var from = 0
                // One stretch per run of the same color (gears: the same gear); a step without a reading ends it.
                for (i in 1..p.values.size) {
                    val same = i < p.values.size && p.values[i] != null && p.values[from] != null &&
                        (if (steps) p.values[i] == p.values[from] else colors[i] == colors[from])
                    if (same) continue
                    if (p.values[from] != null) {
                        // Up to the next stretch's first point, so neighbors touch.
                        val next = p.values.getOrNull(i)
                        val to = if (next != null || steps) i else i - 1
                        val line = Path()
                        line.moveTo(from * dx, y(p.values[from]!!))
                        if (steps) {
                            // The run is one gear, so it is level.
                            line.lineTo(to * dx, y(p.values[from]!!))
                            if (next != null) line.lineTo(to * dx, y(next))
                        } else for (k in from + 1..to) line.lineTo(k * dx, y(p.values[k]!!))
                        val area = Path().apply { addPath(line); lineTo(to * dx, size.height); lineTo(from * dx, size.height); close() }
                        if (fill == null) areas += area to colors[from].copy(alpha = 0.3f) else ground.addPath(area)
                        lines += line to colors[from]
                    }
                    from = i
                }
                if (fill != null) areas += ground to fill.copy(alpha = 0.2f)
                val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                onDrawBehind {
                    areas.forEach { (path, col) -> drawPath(path, col) }
                    lines.forEach { (path, col) -> drawPath(path, col, style = stroke) }
                }
            }
        }
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = "$title over the ride, $range" }
                .pointerInput(p, wPx) { detectTapGestures { pick(it.x) } }
                .pointerInput(p, wPx) { detectHorizontalDragGestures(onDragStart = { pick(it.x) }) { ch, _ -> ch.consume(); pick(ch.position.x) } }
                .then(chart),
        ) {
            val y = { v: Float -> profileY(v, lo, hi, size.height, density) }
            fadeOutside(marks, c.app.copy(alpha = 0.7f)) { p.at(it) * size.width }
            sel?.let { s ->
                val x = (p.at(s) * size.width).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                drawLine(c.ink, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx())
                p.values[(p.at(s) * p.values.size).toInt().coerceAtMost(p.values.lastIndex)]?.let {
                    drawCircle(c.app, 8.5.dp.toPx(), Offset(x, y(it)))
                    drawCircle(c.ink, 5.5.dp.toPx(), Offset(x, y(it)))
                }
            }
        }
    }
    if (total != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp)) {
        listOf(0f, 0.5f, 1f).forEachIndexed { j, f ->
            Text("%.1f %s".format(total * f, Units.distUnit), fontSize = 11.5.sp, color = c.mute, modifier = Modifier.weight(1f),
                textAlign = when (j) { 0 -> TextAlign.Start; 1 -> TextAlign.Center; else -> TextAlign.End })
        }
    }
}

/** Where [v] sits in the profile's height: 14 dp free above the highest value, 26 dp under the lowest. */
private fun profileY(v: Float, lo: Float, hi: Float, height: Float, density: Float): Float {
    val top = 14 * density
    val foot = 26 * density
    return height - foot - (v - lo) / (hi - lo) * (height - foot - top)
}

/**
 * The share of the ride and the time in each assist mode, in the profile's colors. Tapping a mode
 * selects where it was used: the start and end of its first stretch, then of the next ones.
 */
@Composable
private fun ModeShares(r: JSONObject, d: RideData, sel: Int?, onPick: (Int) -> Unit) {
    val c = Avx.c
    val secs = assistSeconds(r)
    if (secs.isEmpty()) return
    val total = secs.values.sum()
    var tapped by remember(d) { mutableStateOf<Int?>(null) }
    // A mode without a name shows its number, which needs a wider column.
    val perRow = if (secs.keys.all { it in 0..5 }) secs.size else 4
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 6.dp)) {
        secs.entries.chunked(perRow).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { (lvl, s) ->
                    val ends = remember(d, lvl) { RideStats.stretchEnds(d.assist, lvl) }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = ends.isNotEmpty(), onClickLabel = "Show in the chart", role = Role.Button) {
                                onPick(RideStats.nextStop(ends, sel.takeIf { tapped == lvl })!!)
                                tapped = lvl
                            }.padding(vertical = 8.dp),
                    ) {
                        Text(AssistColors.name(lvl), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (lvl == 0) c.ink2 else AssistColors.of(lvl), maxLines = 1)
                        Num(if (200 * s < total) "<1" else "%.0f".format(100.0 * s / total), 21, unit = "%", onBaseline = true)
                        Text(if (s < 60) "$s s" else Units.duration(s), fontSize = 11.5.sp, color = c.ink2, maxLines = 1)
                    }
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** The share of the moving time and the time in each heart-rate zone, with the zones' colors. */
@Composable
private fun ZoneShares(secs: Map<Int, Int>, bounds: List<Int>, zoneColors: List<Color>) {
    if (secs.isEmpty() || bounds.size < 4) return
    val c = Avx.c
    val total = secs.values.sum()
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp)) {
        zoneColors.forEachIndexed { i, col ->
            val s = secs[i + 1] ?: 0
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(col))
                    Text("Z${i + 1}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, modifier = Modifier.padding(start = 5.dp))
                }
                Num(if (s > 0 && 200 * s < total) "<1" else "%.0f".format(100.0 * s / total), 21, unit = "%", onBaseline = true)
                Text(if (s < 60) "$s s" else Units.duration(s), fontSize = 11.5.sp, color = c.ink2, maxLines = 1)
                Text(when (i) { 0 -> "<${bounds[0]}"; 4 -> "${bounds[3]}+"; else -> "${bounds[i - 1]}–${bounds[i] - 1}" },
                    fontSize = 11.5.sp, color = c.mute, maxLines = 1)
            }
        }
    }
}

/** Seconds per assist level, only the levels used, by level. */
private fun assistSeconds(r: JSONObject): Map<Int, Int> {
    val o = r.optJSONObject("assist_seconds")
        ?: r.optString("assist_seconds").takeIf { it.startsWith("{") }?.let { JSONObject(it) }
    return o?.let { obj ->
        obj.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to obj.optInt(k) } }
            .filter { it.second > 0 }.sortedBy { it.first }.toMap()
    }.orEmpty()
}

@Composable
private fun MapButton(icon: ImageVector, desc: String, modifier: Modifier = Modifier, tint: Color = Avx.c.ink, onClick: () -> Unit) {
    val c = Avx.c
    Box(
        modifier.minimumInteractiveComponentSize().size(40.dp).clip(CircleShape).background(c.panel).border(1.dp, c.line, CircleShape)
            .clickable(onClickLabel = desc, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = tint, modifier = Modifier.size(18.dp)) }
}

@Composable
private fun ModePicker(mode: MapMode, modes: List<MapMode>, onPick: (MapMode) -> Unit) {
    val c = Avx.c
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.minimumInteractiveComponentSize().height(40.dp).clip(RoundedCornerShape(20.dp)).background(c.panel).border(1.dp, c.line, RoundedCornerShape(20.dp))
                .clickable(onClickLabel = "Choose what the map and the chart show", role = Role.DropdownList) { open = true }.padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(mode.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
            Icon(Icons.Filled.ArrowDropDown, null, tint = c.ink2, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            modes.forEach { m ->
                DropdownMenuItem(text = { Text(m.label) }, onClick = { open = false; onPick(m) })
            }
        }
    }
}

@Composable
private fun GradientLegend(lo: String, hi: String, stops: List<Color>, modifier: Modifier) {
    val c = Avx.c
    Row(
        modifier.clip(RoundedCornerShape(8.dp)).background(c.panel).border(1.dp, c.line, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(lo, style = AvxType.mono, fontSize = 11.sp, color = c.ink2)
        Box(Modifier.padding(horizontal = 6.dp).size(width = 44.dp, height = 5.dp).clip(RoundedCornerShape(3.dp))
            .background(Brush.horizontalGradient(stops)))
        Text(hi, style = AvxType.mono, fontSize = 11.sp, color = c.ink2)
    }
}

@Composable
private fun SegChip(text: String, on: Boolean, onClick: () -> Unit) {
    val c = Avx.c
    Text(
        text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (on) c.app else c.ink2,
        modifier = Modifier.minimumInteractiveComponentSize().clip(AvxButtonShape).background(if (on) c.ink else Color.Transparent)
            .border(1.dp, if (on) c.ink else c.line, AvxButtonShape)
            .selectable(selected = on, role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

/** Six numbers in two rows: climb, battery, speed; your power, motor, heart rate. */
@Composable
private fun StatGrid(r: JSONObject) {
    val c = Avx.c
    fun whole(k: String) = r.doubleOrNull(k)?.roundToInt()
    val up = r.doubleOrNull("ascent_m")?.let { Units.elev(it).toInt() }
    val down = r.doubleOrNull("descent_m")?.let { Units.elev(it).toInt() }
    val b0 = r.intOrNull("battery_start"); val b1 = r.intOrNull("battery_end")
    val used = r.intOrNull("battery_used_pct") ?: if (b0 != null && b1 != null) b0 - b1 else null
    // Average use over the whole ride; left out when the battery did not go down.
    // The no-break characters keep it in one piece when a narrow screen needs a second line.
    val use = r.doubleOrNull("battery_pct_per_km")?.takeIf { it > 0 }?.let { "%.1f\u00A0%%/\u2060%s".format(Units.perDist(it), Units.distUnit) }
    val spd = r.doubleOrNull("avg_speed_kmh")?.let { Units.speed(it) }; val spdMax = r.doubleOrNull("max_speed_kmh")?.let { Units.speed(it) }
    val cells = listOf(
        Cell("Climbed", up?.let { "%,d".format(it) }, Units.elevUnit, down?.let { "%,d %s down".format(it, Units.elevUnit) }),
        Cell("Battery", used?.let { if (it < 0) "+${-it}" else "−$it" }, "%", if (b0 != null && b1 != null) listOfNotNull(r.intOrNull("battery_charged_pct")?.let { "$it%\u00A0charged" } ?: "$b0\u00A0to\u00A0$b1%", use).joinToString(" · ") else null,
            if (b1 != null && b1 <= 20) c.crit else c.ink),
        Cell("Average speed", spd?.let { "%.1f".format(it) }, Units.speedUnit, spdMax?.let { "max %.1f".format(it) }),
        Cell("You", whole("avg_rider_power_w")?.toString(), "W", whole("max_rider_power_w")?.let { "max %,d".format(it) }, c.you),
        Cell("Motor", whole("avg_motor_power_w")?.toString(), "W", whole("max_motor_power_w")?.let { "max %,d".format(it) }, c.motor),
        Cell("Heart rate", whole("avg_heart_rate")?.toString(), "bpm", r.intOrNull("max_heart_rate")?.let { "max $it" }, c.hr),
    )
    Column {
        cells.chunked(3).forEach { row ->
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            Row(Modifier.fillMaxWidth().padding(vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { cell ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Lbl(cell.label)
                        if (cell.value != null) Num(cell.value, 27, unit = cell.unit, color = cell.color ?: c.ink, onBaseline = true)
                        else Text("—", style = AvxType.num(27), color = c.mute)
                        Text(cell.sub ?: " ", fontSize = 11.5.sp, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private data class Cell(val label: String, val value: String?, val unit: String, val sub: String?, val color: Color? = null)

/** Values at the selected moment, in one compact bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Readout(d: RideData, i: Int, bounds: List<Int>, zoneColors: List<Color>, onClose: () -> Unit) {
    val c = Avx.c
    val t0 = d.t.firstOrNull() ?: 0L
    val ti = d.t.getOrNull(i) ?: t0
    val zone = zoneOf(d.hr.getOrNull(i), bounds)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp))
            .background(c.panel2).border(1.dp, c.line, RoundedCornerShape(14.dp))
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "${Units.time(ti * 1000)} · ${Units.duration((ti - t0).toInt())} in" +
                    (d.dist.getOrNull(i)?.let { " · %.2f %s".format(it, Units.distUnit) } ?: ""),
                style = AvxType.mono, color = c.ink2,
            )
            Spacer(Modifier.height(3.dp))
            // A fixed grid: one cell per value this ride has, each with its label, so the box
            // keeps the same size while the point moves (a missing reading shows "—").
            val cells = buildList<Triple<String, (Int) -> Pair<String, Color?>?, Boolean>> {
                add(Triple("Speed", { j: Int -> d.speed.getOrNull(j)?.let { "%.1f %s".format(it, Units.speedUnit) to null } }, d.speed.any { it != null }))
                add(Triple("Heart rate", { j: Int -> d.hr.getOrNull(j)?.let { hr -> val z = zoneOf(hr, bounds); "${hr.toInt()}" + (z?.let { " Z${it + 1}" } ?: "") to z?.let { zoneColors[it] } } }, d.hr.any { it != null }))
                add(Triple("Rider", { j: Int -> d.rider.getOrNull(j)?.let { "${it.toInt()} W" to c.you } }, d.rider.any { it != null }))
                add(Triple("Motor", { j: Int -> d.motor.getOrNull(j)?.let { "${it.toInt()} W" to c.motor } }, d.motor.any { it != null }))
                add(Triple("Elevation", { j: Int -> d.alt.getOrNull(j)?.let { "%,d %s".format(it.toInt(), Units.elevUnit) to null } }, d.alt.any { it != null }))
                add(Triple("Assist", { j: Int -> d.assist.getOrNull(j)?.let { AssistColors.name(it) to AssistColors.of(it) } }, d.assist.any { it != null }))
                add(Triple("Gear", { j: Int -> d.gear.getOrNull(j)?.let { "${it.toInt()}" to null } }, d.gear.any { it != null }))
                add(Triple("Battery", { j: Int -> d.battery.getOrNull(j)?.let { "${it.toInt()}%" to null } }, d.battery.any { it != null }))
                add(Triple("Drain", { j: Int -> d.drain.getOrNull(j)?.let { "%.1f %%/%s".format(it, Units.distUnit) to null } }, d.drain.any { it != null }))
            }.filter { it.third }
            cells.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    row.forEach { (label, value, _) ->
                        Column(Modifier.weight(1f)) {
                            Text(label, fontSize = 10.5.sp, color = c.mute, maxLines = 1)
                            val v = value(i)
                            Val(v?.first ?: "—", v?.second)
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Clear selection", tint = c.ink2) }
    }
}

@Composable
private fun Val(text: String, dot: Color? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, style = AvxType.num(15), color = Avx.c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteLegend(mode: MapMode, bounds: List<Int>, zoneColors: List<Color>, assist: List<Int?>) {
    val items: List<Pair<String, Color>> = when (mode) {
        MapMode.HR -> if (bounds.size < 4) listOf("No zones set" to AssistColors.Off) else listOf(
            "Z1 <${bounds[0]}" to zoneColors[0], "Z2" to zoneColors[1], "Z3" to zoneColors[2],
            "Z4" to zoneColors[3], "Z5 ${bounds[3]}+" to zoneColors[4],
        )
        else -> (listOf(0, 1, 2, 3, 4, 5) + assist.filterNotNull().filter { it > 5 }.distinct().sorted()).map { AssistColors.name(it) to AssistColors.of(it) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEach { (n, col) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(col))
                Spacer(Modifier.width(4.dp))
                Text(n, style = AvxType.mono, color = Avx.c.ink2)
            }
        }
    }
}

/** Assist level along the ride as a ribbon, then the time in each mode. */
@Composable
private fun AssistRibbon(r: JSONObject, d: RideData) {
    val c = Avx.c
    val secs = assistSeconds(r)
    val hasSamples = d.assist.any { it != null }
    if (secs.isEmpty() && !hasSamples) return
    val total = secs.values.sum().coerceAtLeast(1)
    Panel(padding = 12.dp) {
        if (hasSamples) {
            val runs = remember(d) {
                val out = mutableListOf<Triple<Int, Int, Int?>>()     // from, to, level
                var s = 0
                for (i in 1..d.assist.size) {
                    if (i == d.assist.size || d.assist[i] != d.assist[s]) { out += Triple(s, i, d.assist[s]); s = i }
                }
                out
            }
            val n = d.assist.size.toFloat()
            Canvas(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
                runs.forEach { (a, b, lvl) ->
                    drawRect(AssistColors.of(lvl), Offset(size.width * a / n, 0f),
                        Size(size.width * (b - a) / n + 0.5f, size.height))
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
                secs.forEach { (lvl, s) -> Box(Modifier.weight(s.toFloat().coerceAtLeast(1f)).fillMaxHeight().background(AssistColors.of(lvl))) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
            val top = secs.maxByOrNull { it.value }
            Text(
                top?.let { "Assist · %.1f%% %s".format(100.0 * it.value / total, AssistColors.name(it.key)) } ?: "Assist",
                style = AvxType.mono, fontSize = 11.sp, color = c.mute, modifier = Modifier.weight(1f),
            )
            if (d.n > 1) Text("0:00 → ${hmm((d.t.last() - d.t.first()).toInt())}", style = AvxType.mono, fontSize = 11.sp, color = c.mute)
        }
        if (secs.size > 1) {
            Spacer(Modifier.height(6.dp))
            secs.entries.sortedByDescending { it.value }.forEach { (lvl, s) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(AssistColors.of(lvl)))
                    Spacer(Modifier.width(8.dp))
                    Text(AssistColors.name(lvl), fontSize = 13.sp, color = c.ink, modifier = Modifier.weight(1f))
                    Text("${100 * s / total}%", style = AvxType.mono, color = c.ink2)
                    Text(Units.duration(s), style = AvxType.mono, color = c.ink2, modifier = Modifier.width(84.dp), textAlign = TextAlign.End)
                }
            }
        }
    }
}

/** Moving time in each gear, easiest first. */
@Composable
private fun GearTimes(secs: Map<Int, Int>, color: (Float) -> Color) {
    if (secs.isEmpty()) return
    val c = Avx.c
    val total = secs.values.sum()
    val top = secs.values.max()
    Panel(padding = 12.dp) {
        Row(verticalAlignment = Alignment.Bottom) {
            Lbl("Time in gear", Modifier.weight(1f))
            Text("moving time", style = AvxType.mono, fontSize = 11.sp, color = c.mute)
        }
        Spacer(Modifier.height(6.dp))
        secs.forEach { (g, s) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$g", style = AvxType.mono, color = c.ink, modifier = Modifier.width(26.dp))
                Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(c.panel2)) {
                    Box(Modifier.fillMaxWidth(s.toFloat() / top).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(color(g.toFloat())))
                }
                Text(if (200 * s < total) "<1%" else "%.0f%%".format(100.0 * s / total), style = AvxType.mono, color = c.ink2,
                    modifier = Modifier.width(48.dp), textAlign = TextAlign.End)
                Text(if (s < 60) "$s s" else Units.duration(s), style = AvxType.mono, color = c.ink2, modifier = Modifier.width(84.dp), textAlign = TextAlign.End)
            }
        }
    }
}

/**
 * A line chart over the whole ride sharing the selected sample [sel]:
 * horizontal drags select (vertical scrolling still works), the cursor shows where
 * the selection is and the line above the chart its values.
 */
@Composable
private fun Chart(
    title: String, unit: String, values: List<Float?>, d: RideData, sel: Int?, onSelect: (Int) -> Unit, color: Color,
    fill: Boolean = false, zero: Boolean = true, digits: Int = 0,
    second: List<Float?>? = null, secondColor: Color = Color.Unspecified,
    legend: List<Pair<String, Color>> = emptyList(), extra: (Int) -> String? = { null },
    summary: String? = null,
    /** Parts to show at full strength, the rest faded; empty for no fading. */
    marks: List<IntRange> = emptyList(),
    /** Draws solid blocks from zero in this color per value, for whole-number states such as the gear. */
    bars: ((Float) -> Color)? = null,
) {
    val c = Avx.c
    val n = d.n
    // Kept between redraws: dragging the selection redraws the chart on every touch event.
    val known = remember(values, second) { values.filterNotNull().ifEmpty { second?.filterNotNull().orEmpty() } }
    if (known.isEmpty() || n < 2) return
    val t0 = d.t.first()
    val elapsed = { i: Int -> ((d.t.getOrNull(i) ?: t0) - t0).toInt() }
    val solid = bars != null
    val a = remember(values, solid) { if (solid) Buckets.mostUsed(values, 300) else Buckets.average(values, 300) }
    val b = remember(second) { second?.let { Buckets.average(it, 300) } }
    // A gear used too briefly to get its own bar still belongs on the scale.
    val all = (a + (b ?: emptyList())).filterNotNull() + (if (solid) listOf(known.max()) else emptyList())
    val lo = if (zero) minOf(0f, all.min()) else all.min()
    val hi = all.max().let { if (it - lo < 1f) lo + 1f else it }
    val grid = c.line
    val label = c.mute
    val cursor = c.ink
    val edge = c.app
    // The scale labels sit on top of the bars, so there they get a backing.
    val backing = if (bars != null) Modifier.clip(RoundedCornerShape(4.dp)).background(edge.copy(alpha = 0.8f)).padding(horizontal = 3.dp) else Modifier
    val fmt = { v: Float -> if (digits == 0) "%,d".format(v.roundToInt()) else "%.${digits}f".format(v) }
    Panel(padding = 12.dp) {
        Row(verticalAlignment = Alignment.Bottom) {
            Lbl(title, Modifier.weight(1f))
            // The selected moment is read out here and not at the cursor, where it would cover the line.
            val picked = sel?.let { s ->
                buildList {
                    val v2 = second?.getOrNull(s)
                    add(values.getOrNull(s)?.let { "${fmt(it)} $unit".trim() } ?: "—")
                    if (v2 != null) add("rider ${fmt(v2)}" + if (values.getOrNull(s) == null) " $unit" else "")
                    extra(s)?.let { add(it) }
                    add(hmm(elapsed(s)))
                }.joinToString(" · ")
            }
            Text(picked ?: summary ?: "avg ${fmt(known.average().toFloat())} · max ${fmt(known.max())} $unit",
                style = AvxType.mono, color = if (picked != null) c.ink else c.ink2, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
        }
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().height(150.dp)) {
            val wPx = constraints.maxWidth.toFloat()
            val idxAt = { x: Float -> ((x / wPx).coerceIn(0f, 1f) * (n - 1)).roundToInt() }
            val spoken = "$title over the ride, " + (summary ?: "average ${fmt(known.average().toFloat())}, maximum ${fmt(known.max())} $unit")
            Canvas(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = spoken }
                    .pointerInput(n) { detectTapGestures { onSelect(idxAt(it.x)) } }
                    .pointerInput(n) {
                        detectHorizontalDragGestures(onDragStart = { onSelect(idxAt(it.x)) }) { ch, _ -> onSelect(idxAt(ch.position.x)) }
                    },
            ) {
                val yOf = { v: Float -> size.height * (1 - (v - lo) / (hi - lo)) }
                listOf(0f, 0.5f, 1f).forEach { f ->
                    val y = size.height * (1 - f)
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                }
                fun line(s: List<Float?>, col: Color, area: Boolean) {
                    val dx = size.width / (s.size - 1).coerceAtLeast(1)
                    // A missing sample (a stop, a dropped sensor) ends the line: each unbroken run
                    // is drawn on its own, so a gap shows as a gap and not as a straight bridge.
                    val stroke = Path()
                    val fillPath = Path()
                    var runStart = -1f
                    var lastX = 0f
                    fun closeRun() {
                        if (runStart < 0f) return
                        fillPath.lineTo(lastX, size.height); fillPath.lineTo(runStart, size.height); fillPath.close()
                        runStart = -1f
                    }
                    s.forEachIndexed { i, v ->
                        if (v == null) { closeRun(); return@forEachIndexed }
                        val x = i * dx
                        val y = yOf(v)
                        if (runStart < 0f) { stroke.moveTo(x, y); fillPath.moveTo(x, y); runStart = x }
                        else { stroke.lineTo(x, y); fillPath.lineTo(x, y) }
                        lastX = x
                    }
                    closeRun()
                    if (area) drawPath(fillPath, col.copy(alpha = 0.18f))
                    drawPath(stroke, col, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round))
                }
                if (bars != null) {
                    // One block per unbroken run of the same value.
                    // Edges lie halfway between samples, so a bar covers the moments a tap on it selects.
                    val edgeX = { i: Int ->
                        ((Buckets.start(i, n, a.size) - 0.5f) / (n - 1) * size.width).coerceIn(0f, size.width)
                    }
                    var from = 0
                    for (i in 1..a.size) {
                        if (i < a.size && a[i] == a[from]) continue
                        a[from]?.let { v ->
                            drawRect(bars(v), Offset(edgeX(from), yOf(v)), Size(edgeX(i) - edgeX(from) + 0.5f, size.height - yOf(v)))
                        }
                        from = i
                    }
                } else line(a, color, fill)
                if (b != null) line(b, secondColor, false)
                fadeOutside(marks, c.panel.copy(alpha = 0.7f)) { it.toFloat() / (n - 1) * size.width }
                sel?.let { s ->
                    val x = s.toFloat() / (n - 1) * size.width
                    // A brief peak can lie above the averaged line's scale; its dot stays inside the chart.
                    val dotY = { v: Float -> yOf(v).coerceIn(0f, size.height) }
                    // Over solid bars the line and dot need a dark (or light) edge to stand out.
                    if (bars != null) drawLine(edge, Offset(x, 0f), Offset(x, size.height), strokeWidth = 4.dp.toPx())
                    drawLine(cursor.copy(alpha = if (bars != null) 1f else 0.6f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                    if (bars != null) values.getOrNull(s)?.let { v -> drawCircle(edge, 6.5.dp.toPx(), Offset(x, dotY(v))) }
                    values.getOrNull(s)?.let { v -> drawCircle(color, 4.5.dp.toPx(), Offset(x, dotY(v))) }
                    second?.getOrNull(s)?.let { v -> drawCircle(secondColor, 4.5.dp.toPx(), Offset(x, dotY(v))) }
                }
            }
            Text("${fmt(hi)} $unit".trim(), style = AvxType.mono, fontSize = 11.sp, color = label, modifier = Modifier.align(Alignment.TopEnd).then(backing))
            Text(fmt(lo), style = AvxType.mono, fontSize = 11.sp, color = label, modifier = Modifier.align(Alignment.BottomEnd).then(backing))
        }
        // X axis: elapsed time and distance at five even marks.
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEachIndexed { j, f ->
                val i = (f * (n - 1)).roundToInt()
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = when (j) { 0 -> Alignment.Start; 4 -> Alignment.End; else -> Alignment.CenterHorizontally },
                ) {
                    Text(hmm(elapsed(i)), style = AvxType.mono, fontSize = 11.sp, color = label)
                    d.dist.getOrNull(i)?.let { Text("%.1f %s".format(it, Units.distUnit), style = AvxType.mono, fontSize = 11.sp, color = label) }
                }
            }
        }
        if (legend.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                legend.forEach { (nm, col) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(width = 12.dp, height = 3.dp).background(col))
                        Spacer(Modifier.width(4.dp))
                        Text(nm, style = AvxType.mono, color = label)
                    }
                }
            }
        }
    }
}

/**
 * Battery use by stretch: the stretches of about a mile with the highest and
 * lowest use. Tapping one puts the selection (map dot, chart cursor) in its middle.
 */
@Composable
private fun DrainStretches(d: RideData, drainColor: Color, onPick: (Int) -> Unit) {
    val c = Avx.c
    val st = d.stretches
    if (st.size < 2) return
    val byRate = st.sortedByDescending { it.perMi }
    val nHungry = minOf(3, (st.size + 1) / 2)
    val hungry = byRate.take(nHungry)
    val thrifty = byRate.drop(nHungry).reversed().take(3)
    Panel(padding = 12.dp) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("Battery use by stretch", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.ink, modifier = Modifier.weight(1f))
            Text(if (Units.metric) "≈ 1.6 km each · ±1%" else "≈ 1 mi each · ±1%", style = AvxType.mono, fontSize = 11.sp, color = c.mute)
        }
        listOf("Highest use" to hungry, "Lowest use" to thrifty).forEach { (title, rows) ->
            if (rows.isEmpty()) return@forEach
            Spacer(Modifier.height(8.dp))
            Lbl(title)
            rows.forEach { x ->
                val bits = listOfNotNull(
                    "${x.drop}% used",
                    x.grade?.let { "%+.1f%% grade".format(it) },
                    x.assist?.let { AssistColors.name(it) },
                    x.motor?.let { "motor ${it.roundToInt()} W" },
                )
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable(onClickLabel = "Show on the map") { onPick((x.i0 + x.i1) / 2) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.width(64.dp)) {
                        Text("%.1f".format(x.perMi), style = AvxType.num(18, FontWeight.SemiBold), color = drainColor)
                        Text("%/${Units.distUnit}", style = AvxType.mono, fontSize = 11.sp, color = c.mute)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("%.1f–%.1f %s · %s–%s".format(x.mi0, x.mi1, Units.distUnit, hm(x.t0), hm(x.t1)), fontSize = 13.sp, color = c.ink)
                        Text(bits.joinToString(" · "), fontSize = 11.5.sp, color = c.ink2)
                    }
                }
            }
        }
    }
}

private fun hm(s: Int) = "%d:%02d".format(s / 3600, (s % 3600) / 60)

/**
 * The chart picker: plain labels in a row that scrolls sideways, the chosen
 * one in full colour with a short accent bar under it, over a hairline.
 */
@Composable
private fun SeriesTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val c = Avx.c
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(1.dp).background(c.line))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            labels.forEachIndexed { i, label ->
                val on = i == selected
                Column(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = androidx.compose.ui.semantics.Role.Tab) { onSelect(i) }
                        .padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        label, fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (on) c.ink else c.ink2, modifier = Modifier.padding(top = 10.dp, bottom = 9.dp),
                    )
                    Box(Modifier.width(24.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(if (on) c.accent else Color.Transparent))
                }
            }
        }
    }
}
