package io.github.pr0zak.avinoxsync

import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.graphics.lerp
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * Home: the battery first (big number, ten cells, a range estimate from your
 * own rides), one row of actions (Sync now, Power, Setup) with the sync
 * status under it, then the last ride and miles per week.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    m: BikeModel,
    onRides: () -> Unit,
    onRide: (Int) -> Unit,
    onSuspension: () -> Unit,
    onSettings: () -> Unit,
    onLive: () -> Unit,
) {
    val context = LocalContext.current
    PullToRefreshBox(isRefreshing = m.refreshing, onRefresh = { m.refresh() }, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val name = runCatching { BikeBle.bondedBike(context)?.name }.getOrNull()
            AppHead("ZevoSync", name ?: "No paired bike") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    DisplayToggles()
                    BikeStatus(m)
                }
            }

            BatteryHero(m)
            ActionRow(m, onSuspension)
            SyncLine(m)
            if (m.reach == BikeBle.Reach.ON || (BuildConfig.DEBUG && LiveRide.demo)) {
                Panel(Modifier.clickable(onClickLabel = "Open live ride") { onLive() }, padding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Live ride", color = Avx.c.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("Speed, gear, cadence and power", color = Avx.c.ink2, fontSize = 12.sp)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Avx.c.ink2)
                    }
                }
            }

            val rel = m.release
            if (Updater.isNewer(rel) && rel != null) {
                Panel(Modifier.clickable { onSettings() }, padding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Version ${rel.version} is available", color = Avx.c.accent, fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Avx.c.ink2)
                    }
                }
            }

            val rides = m.rides
            rides?.firstOrNull()?.let { LastRideCard(it, m.lastTrack, onRides) { onRide(it.optInt("id")) } }
            if (rides != null && rides.isEmpty()) {
                Panel {
                    Text("No rides yet", color = Avx.c.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Turn the bike on near the phone, then tap Sync now.",
                        color = Avx.c.ink2, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            if (rides == null && m.ridesLoaded) {
                Panel {
                    Text("Could not read the rides on this phone", color = Avx.c.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { m.refresh() }, modifier = Modifier.padding(top = 4.dp)) { Text("Try again") }
                }
            }
            if (!rides.isNullOrEmpty()) WeeksCard(rides, m.now)

            Text(
                "ZevoSync ${Updater.installedVersion}",
                style = AvxType.mono, color = Avx.c.mute, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- battery

/** The bike's lowest value while charging is 60 s, which it also sends at the limit, so no time is shown for it. */
internal fun chargingText(leftS: Int): String {
    if (leftS <= 60) return "Charging"
    val min = (leftS + 30) / 60
    return if (min < 60) "Charging · $min min left" else "Charging · ${min / 60} h ${min % 60} min left"
}

/** The battery level's color, blending smoothly: green above 45%, to amber by 30%, to red by 15%. */
internal fun batteryColor(pct: Int?, c: AvxColors): Color = when {
    pct == null -> c.mute
    pct >= 45 -> c.accent
    pct >= 30 -> lerp(c.warn, c.accent, (pct - 30) / 15f)
    pct >= 15 -> lerp(c.crit, c.warn, (pct - 15) / 15f)
    else -> c.crit
}

@Composable
private fun BatteryHero(m: BikeModel) {
    val c = Avx.c
    val b = m.battery()
    val live = m.live
    val pct = b.pct
    val charging = live?.charging == true
    // The bike does not report a connected charger while it is not charging, so only the level is known.
    val limit = live?.chargeLimit?.takeIf { it in 1..100 }
    val atLimit = live != null && !live.charging && limit != null && live.batteryPct >= limit
    val ppm = m.pctPerMile()
    val levelTarget = if (pct != null && charging) c.accent else batteryColor(pct, c)
    val level by androidx.compose.animation.animateColorAsState(levelTarget, tween(600), label = "level")
    // The bike is on and not charging.
    val draining = live != null && !live.charging && !atLimit
    val still = rememberReduceMotion()
    val pulse = rememberInfiniteTransition(label = "pulse")
    val glowA = pulse.animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "glow")
    val glow = if (still) 1f else glowA.value
    // While charging, the card glows green and pulses slowly.
    val glowing = charging
    val halo = if (!glowing) 0f else if (still) 0.6f else 0.3f + 0.7f * glowA.value
    Box(
        Modifier.fillMaxWidth()
            .drawBehind {
                if (halo > 0f) {
                    val rad = 22.dp.toPx()
                    for (k in 0..8) {
                        val grow = k * 1.5f * density
                        drawRoundRect(
                            ChargeGreen.copy(alpha = halo * 0.42f * (1f - k / 9f) * (1f - k / 9f)),
                            topLeft = Offset(-grow, -grow), size = Size(size.width + grow * 2, size.height + grow * 2),
                            cornerRadius = CornerRadius(rad + grow), style = Stroke(1.6f * density),
                        )
                    }
                }
            }
            .clip(RoundedCornerShape(22.dp)).background(c.panel)
            .border(if (halo > 0f) 1.5.dp else 1.dp, if (halo > 0f) lerp(c.line, ChargeGreen, 0.5f + 0.5f * halo) else c.line, RoundedCornerShape(22.dp))
            .topo(c.topo, 3),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (b.live) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(c.accent.copy(alpha = glow)))
                    Spacer(Modifier.width(6.dp))
                }
                Lbl(b.line, Modifier.weight(1f), color = if (b.live) c.accent else c.ink2)
                if (live?.charging == true) Icon(Icons.Filled.Bolt, "Charging", tint = ChargeGreen, modifier = Modifier.size(18.dp))
            }
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 10.dp)) {
                Text(
                    pct?.toString() ?: "--", style = AvxType.num(76, FontWeight.Bold),
                    color = if (b.live || pct != null) c.ink else c.ink2, modifier = Modifier.alignByBaseline(),
                )
                Text("%", style = AvxType.num(26), color = c.ink2, modifier = Modifier.alignByBaseline().padding(start = 2.dp))
                Spacer(Modifier.weight(1f))
                if (pct != null && ppm != null && !charging) {
                    Column(horizontalAlignment = Alignment.End, modifier = Modifier.alignByBaseline()) {
                        Num("≈%.0f".format(pct / ppm), 24, unit = Units.distUnit)
                        Text("estimate at average use", fontSize = 11.5.sp, color = c.mute)
                    }
                }
            }
            Cells(pct, level, charging, draining, live?.chargeLimit, Modifier.padding(top = 10.dp, bottom = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (note, noteCol) = when {
                    charging -> chargingText(live?.chargeLeftS ?: 0) to ChargeGreen
                    atLimit -> "At or above max charge ($limit%)" to c.accent
                    pct == null -> "" to c.mute
                    pct <= 20 -> "Battery very low" to c.crit
                    pct <= 35 -> "Battery low" to c.warn
                    else -> "" to c.mute
                }
                Text(note, color = noteCol, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (ppm != null) Text("%.1f%% per %s avg".format(ppm, Units.distUnit), fontSize = 12.sp, color = c.ink2)
            }
            if (live != null) {
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    TempTag("Battery", Units.tempText(live.tempB))
                    TempTag("Drive unit", Units.tempText(live.tempA))
                    TempTag("Assist", live.assist, AssistColors.of(live.assist))
                }
            }
            if (live?.chargeLimit != null) {
                Spacer(Modifier.height(10.dp))
                Lbl("Max charge")
                ChargeSlider(BikeBle.CHARGE_LIMITS, m.pendingLimit ?: live.chargeLimit, enabled = m.busy == null) { m.setLimit(it) }
            }
        }
    }
}

