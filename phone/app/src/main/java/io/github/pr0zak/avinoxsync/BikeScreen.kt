package io.github.pr0zak.avinoxsync

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Bike: the live ride view, odometer and identity, the suspension at a glance, and power behind a press-and-hold. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BikeScreen(m: BikeModel, onLive: () -> Unit, onSuspension: () -> Unit) {
    val c = Avx.c
    val context = LocalContext.current
    PullToRefreshBox(isRefreshing = m.refreshing, onRefresh = { m.refresh() }, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AppHead("Bike") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DisplayToggles()
                BikeStatus(m)
            }
        }

            LiveRideCard(bikeOn = m.reach == BikeBle.Reach.ON || (BuildConfig.DEBUG && LiveRide.demo), m.busy, onLive)

            val latest = m.latest
            val last = latest?.optJSONObject("last_ride")
            Panel {
                Lbl("Drive unit odometer")
                // From the bike while it is on; from the last ride otherwise.
                val odo = m.live?.odometerM?.let { it / 1000.0 } ?: latest?.doubleOrNull("odometer_km")
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(odo?.let { "%,.1f".format(Units.dist(it)) } ?: "—", style = AvxType.num(44, FontWeight.Bold), color = c.ink)
                    Text(" ${Units.distUnit}", fontSize = 15.sp, color = c.ink2, modifier = Modifier.padding(bottom = 8.dp))
                }
                Spacer(Modifier.height(6.dp))
                val name = runCatching { BikeBle.bondedBike(context)?.name }.getOrNull()
                val rows = buildList<Triple<String, String, Color?>> {
                    latest?.optString("serial")?.takeIf { it.isNotBlank() }?.let { add(Triple("Serial", it, null)) }
                    add(Triple("Paired as", name ?: "No paired bike", null))
                    last?.intOrNull("battery_end")?.let { add(Triple("Battery at last ride end", "$it%", if (it <= 20) c.crit else null)) }
                    m.live?.let { add(Triple("Battery now", "${it.batteryPct}%", c.accent)) }
                    m.live?.heartRateMonitor?.let { add(Triple("Heart rate monitor", if (it) "Connected" else "Not connected", null)) }
                    m.rides?.let { add(Triple("Rides stored", "${it.size}", null)) }
                }
                rows.forEachIndexed { i, (k, v, col) ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
                    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(k, fontSize = 13.sp, color = c.ink2, modifier = Modifier.weight(1f))
                        Text(v, style = AvxType.num(15), color = col ?: c.ink)
                    }
                }
            }

            m.live?.let { BatteryCard(it) }

            SuspensionCard(m.suspension, onSuspension)

            HoldPower(m)
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** Battery health and charge cycles, and the bike's own range estimate in each assist mode. Only while the bike is on. */
@Composable
private fun BatteryCard(l: BikeBle.Live) {
    val c = Avx.c
    if (l.batteryHealth == null && l.ranges.isEmpty()) return
    Panel {
        if (l.batteryHealth != null) {
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Lbl("Battery health")
                    Num("${l.batteryHealth}", 28, unit = "%")
                }
                if (l.chargeCycles != null) Column(Modifier.weight(1f)) {
                    Lbl("Charge cycles")
                    Num("${l.chargeCycles}", 28)
                }
            }
        }
        if (l.ranges.isNotEmpty()) {
            if (l.batteryHealth != null) Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(1.dp).background(c.line))
            Lbl("Range estimate from the bike")
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                l.ranges.forEach { r ->
                    Column(Modifier.weight(1f)) {
                        Text(r.mode, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AssistColors.of(r.mode))
                        Num("%.0f".format(Units.dist(r.nowKm.toDouble())), 24, unit = Units.distUnit)
                        Text("Full: %.0f".format(Units.dist(r.fullKm.toDouble())), fontSize = 11.5.sp, color = c.ink2)
                    }
                }
            }
        }
    }
}

