package io.github.pr0zak.avinoxsync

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pr0zak.avinoxsync.ride.Buckets
import io.github.pr0zak.avinoxsync.ride.RideStats
import org.json.JSONObject
import kotlin.math.roundToInt

// ---------------------------------------------------------------- data

/** The ride's per-sample channels in display units; null = no reading. */
private class RideData(r: JSONObject) {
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
    val temp = f("temperature_c") { Units.temp(it.toFloat()).toDouble() }
    val dist = f("distance_km") { Units.dist(it) }
    val assist: List<Int?> = s.optJSONArray("assist")?.let { a -> (0 until a.length()).map { if (a.isNull(it)) null else a.optInt(it) } } ?: emptyList()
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

private data class Stretch(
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

private enum class MapMode(val label: String) { SPEED("Speed"), ASSIST("Assist"), HR("Heart rate zone"), ELEVATION("Elevation"), GEAR("Gear"), DRAIN("Battery drain") }

/** The charts the chip row switches between. */
private enum class Series(val label: String) {
    POWER("Power"), SPEED("Speed"), HEART("Heart rate"), ALTITUDE("Elevation"),
    CADENCE("Cadence"), GEAR("Gear"), BATTERY("Battery"), DRAIN("Battery drain"), TEMP("Drive unit"),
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
 * One ride: the map on top (coloured by speed, assist, heart-rate zone or
 * elevation), six numbers, one chart picked with chips, and the assist
 * ribbon. The map, the chart and the readout share one selected moment.
 */
@Composable
fun RideScreen(id: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val c = Avx.c
    var ride by remember { mutableStateOf<JSONObject?>(null) }
    var data by remember { mutableStateOf<RideData?>(null) }
    var bounds by remember { mutableStateOf<List<Int>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var sel by remember { mutableStateOf<Int?>(null) }
    var mode by remember { mutableStateOf(MapMode.SPEED) }
    var series by remember { mutableStateOf(Series.POWER) }
    var pinned by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var fit by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var fitNote by remember { mutableStateOf<String?>(null) }
    val saveFit = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.ant.fit")) { uri ->
        val f = fit
        if (uri == null || f == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(f.second) } != null }.getOrDefault(false)
            }
            fitNote = if (ok) "Saved ${f.first}." else "Could not write the file."
        }
    }
    LaunchedEffect(id, attempt) {
        failed = false
        ride = Syncer.fetchRide(context, id)
        data = ride?.let { RideData(it) }
        failed = ride == null
        data?.let { d -> if (d.speed.all { it == null }) mode = MapMode.ASSIST }
        bounds = Syncer.fetchHrBounds(context)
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
    val mapHero: @Composable (Modifier) -> Unit = { mod ->
        Box(mod) {
            StreetMap(
                d.lat, d.lon, d.gps, colorKey = Triple(mode, bounds, c.dark),
                colorAt = { i ->
                    when (mode) {
                        MapMode.ASSIST -> AssistColors.of(d.assist.getOrNull(i))
                        MapMode.SPEED -> d.speed.getOrNull(i)?.let { ramp((it - speedRange.first) / (speedRange.second - speedRange.first), c.speedRamp) } ?: c.assist[0]
                        MapMode.HR -> zoneOf(d.hr.getOrNull(i), bounds)?.let { zoneColors[it] } ?: c.assist[0]
                        MapMode.ELEVATION -> d.alt.getOrNull(i)?.let { ramp((it - altRange.first) / (altRange.second - altRange.first), c.altRamp) } ?: c.assist[0]
                        MapMode.GEAR -> d.gear.getOrNull(i)?.let(gearColor) ?: c.assist[0]
                        MapMode.DRAIN -> d.drain.getOrNull(i)?.let {
                            ramp((it - drainRange.first) / (drainRange.second - drainRange.first), c.drainRamp)
                        } ?: c.assist[0]
                    }
                },
                sel = sel, onSelect = { sel = it }, oneFingerPan = pinned,
                modifier = Modifier.fillMaxSize(),
            )
            MapButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.align(Alignment.TopStart).padding(12.dp), onClick = onBack)
            Row(Modifier.align(Alignment.TopEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ModePicker(mode) { mode = it }
                MapButton(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    if (pinned) "Unpin the map" else "Pin the map while scrolling", tint = if (pinned) c.accent else c.ink) { pinned = !pinned }
            }
            when (mode) {
                MapMode.SPEED -> GradientLegend("%.0f".format(speedRange.first), "%.0f %s".format(speedRange.second, Units.speedUnit), c.speedRamp, Modifier.align(Alignment.BottomEnd).padding(10.dp))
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
        // The readout stays put above the scrolling content while a point is selected.
        sel?.let { Readout(d, it, bounds, zoneColors) { sel = null } }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (!hasMap) {
                Bar("Ride", null, onBack)
            } else if (!pinned) {
                mapHero(Modifier.fillMaxWidth().height(240.dp))
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasMap && (mode == MapMode.ASSIST || mode == MapMode.HR)) RouteLegend(mode, bounds, zoneColors)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        start?.let { "${Units.weekdayDate(it)} · ${Units.time(it)}" } ?: "Ride",
                        style = AvxType.num(19, FontWeight.Bold), color = c.ink, modifier = Modifier.weight(1f),
                    )
                    r.intOrNull("ride_id")?.let { Text("#$it", style = AvxType.mono, fontSize = 11.5.sp, color = c.mute) }
                }
                StatGrid(r, perMi, drainColor)
                if (hasMap && mode == MapMode.DRAIN) Text(
                    "Battery drain per ${if (Units.metric) "km" else "mile"}, measured between the battery reading's 1% steps. Grey: before the first or after the last step.",
                    fontSize = 11.5.sp, color = c.mute,
                )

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
                        Series.POWER -> Chart("Power", "W", d.motor, d, sel, pick, c.motor, second = d.rider, secondColor = c.you,
                            legend = listOf("Motor" to c.motor, "Rider" to c.you))
                        Series.SPEED -> Chart("Speed", Units.speedUnit, d.speed, d, sel, pick, c.accent, digits = 1,
                            summary = listOfNotNull(
                                r.doubleOrNull("avg_speed_kmh")?.let { "avg %.1f".format(Units.speed(it)) },
                                r.doubleOrNull("max_speed_kmh")?.let { "max %.1f %s".format(Units.speed(it), Units.speedUnit) },
                            ).joinToString(" · ").ifBlank { null })
                        Series.HEART -> Chart("Heart rate", "bpm", d.hr, d, sel, pick, c.hr, zero = false,
                            extra = { i -> zoneOf(d.hr.getOrNull(i), bounds)?.let { "Z${it + 1}" } })
                        Series.ALTITUDE -> Chart("Elevation", Units.elevUnit, d.alt, d, sel, pick, c.alt, fill = true, zero = false)
                        Series.CADENCE -> Chart("Cadence", "rpm", d.cadence, d, sel, pick, c.ink2)
                        Series.GEAR -> Chart("Gear", "", d.gear, d, sel, pick, c.gear, bars = gearColor,
                            summary = gearSecs.maxByOrNull { it.value }?.let { "most used ${it.key}" } ?: "")
                        Series.BATTERY -> Chart("Battery", "%", d.battery, d, sel, pick, c.accent)
                        Series.DRAIN -> Chart("Battery drain", "%/${Units.distUnit}", d.drain, d, sel, pick, drainColor, fill = true, digits = 1,
                            summary = perMi?.let { "whole ride %.1f %%/%s".format(it, Units.distUnit) })
                        Series.TEMP -> Chart("Drive unit temperature", Units.tempUnit, d.temp, d, sel, pick, c.warn, zero = false)
                    }
                }
                AssistRibbon(r, d)
                GearTimes(gearSecs, gearColor)
                DrainStretches(d, drainColor) { sel = it }
                OutlinedButton(shape = AvxButtonShape, onClick = {
                    fitNote = null
                    scope.launch {
                        val f = LocalApi(context).fit(id.toLong())
                        if (f == null) fitNote = "The ride file could not be read."
                        else { fit = f; saveFit.launch(f.first) }
                    }
                }) { Text("Save as FIT file") }
                fitNote?.let { Text(it, fontSize = 12.sp, color = c.ink2) }
                if (hasMap) Text(
                    "Tap the route or drag across the chart to see that moment everywhere. Two fingers move the map. Map © OpenStreetMap contributors.",
                    fontSize = 11.5.sp, color = c.mute,
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

// ---------------------------------------------------------------- pieces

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
private fun ModePicker(mode: MapMode, onPick: (MapMode) -> Unit) {
    val c = Avx.c
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.minimumInteractiveComponentSize().height(40.dp).clip(RoundedCornerShape(20.dp)).background(c.panel).border(1.dp, c.line, RoundedCornerShape(20.dp))
                .clickable(onClickLabel = "Color the route by", role = Role.DropdownList) { open = true }.padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(mode.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
            Icon(Icons.Filled.ArrowDropDown, null, tint = c.ink2, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MapMode.entries.forEach { m ->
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

/** Nine numbers in a 3×3 grid: distance, climb, speed; battery, battery per mile, heart rate; your power, motor, cadence. */
@Composable
private fun StatGrid(r: JSONObject, perMi: Double?, drainColor: Color) {
    val c = Avx.c
    val mi = r.doubleOrNull("distance_km")?.let { Units.dist(it) }
    val moving = r.intOrNull("moving_time_s")
    val up = r.doubleOrNull("ascent_m")?.let { Units.elev(it).toInt() }
    val down = r.doubleOrNull("descent_m")?.let { Units.elev(it).toInt() }
    val b0 = r.intOrNull("battery_start"); val b1 = r.intOrNull("battery_end")
    val you = r.doubleOrNull("avg_rider_power_w")?.roundToInt(); val youMax = r.doubleOrNull("max_rider_power_w")?.roundToInt()
    val mot = r.doubleOrNull("avg_motor_power_w")?.roundToInt(); val motMax = r.doubleOrNull("max_motor_power_w")?.roundToInt()
    val hr = r.doubleOrNull("avg_heart_rate")?.roundToInt(); val hrMax = r.intOrNull("max_heart_rate")
    val spd = r.doubleOrNull("avg_speed_kmh")?.let { Units.speed(it) }; val spdMax = r.doubleOrNull("max_speed_kmh")?.let { Units.speed(it) }
    val cad = r.doubleOrNull("avg_cadence")?.roundToInt()
    val cells = listOf(
        Cell("Distance", mi?.let { "%.1f".format(it) }, Units.distUnit, moving?.let { "${Units.duration(it)} moving" }),
        Cell("Climb", up?.let { "%,d".format(it) }, Units.elevUnit, down?.let { "%,d %s down".format(it, Units.elevUnit) }),
        Cell("Speed", spd?.let { "%.1f".format(it) }, Units.speedUnit, spdMax?.let { "max %.1f".format(it) }),
        Cell("Battery", if (b0 != null && b1 != null) (if (b1 > b0) "+${b1 - b0}" else "−${b0 - b1}") else null, "%", if (b0 != null && b1 != null) "$b0 → $b1%" else null,
            if (b1 != null && b1 <= 20) c.crit else c.ink),
        Cell(if (Units.metric) "Per km" else "Per mile", perMi?.let { "%.1f".format(it) }, "%", "battery, whole ride", drainColor),
        Cell("Heart rate", hr?.toString(), "bpm", hrMax?.let { "max $it" }),
        Cell("Rider", you?.toString(), "W", youMax?.let { "max %,d W".format(it) }, c.you),
        Cell("Motor", mot?.toString(), "W", motMax?.let { "max %,d W".format(it) }, c.motor),
        Cell("Cadence", cad?.toString(), "rpm", if (cad != null) "while pedaling" else null),
    )
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, c.line, RoundedCornerShape(14.dp)).background(c.line),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        cells.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                row.forEach { cell ->
                    Column(Modifier.weight(1f).fillMaxHeight().background(c.panel).padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Lbl(cell.label)
                        if (cell.value != null) Num(cell.value, 21, unit = cell.unit, color = cell.color ?: c.ink)
                        else Text("—", style = AvxType.num(21), color = c.mute)
                        Text(cell.sub ?: " ", fontSize = 11.sp, color = c.mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun RouteLegend(mode: MapMode, bounds: List<Int>, zoneColors: List<Color>) {
    val items: List<Pair<String, Color>> = when (mode) {
        MapMode.HR -> if (bounds.size < 4) listOf("No zones set" to AssistColors.Off) else listOf(
            "Z1 <${bounds[0]}" to zoneColors[0], "Z2" to zoneColors[1], "Z3" to zoneColors[2],
            "Z4" to zoneColors[3], "Z5 ${bounds[3]}+" to zoneColors[4],
        )
        else -> listOf(0, 1, 2, 3, 4, 5).map { AssistColors.name(it) to AssistColors.of(it) }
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
    val o = r.optJSONObject("assist_seconds")
        ?: r.optString("assist_seconds").takeIf { it.startsWith("{") }?.let { JSONObject(it) }
    val secs = o?.let { obj ->
        obj.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to obj.optInt(k) } }
            .filter { it.second > 0 }.sortedBy { it.first }.toMap()
    }.orEmpty()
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
            val levels = c.assist
            Canvas(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
                runs.forEach { (a, b, lvl) ->
                    drawRect(levels[if (lvl != null && lvl in 1..5) lvl else 0], Offset(size.width * a / n, 0f),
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
 * horizontal drags select (vertical scrolling still works), the cursor and a
 * value bubble show where the selection is.
 */
@Composable
private fun Chart(
    title: String, unit: String, values: List<Float?>, d: RideData, sel: Int?, onSelect: (Int) -> Unit, color: Color,
    fill: Boolean = false, zero: Boolean = true, digits: Int = 0,
    second: List<Float?>? = null, secondColor: Color = Color.Unspecified,
    legend: List<Pair<String, Color>> = emptyList(), extra: (Int) -> String? = { null },
    summary: String? = null,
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
            Text(summary ?: "avg ${fmt(known.average().toFloat())} · max ${fmt(known.max())} $unit",
                style = AvxType.mono, color = c.ink2)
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
            // Value bubble at the cursor.
            sel?.let { s ->
                val v = values.getOrNull(s)
                val v2 = second?.getOrNull(s)
                if (v != null || v2 != null) {
                    val text = buildString {
                        if (v != null) append(if (bars != null) "$title ${fmt(v)}" else "${fmt(v)} $unit")
                        if (v2 != null) append(if (isEmpty()) "rider ${fmt(v2)} $unit" else " · rider ${fmt(v2)}")
                        extra(s)?.let { append(" · $it") }
                        append("\n${hmm(elapsed(s))}")
                        d.dist.getOrNull(s)?.let { append(" · %.1f %s".format(it, Units.distUnit)) }
                        if (bars == null) d.gear.getOrNull(s)?.let { append(" · gear ${it.toInt()}") }
                    }
                    val xDp = maxWidth * (s.toFloat() / (n - 1))
                    val bw = minOf(200.dp, maxWidth)
                    val left = (xDp - bw / 2).coerceIn(0.dp, maxWidth - bw)
                    Box(Modifier.offset(x = left).width(bw), contentAlignment = Alignment.TopCenter) {
                        Text(
                            text, style = AvxType.num(14), textAlign = TextAlign.Center, color = c.app,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(cursor.copy(alpha = 0.92f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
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