/**
 * Ten battery cells. While charging (the old app's look, moved from its ring to the cells):
 * the charged cells turn charging green, deep at the start and bright at the level, with a
 * crackling current line and a flickering spark at the level; the stretch still to charge, up to the
 * max, fills in green in a loop. With Remove animations on, only the green cells are drawn.
 * While the bike is on and draining, a soft light runs from the level back to the start
 * and the cell at the level dims and brightens.
 */
@Composable
internal fun Cells(
    pct: Int?, color: Color, charging: Boolean, draining: Boolean, limit: Int?, modifier: Modifier,
    height: androidx.compose.ui.unit.Dp = 18.dp,
) {
    val c = Avx.c
    val shown by animateFloatAsState((pct ?: 0) / 100f, tween(700), label = "cells")
    val still = rememberReduceMotion()
    val loop = rememberInfiniteTransition(label = "cells")
    val fillA = loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1700, easing = FastOutSlowInEasing)), label = "fill")
    val fill = if (still) 1f else fillA.value
    // A counter that ticks ~14 times a second to redraw the crackle and the spark.
    val drainA = loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "drain")
    val breathA = loop.animateFloat(0.45f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "breath")
    val crackleA = loop.animateFloat(0f, 1000f, infiniteRepeatable(tween(70_000, easing = LinearEasing)), label = "crackle")
    val ink = c.ink
    val spoken = buildString {
        append(if (pct != null) "Battery $pct%" else "Battery not known")
        if (charging) append(", charging")
        if (limit != null) append(", charges to $limit%")
    }
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = spoken }) {
        val gap = 3.dp.toPx()
        val w = (size.width - gap * 9) / 10
        val h = size.height
        val r = CornerRadius(3.dp.toPx())
        val target = ((limit ?: 100).coerceAtLeast((pct ?: 0) + 3).coerceAtMost(100)) / 100f
        fun xOf(v: Float): Float {
            val cell = (v * 10f).coerceIn(0f, 10f)
            val i = cell.toInt().coerceAtMost(9)
            return i * (w + gap) + w * (cell - i)
        }
        val level = xOf(shown)
        val chargedBrush = androidx.compose.ui.graphics.Brush.horizontalGradient(
            0f to ChargeGreenDeep, 1f to ChargeGreen, startX = 0f, endX = level.coerceAtLeast(1f),
        )
        val upTo = shown + (target - shown) * fill
        for (i in 0 until 10) {
            val x = i * (w + gap)
            drawRoundRect(c.panel2, Offset(x, 0f), Size(w, h), r)
            drawRoundRect(c.line, Offset(x, 0f), Size(w, h), r, style = Stroke(1.dp.toPx()))
            val lo = i / 10f
            val f = ((shown - lo) * 10f).coerceIn(0f, 1f)
            if (charging) {
                // The stretch still to charge fills toward the max, then starts again.
                val g = ((upTo - lo) * 10f).coerceIn(0f, 1f)
                if (g > f) drawRoundRect(ChargeGreen.copy(alpha = 0.45f * (1f - fill * 0.6f)), Offset(x + w * f, 0f), Size(w * (g - f), h), r)
                if (f > 0f) {
                    for (k in 1..3) {
                        val gr = k * 1.5f * density
                        drawRoundRect(ChargeGreen.copy(alpha = 0.16f * (1f - k / 4f)), Offset(x - gr, -gr), Size(w * f + gr * 2, h + gr * 2), CornerRadius(r.x + gr))
                    }
                    drawRoundRect(chargedBrush, Offset(x, 0f), Size(w * f, h), r)
                }
            } else if (f > 0f) {
                // While draining, the cell at the level breathes.
                val edgeCell = draining && !still && f < 1f || draining && !still && f >= 1f && shown - lo < 0.1001f
                drawRoundRect(if (edgeCell) color.copy(alpha = breathA.value) else color, Offset(x, 0f), Size(w * f, h), r)
            }
        }
        if (draining && !still && !charging && level > 8.dp.toPx()) {
            // Draining: a soft band of light runs from the level back to the start.
            val bw = 46.dp.toPx()
            val cx = level - (level + bw) * drainA.value
            val band = androidx.compose.ui.graphics.Brush.horizontalGradient(
                0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.32f), 1f to Color.Transparent,
                startX = cx - bw / 2f, endX = cx + bw / 2f,
            )
            for (i in 0 until 10) {
                val x = i * (w + gap)
                val f = ((shown - i / 10f) * 10f).coerceIn(0f, 1f)
                if (f > 0f) drawRoundRect(band, Offset(x, 0f), Size(w * f, h), r)
            }
        }
        if (charging && !still && level > 6.dp.toPx()) {
            val crackle = crackleA.value.toLong()
            // Crackling current: a jagged line through the charged cells.
            run {
                val rnd = java.util.Random(crackle)
                val path = androidx.compose.ui.graphics.Path()
                var x = 2.dp.toPx()
                path.moveTo(x, h / 2f)
                while (x < level - 2.dp.toPx()) {
                    x = (x + 3.dp.toPx() + rnd.nextFloat() * 4.dp.toPx()).coerceAtMost(level - 2.dp.toPx())
                    path.lineTo(x, h / 2f + (rnd.nextFloat() - 0.5f) * h * 0.55f)
                }
                drawPath(path, ChargeGreenLight.copy(alpha = 0.35f), style = Stroke(h * 0.3f, cap = StrokeCap.Round))
                drawPath(path, Color.White.copy(alpha = 0.55f), style = Stroke(1.2.dp.toPx(), cap = StrokeCap.Round))
            }
            // Spark at the level: a flickering burst with a few flying sparks.
            run {
                val rnd = java.util.Random(crackle * 31)
                val flick = 0.6f + 0.4f * rnd.nextFloat()
                val tip = Offset(level, h / 2f)
                val sr = h * 1.1f
                drawCircle(
                    androidx.compose.ui.graphics.Brush.radialGradient(
                        0f to Color.White.copy(alpha = 0.9f * flick), 0.35f to ChargeGreenLight.copy(alpha = 0.6f * flick),
                        1f to Color.Transparent, center = tip, radius = sr,
                    ),
                    radius = sr, center = tip,
                )
                repeat(4) {
                    val ang = rnd.nextFloat() * 6.283f
                    val len = h * (0.5f + rnd.nextFloat() * 0.7f)
                    val end = Offset(tip.x + len * kotlin.math.cos(ang), tip.y + len * kotlin.math.sin(ang))
                    drawLine(ChargeGreenLight.copy(alpha = 0.8f * flick), tip, end, strokeWidth = 1.3.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }
        if (limit != null) {
            // The max-charge setting as a tick through the cells.
            val x = xOf(limit / 100f)
            drawLine(ink, Offset(x, -2.dp.toPx()), Offset(x, h + 2.dp.toPx()), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

/** Charging colours (the old app used electric blue; green since 2026-12-11). */
private val ChargeGreen = Color(0xFF3FD69A)
private val ChargeGreenDeep = Color(0xFF16805A)
private val ChargeGreenLight = Color(0xFFB4F7D9)

@Composable
private fun TempTag(label: String, value: String, dot: Color? = null) {
    Column {
        Lbl(label)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dot != null) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(5.dp))
            }
            Text(value, style = AvxType.num(17), color = Avx.c.ink)
        }
    }
}

// ---------------------------------------------------------------- actions

@Composable
private fun ActionRow(m: BikeModel, onSuspension: () -> Unit) {
    val c = Avx.c
    val st = m.state
    val bikeOn = st?.reach == BikeBle.Reach.ON
    val syncing = m.isSyncing
    val enabled = m.busy == null && st != null
    Row(Modifier.fillMaxWidth().height(62.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Sync now: green only once the bike has been seen on. Disabled while
        // checking or busy; greyed while off or away, where a tap still
        // explains or offers power on.
        val primary = bikeOn || syncing
        Row(
            Modifier.weight(1.5f).fillMaxSize().alpha(if (enabled || syncing) 1f else 0.5f)
                .clip(RoundedCornerShape(14.dp))
                .background(if (primary) c.accent else c.panel2)
                .then(if (primary) Modifier else Modifier.border(1.dp, c.line, RoundedCornerShape(14.dp)))
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Sync now") { m.onSyncTap() }
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            val fg = if (primary) c.accentInk else c.ink2
            if (syncing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = fg)
            else Icon(Icons.Filled.Sync, null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (syncing) (m.busy ?: "Syncing…") else "Sync now", color = fg, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        PowerKey(
            state = st?.reach,
            busy = m.busy?.startsWith("Powering") == true,
            poweringOn = m.busy == "Powering on…",
            enabled = enabled,
            modifier = Modifier.weight(1f),
            onClick = { m.onPowerTap() },
        )
        val s = m.suspension
        ActionKey(
            label = "Setup",
            sub = when {
                s == null -> null
                s.profile == null -> "custom"
                s.changes == 0 -> "matches"
                else -> "${s.changes} changed"
            },
            subColor = if (s != null && s.profile != null && s.changes > 0) c.warn else c.mute,
            modifier = Modifier.weight(1f),
            onClick = onSuspension,
        ) { tint -> Icon(painterResource(R.drawable.ic_suspension), "Suspension setup", tint = tint, modifier = Modifier.size(20.dp)) }
    }
}

/** A secondary key in the action row: icon, label, a small status under it. */
@Composable
private fun ActionKey(
    label: String, sub: String?, modifier: Modifier, subColor: Color = Avx.c.mute,
    tint: Color = Avx.c.ink, border: Color = Avx.c.line, background: Color = Avx.c.panel2,
    enabled: Boolean = true, onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    Column(
        modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(background)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        icon(tint)
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
        if (sub != null) Text(sub, fontSize = 11.sp, color = subColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The power key: mint and glowing when the bike is on, plain when off, faded
 * when out of range; blinking while a power command runs.
 */
@Composable
private fun PowerKey(
    state: BikeBle.Reach?, busy: Boolean, poweringOn: Boolean, enabled: Boolean,
    modifier: Modifier, onClick: () -> Unit,
) {
    val c = Avx.c
    val on = state == BikeBle.Reach.ON
    val away = state == null || state == BikeBle.Reach.AWAY
    val still = rememberReduceMotion()
    val pulse = rememberInfiniteTransition(label = "key")
    val glowA = pulse.animateFloat(0.45f, 0.9f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "keyglow")
    val blinkA = pulse.animateFloat(0.15f, 1f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "blink")
    val glow = if (still) 0.9f else glowA.value
    val blink = if (still) 1f else blinkA.value
    if (busy) {
        val col = if (poweringOn) c.accent else c.warn
        ActionKey(
            "Power", if (poweringOn) "powering on…" else "powering off…", modifier, subColor = col,
            tint = col.copy(alpha = 0.35f + 0.65f * blink), border = col.copy(alpha = blink),
            background = col.copy(alpha = 0.06f + 0.10f * blink), enabled = false, onClick = {},
        ) { t -> Icon(Icons.Filled.PowerSettingsNew, if (poweringOn) "Powering on" else "Powering off", tint = t, modifier = Modifier.size(20.dp)) }
        return
    }
    ActionKey(
        "Power",
        when (state) { null -> "checking"; BikeBle.Reach.ON -> "bike on"; BikeBle.Reach.OFF -> "bike off"; else -> "not nearby" },
        modifier.then(if (on) Modifier.drawBehind {
            drawRoundRect(c.accent.copy(alpha = 0.18f * glow), cornerRadius = CornerRadius(14.dp.toPx()),
                style = Stroke(6.dp.toPx()))
        } else Modifier),
        subColor = if (on) c.accent else c.mute,
        tint = when { on -> c.accent; away -> c.ink2.copy(alpha = 0.5f); else -> c.ink },
        border = if (on) c.accent.copy(alpha = 0.5f + glow * 0.4f) else c.line,
        background = if (on) c.accentSoft else c.panel2,
        enabled = enabled,
        onClick = onClick,
    ) { t -> Icon(Icons.Filled.PowerSettingsNew, if (on) "Power off" else "Power on", tint = t, modifier = Modifier.size(20.dp)) }
}

// ---------------------------------------------------------------- sync status

/** One line: a status dot, the gist of the last sync, how long ago; tap for the full text. */
@Composable
private fun SyncLine(m: BikeModel) {
    val c = Avx.c
    if (m.isSyncing) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = c.accent)
            Spacer(Modifier.width(8.dp))
            Text(m.busy ?: "Syncing…", fontSize = 12.sp, color = c.accent, maxLines = 2)
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    // The result and its time come from the same place: the background worker
    // writes both to prefs, and m.last (read here so this line redraws when it
    // changes) can still hold the text from before that sync finished.
    val full = m.last.let { m.prefs.lastResult }
    val at = m.prefs.lastSyncAt
    val bikeOn = m.reach == BikeBle.Reach.ON
    val msg = full.substringAfter(" — ")
    val bikeMsg = bikePart(msg)
    val isOff = bikeMsg == "bike: off"
    val isAway = bikeMsg == "bike: not nearby"
    val isUnchecked = bikeMsg == "bike: not checked"
    val isFailed = full.contains("Error") || full.contains("Could not") || full.contains("failed") ||
        listOf("bluetooth permission needed", "bluetooth is off",
            "bike: no paired bike", "bike: busy").any { msg.contains(it, ignoreCase = true) } ||
        (bikeMsg != null && !isBikeNonError(bikeMsg))
    // Only the bike's state to report: no new rides and no failure.
    val bikeStateOnly = (isOff || isAway || isUnchecked) && !isFailed && uploadedCount(msg) == 0
    // The previous check saw the bike off, but the live connection confirms it is on now.
    val bikeOnNow = bikeOn && bikeStateOnly
    val dot = when {
        isFailed -> c.warn
        bikeOnNow -> c.good
        bikeStateOnly -> c.mute
        at == 0L -> if (bikeOn) c.good else c.mute
        else -> c.good
    }
    val parts = buildList {
        if (at == 0L) {
            if (bikeOn) add("Bike connected")
            add("Not synced yet")
        } else add(if (bikeOnNow) "Bike connected" else shortResult(full, bikeOn = bikeOn))
        when {
            at == 0L -> {}
            bikeOnNow -> add("ready to sync")
            bikeStateOnly || isFailed -> add("checked ${ago(at, m.now)}")
            else -> add("synced ${ago(at, m.now)}")
        }
        m.rides?.let { add("${it.size} ${if (it.size == 1) "ride" else "rides"} on this phone") }
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Show sync details") { open = !open }
            .padding(horizontal = 4.dp, vertical = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(8.dp))
            Text(parts.joinToString(" · "), fontSize = 12.sp, color = c.ink2, maxLines = if (open) 3 else 1,
                overflow = TextOverflow.Ellipsis)
        }
        if (open) {
            Text(
                if (bikeOnNow) "Connected over Bluetooth" else msg.ifBlank { "Not synced yet" },
                fontSize = 12.sp, color = c.mute, modifier = Modifier.padding(start = 15.dp, top = 2.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- rides

@Composable
private fun LastRideCard(r: JSONObject, track: List<Pair<Double, Double>>, onAll: () -> Unit, onOpen: () -> Unit) {
    val c = Avx.c
    val start = rideStartMs(r)
    Panel(padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // A ride from the last 36 hours is the post-ride moment: mark it new.
            val fresh = start != null && System.currentTimeMillis() - start < 36 * 3_600_000L
            Lbl(if (fresh) "New ride, ${Units.weekdayDate(start!!)}" else "Last ride, ${start?.let { Units.weekdayDate(it) } ?: "—"}",
                Modifier.weight(1f), color = if (fresh) c.accent else c.ink2)
            Text("All rides", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onAll).padding(horizontal = 8.dp, vertical = 8.dp))
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Open ride", onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (track.size > 1) {
                MiniRoute(track, Modifier.size(86.dp))
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Num(r.doubleOrNull("distance_km")?.let { "%.1f".format(Units.dist(it)) } ?: "—", 30, unit = Units.distUnit, weight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    val secs = r.intOrNull("moving_time_s")
                    val ft = r.doubleOrNull("ascent_m")?.let { Units.elev(it).toInt() }
                    val b0 = r.intOrNull("battery_start"); val b1 = r.intOrNull("battery_end")
                    MiniStat(secs?.let { hmm(it) } ?: "—", "moving", Modifier.weight(1f))
                    MiniStat(ft?.let { "%,d".format(it) } ?: "—", "${Units.elevUnit} up", Modifier.weight(1f))
                    MiniStat(
                        if (b0 != null && b1 != null) (if (b1 > b0) "+${b1 - b0}" else "−${b0 - b1}") else "—", "% batt", Modifier.weight(1f),
                        color = if (b1 != null && b1 <= 20) c.crit else c.ink,
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniStat(value: String, label: String, modifier: Modifier, color: Color = Avx.c.ink) {
    Column(modifier) {
        Text(value, style = AvxType.num(20), color = color, maxLines = 1)
        Lbl(label)
    }
}

/** Miles per week for the last ten weeks (this week in mint). */
@Composable
private fun WeeksCard(rides: List<JSONObject>, now: Long) {
    val c = Avx.c
    val zone = ZoneId.systemDefault()
    val thisWeek = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val weeks: List<Pair<LocalDate, Double>> = remember(rides, thisWeek, Units.metric) {
        val starts = (9 downTo 0).map { thisWeek.minusWeeks(it.toLong()) }
        val miles = DoubleArray(10)
        rides.forEach { r ->
            val ms = rideStartMs(r) ?: return@forEach
            val wk = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val i = starts.indexOf(wk)
            if (i >= 0) miles[i] += Units.dist(r.optDouble("distance_km", 0.0))
        }
        starts.zip(miles.toList())
    }
    val max = weeks.maxOf { it.second }.coerceAtLeast(1.0)
    Panel(padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Lbl(if (Units.metric) "Kilometers per week" else "Miles per week", Modifier.weight(1f))
            Text("last 10 · %.1f %s this week".format(weeks.last().second, Units.distUnit), style = AvxType.mono, color = c.mute)
        }
        val spoken = (if (Units.metric) "Kilometers" else "Miles") + " per week, oldest first: " + weeks.joinToString(", ") { "%.0f".format(it.second) }
        Canvas(Modifier.fillMaxWidth().height(58.dp).padding(top = 8.dp).semantics { contentDescription = spoken }) {
            val bw = size.width / 10
            val base = size.height - 1.dp.toPx()
            weeks.forEachIndexed { i, (_, mi) ->
                val h = (mi / max * (base - 2.dp.toPx())).toFloat().coerceAtLeast(1.5.dp.toPx())
                val x = i * bw + 3.dp.toPx()
                val last = i == weeks.lastIndex
                val r = CornerRadius(2.dp.toPx())
                drawRoundRect(if (last) c.accent else c.panel2, Offset(x, base - h), Size(bw - 6.dp.toPx(), h), r)
                if (!last) drawRoundRect(c.line, Offset(x, base - h), Size(bw - 6.dp.toPx(), h), r, style = Stroke(1.dp.toPx()))
            }
            drawLine(c.line, Offset(0f, base), Offset(size.width, base), strokeWidth = 1.dp.toPx())
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            Text(weeks.first().first.let { "%s %d".format(it.month.name.take(3).lowercase().replaceFirstChar { ch -> ch.uppercase() }, it.dayOfMonth) },
                style = AvxType.mono, fontSize = 11.sp, color = c.mute, modifier = Modifier.weight(1f))
            Text("this week", style = AvxType.mono, fontSize = 11.sp, color = c.mute)
        }
    }
}