/** Opens the live ride view. Always listed; it opens only while the bike is on and not used by a sync or command. */
@Composable
private fun LiveRideCard(bikeOn: Boolean, busy: String?, onOpen: () -> Unit) {
    val c = Avx.c
    val on = bikeOn && busy == null
    Panel(Modifier.clickable(enabled = on, onClickLabel = "Open live ride", onClick = onOpen)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Live ride", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (on) c.ink else c.mute)
                Text(if (on) "Speed, gear, battery and power" else if (busy != null) "Busy · $busy" else "Available while the bike is on", fontSize = 12.sp,
                    color = if (on) c.ink2 else c.mute)
            }
            if (on) Text("Open →", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.accent)
        }
    }
}

@Composable
private fun SuspensionCard(s: SuspensionSummary?, onOpen: () -> Unit) {
    val c = Avx.c
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.panel).border(1.dp, c.line, RoundedCornerShape(18.dp))
            .clickable(onClickLabel = "Open dial setup", onClick = onOpen).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Lbl("Suspension", Modifier.weight(1f))
            when {
                s == null -> Unit
                s.profile == null -> Chip("Custom", c.ink2, c.panel2)
                s.changes == 0 -> Chip("Matches", c.accent, c.accentSoft)
                else -> Chip("${s.changes} changed", c.warn, c.warn.copy(alpha = 0.14f))
            }
        }
        if (s != null) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                s.forkLscMax?.let { max ->
                    AdjusterDial(s.forkLsc, max, DialHue.Black, Modifier.size(92.dp), numbers = false)
                    Spacer(Modifier.width(12.dp))
                }
                Column {
                    Text(s.profile ?: "Custom setup", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                    Text("${Units.weight(s.weightLbs)} ${Units.weightUnit} · ${s.style} · ${s.wheel}", fontSize = 12.sp, color = c.ink2)
                    Spacer(Modifier.height(8.dp))
                    Lbl("Fork ${s.forkLscName}")
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${s.forkLsc}", style = AvxType.num(22), color = c.ink)
                        Text(s.forkLscMax?.let { " of $it out" } ?: " out", fontSize = 13.sp, color = c.ink2, modifier = Modifier.padding(bottom = 3.dp))
                    }
                }
            }
        } else {
            Text("No setup saved yet.", fontSize = 12.sp, color = c.ink2, modifier = Modifier.padding(top = 6.dp))
        }
        Text("Open dial setup →", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.accent, modifier = Modifier.padding(top = 8.dp))
    }
}

/**
 * Power behind a press-and-hold (1.2 s), so it can't happen by accident: the
 * outline fills while held and the command goes out when it is full.
 */
@Composable
private fun HoldPower(m: BikeModel) {
    val c = Avx.c
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    val reach = m.reach
    val powering = m.busy?.startsWith("Powering") == true
    val on = reach == BikeBle.Reach.ON
    val ready = m.busy == null && (reach == BikeBle.Reach.ON || reach == BikeBle.Reach.OFF)
    val text = when {
        powering -> m.busy!!
        m.busy != null -> "Busy · ${m.busy}"
        reach == null -> "Checking the bike…"
        reach == BikeBle.Reach.AWAY -> "Bike not nearby"
        on -> "Hold to turn the bike off"
        else -> "Hold to turn the bike on"
    }
    val col = if (on) c.warn else c.accent
    val fire = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        m.power(on = !on)
    }
    Box(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp))
            .semantics { if (ready) onLongClick(label = text) { fire(); true } }
            .pointerInput(ready, on) {
                if (!ready) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    val job = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(1f, tween(1200, easing = LinearEasing))
                        fire()
                    }
                    waitForUpOrCancellation()
                    if (progress.value < 1f) {
                        job.cancel()
                        scope.launch { progress.animateTo(0f, tween(200)) }
                    } else {
                        scope.launch { progress.snapTo(0f) }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx())
            if (progress.value > 0f) drawRoundRect(col.copy(alpha = 0.22f), size = Size(size.width * progress.value, size.height), cornerRadius = r)
            drawRoundRect(
                if (ready) col.copy(alpha = 0.6f) else c.line, cornerRadius = r,
                style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.PowerSettingsNew, null, tint = if (ready) col else c.mute, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (ready) c.ink else c.mute, textAlign = TextAlign.Center)
        }
    }
}
