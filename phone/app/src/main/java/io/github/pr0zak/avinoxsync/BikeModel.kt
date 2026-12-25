package io.github.pr0zak.avinoxsync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The bike state the Home and Bike tabs share: the live Bluetooth watch,
 * the latest reading and ride list from the phone's store, and the Sync / Power /
 * charge-limit commands. One instance lives for the whole activity; the
 * Bluetooth watch only runs while a tab that shows the bike is in front.
 */
@Stable
class BikeModel internal constructor(
    private val context: Context,
    val prefs: Prefs,
    private val scope: CoroutineScope,
    val snack: SnackbarHostState,
) {
    var state by mutableStateOf<BikeBle.State?>(null)            // null = checking
    var latest by mutableStateOf<JSONObject?>(null)
    /** Every ride on the phone, newest first; null until loaded or when reading them failed. */
    var rides by mutableStateOf<List<JSONObject>?>(null)
    var ridesLoaded by mutableStateOf(false)
    var last by mutableStateOf(prefs.lastResult)
    private var commandBusy by mutableStateOf<String?>(null)      // power / charge-limit commands
    internal var syncStatus by mutableStateOf(SyncState.state.value)
    private var expectSyncFeedback = false
    private var handledCompletedCount = SyncState.state.value.completedCount
    internal var pendingResultMessage by mutableStateOf<String?>(null)
        private set
    var confirm by mutableStateOf<String?>(null)                  // "on" | "off" | "offer"
    var release by mutableStateOf<Updater.Release?>(null)
    var refreshing by mutableStateOf(false)
    var now by mutableLongStateOf(System.currentTimeMillis())
    /** Lat/lon of the newest ride, for the mini route on Home. */
    var lastTrack by mutableStateOf<List<Pair<Double, Double>>>(emptyList())
    private var lastTrackId = -1
    var suspension by mutableStateOf<SuspensionSummary?>(null)
    internal var btTick by mutableIntStateOf(0)
    internal var watchKey by mutableIntStateOf(0)
    internal var requestBt: () -> Unit = {}

    fun hasBt() = BikeBle.hasPermission(context)

    val reach: BikeBle.Reach? get() = state?.reach
    val busy: String? get() = commandBusy ?: if (syncStatus.running) (syncStatus.message ?: "Syncing…") else null
    val isSyncing: Boolean get() = commandBusy == null && syncStatus.running

    suspend fun reload() {
        last = prefs.lastResult                       // the background worker may have synced
        latest = Syncer.fetchLatest(context)?.let { runCatching { JSONObject(it) }.getOrNull() }
        val all = Syncer.fetchRides(context, Int.MAX_VALUE)
        if (all != null) rides = all
        ridesLoaded = true
        val newest = rides?.firstOrNull()?.optInt("id", -1) ?: -1
        if (newest >= 0 && newest != lastTrackId) {
            val t = Syncer.fetchRide(context, newest)?.optJSONArray("track")
            if (t != null) {
                lastTrack = parseTrack(t)
                lastTrackId = newest
            }
        }
    }

    fun refresh() {
        refreshing = true
        scope.launch {
            reload()
            suspension = fetchSuspensionSummary(prefs) ?: suspension
            watchKey++                                  // reconnect to the bike
            refreshing = false
        }
    }

    fun say(m: String) = scope.launch { snack.showSnackbar(m) }

    fun sync() {
        if (isSyncing) return
        expectSyncFeedback = true
        val started = SyncWorker.syncNow(context)
        syncStatus = SyncState.state.value
        if (!started && !syncStatus.running) expectSyncFeedback = false
    }

    internal suspend fun onSyncState(st: SyncStatus) {
        syncStatus = st
        if (st.running) return
        if (st.completedCount > handledCompletedCount) {
            handledCompletedCount = st.completedCount
            val showFeedback = expectSyncFeedback
            expectSyncFeedback = false
            last = prefs.lastResult
            reload()
            if (showFeedback) {
                pendingResultMessage = st.lastResultMessage.orEmpty()
            }
        } else if (expectSyncFeedback) {
            expectSyncFeedback = false
            last = prefs.lastResult
            reload()
        }
    }

    internal fun consumePendingResult(): String? {
        val msg = pendingResultMessage ?: return null
        pendingResultMessage = null
        return msg
    }

    /** What the Sync now button does for the current bike state. */
    fun onSyncTap() {
        when (state?.reach) {
            BikeBle.Reach.OFF -> confirm = "offer"
            BikeBle.Reach.AWAY -> say("Bike not nearby.")
            else -> sync()
        }
    }

    /** What the Power button on Home does: ask first, then send. */
    fun onPowerTap() {
        when {
            !hasBt() -> requestBt()
            state?.reach == BikeBle.Reach.AWAY -> say("Bike not nearby.")
            else -> confirm = if (state?.reach == BikeBle.Reach.ON) "off" else "on"
        }
    }

    fun power(on: Boolean, thenSync: Boolean = false) {
        commandBusy = if (on) "Powering on…" else "Powering off…"
        scope.launch {
            val r = if (on) BikeBle.powerOn(context) else BikeBle.powerOff(context)
            // Show the new state at once; the live watch takes over again.
            if (r.ok) state = BikeBle.State(if (on) BikeBle.Reach.ON else BikeBle.Reach.OFF, if (on) state?.live else null)
            commandBusy = null
            say(if (r.ok) (if (on) "Bike powered on" else "Bike powered off") else plainResult(r.log.lastOrNull(), "Power command failed"))
            if (thenSync && r.ok) {
                delay(3_000)                               // let it finish booting
                sync()
            }
        }
    }

    /** The limit being set: the slider shows it until the bike confirms or refuses. */
    var pendingLimit by mutableStateOf<Int?>(null)
        private set

    fun setLimit(pct: Int) {
        commandBusy = "Setting $pct%…"
        pendingLimit = pct
        scope.launch {
            val r = BikeBle.setChargeLimit(context, pct)
            if (r.ok) {
                // Show the confirmed value now; the live loop picks it up
                // from BikeBle on its next status push.
                state?.let { st -> st.live?.let { state = st.copy(live = it.copy(chargeLimit = pct)) } }
            } else {
                say(plainResult(r.log.lastOrNull(), "The bike did not accept the new limit"))
            }
            pendingLimit = null
            commandBusy = null
        }
    }

    /** Live reading, with the debug-only charging and discharging demos applied. */
    val live: BikeBle.Live?
        get() {
            val st = state
            return if (DemoFlags.plugged) {
                (st?.live ?: BikeBle.Live(prefs.lastLiveBattery.coerceAtLeast(0), false, "Off", 25f, 24f, null, null))
                    .copy(charging = false, chargeLeftS = 0, chargeLimit = 80)
                    .let { if (DemoFlags.battery >= 0) it.copy(batteryPct = DemoFlags.battery) else it }
            } else if (DemoFlags.charging) {
                val demo = (st?.live ?: BikeBle.Live(prefs.lastLiveBattery.coerceAtLeast(0), true, "Off", 25f, 24f, null, null))
                    .copy(charging = true, chargeLeftS = 1_500, chargeLimit = 80, chargeW = 412)
                if (DemoFlags.battery >= 0) demo.copy(batteryPct = DemoFlags.battery) else demo
            } else if (DemoFlags.discharging) {
                BikeBle.Live(DemoFlags.battery.coerceAtLeast(0), false, "Trail", 31f, 38f, null, null, chargeLimit = 80,
                    batteryHealth = 98, chargeCycles = 31, heartRateMonitor = true, odometerM = 1_234_567,
                    ranges = listOf("Eco" to 126, "Trail" to 82, "Turbo" to 73, "Auto" to 99)
                        .map { (mode, km) -> BikeBle.Range(mode, km * DemoFlags.battery.coerceAtLeast(0) / 100, km) })
            } else st?.live
        }

    /** Battery: the newest of live, the last live reading, and the stored reading (live sync or end of the last ride). */
    data class Battery(val pct: Int?, val live: Boolean, val source: String) {
        val line: String get() = if (source == "no reading yet") "No battery reading yet" else "Battery $source"
    }

    fun battery(): Battery {
        val l = live
        val isStoredLive = latest?.optString("battery_source") == "live"
        val storedBatt = latest?.takeUnless { it.isNull("battery_pct") }?.optInt("battery_pct")
        val storedAt = (if (isStoredLive) latest?.optString("battery_at") else null)
            ?.takeIf { it.isNotBlank() }?.let { isoMs(it) }
            ?: latest?.optString("as_of")?.let { isoMs(it) }
        val seenAt = prefs.lastLiveAt.takeIf { it > 0 && prefs.lastLiveBattery >= 0 }
        val useSeen = l == null && seenAt != null && (storedAt == null || seenAt > storedAt)
        val pct = l?.batteryPct ?: if (useSeen) prefs.lastLiveBattery else storedBatt
        val source = when {
            l != null -> "now, live from the bike"
            useSeen -> "last seen ${ago(seenAt!!, now)}"
            isStoredLive && storedAt != null -> "synced ${ago(storedAt, now)}"
            storedAt != null -> "at the end of the last ride, ${ago(storedAt, now)}"
            else -> "no reading yet"
        }
        return Battery(pct, l != null, source)
    }

    /**
     * Battery % used per shown distance unit (mile or km) over the rides that have
     * both battery readings and at least a mile; null under 5 miles in all. The
     * thresholds are in km, so the switch between units changes only the unit.
     */
    fun pctPerMile(): Double? {
        var used = 0.0; var km = 0.0
        rides.orEmpty().forEach { r ->
            if (r.isNull("battery_start") || r.isNull("battery_end")) return@forEach
            val d = r.optDouble("distance_km", 0.0)
            val u = r.getInt("battery_start") - r.getInt("battery_end")
            if (d >= Units.KM_PER_MI && u > 0) { used += u; km += d }
        }
        return if (km >= 5 * Units.KM_PER_MI && used > 0) Units.perDist(used / km) else null
    }
}

fun isoMs(s: String): Long? = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()

private fun parseTrack(a: JSONArray): List<Pair<Double, Double>> = (0 until a.length()).mapNotNull { i ->
    a.optJSONArray(i)?.let { p -> if (p.length() >= 2) p.optDouble(0) to p.optDouble(1) else null }
}

/**
 * Creates the shared model. [active] is true while a tab that shows the bike
 * (Home, Bike) is in front: only then does the live Bluetooth watch run, as
 * the old single Home screen did.
 */
@Composable
fun rememberBikeModel(active: Boolean, snack: SnackbarHostState): BikeModel {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val m = remember { BikeModel(context.applicationContext, Prefs(context), scope, snack) }
    // Bluetooth, and on Android 13+ notifications (asked once, with Bluetooth,
    // so the two dialogs never compete).
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { m.btTick++ }
    m.requestBt = {
        val ask = mutableListOf<String>()
        if (!m.hasBt()) ask += Manifest.permission.BLUETOOTH_CONNECT
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && !m.prefs.askedNotifications &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ask += Manifest.permission.POST_NOTIFICATIONS
            m.prefs.askedNotifications = true
        }
        if (ask.isNotEmpty()) permissions.launch(ask.toTypedArray())
    }

    // Live while the screen is in front: one connection that reports every
    // status push; dropped when the app goes to the background, and paused
    // while a sync, power or charge-limit command uses the bike.
    var resumed by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) resumed = true
            // Back in front: the bike may have changed while away, so check again.
            if (e == Lifecycle.Event.ON_PAUSE) {
                resumed = false
                m.state = null
                BikeBle.disconnect()
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            BikeBle.disconnect()
        }
    }
    // Leaving the bike tabs (rides, a ride, suspension, settings) drops the
    // connection, as leaving the old Home screen did.
    DisposableEffect(active) {
        onDispose {
            if (active) {
                m.state = null
                BikeBle.disconnect()
            }
        }
    }
    LaunchedEffect(resumed, active, m.busy, m.btTick, m.watchKey) {
        if (!resumed || !active || m.busy != null || !m.hasBt()) return@LaunchedEffect
        BikeBle.watch(context) { st ->
            m.state = st
            m.prefs.lastReach = st.reach.name
            st.live?.let {
                val redraw = it.at - m.prefs.lastLiveAt > 60_000 || it.batteryPct != m.prefs.lastLiveBattery
                m.prefs.lastLiveBattery = it.batteryPct; m.prefs.lastLiveAt = it.at
                if (redraw) SyncWidget.refresh(context)
                ChargeNotice.onLive(context, it)
            }
        }
    }
    LaunchedEffect(m) {
        SyncState.state.collect { st -> m.onSyncState(st) }
    }
    LaunchedEffect(resumed, m.pendingResultMessage) {
        if (!resumed) return@LaunchedEffect
        val msg = m.consumePendingResult() ?: return@LaunchedEffect
        m.last = m.prefs.lastResult
        if (shouldOfferPowerOn(msg, bikeOn = m.state?.reach == BikeBle.Reach.ON)) {
            m.confirm = "offer"
        } else {
            m.say(shortResult(m.last, bikeOn = m.state?.reach == BikeBle.Reach.ON))
        }
    }
    LaunchedEffect(resumed) {
        if (!resumed) return@LaunchedEffect
        launch { m.reload() }
        launch { m.suspension = fetchSuspensionSummary(m.prefs) ?: m.suspension }
        launch { m.release = runCatching { Updater.latest(m.prefs) }.getOrNull() }
        m.requestBt()
        while (true) { m.now = System.currentTimeMillis(); delay(30_000) }   // "x min ago"
    }

    // Seen on with an old "off / away" result: sync once by itself.
    var autoSyncedThisSession by remember { mutableStateOf(false) }
    LaunchedEffect(m.state?.reach) {
        if (m.state?.reach == BikeBle.Reach.ON) {
            if (!autoSyncedThisSession && m.busy == null) {
                val msg = m.last
                val needsSync = msg.contains("bike: off") || msg.contains("bike: not nearby") || msg.contains("bike: not in range") ||
                    msg.contains("bike: not checked") || msg.isEmpty()
                if (needsSync) {
                    autoSyncedThisSession = true
                    m.sync()
                }
            }
        } else {
            autoSyncedThisSession = false
        }
    }
    return m
}

/** The power / "bike is off" confirmation, shown over any tab. */
@Composable
fun BikeDialogs(m: BikeModel) {
    when (m.confirm) {
        "on", "off", "offer" -> {
            val on = m.confirm != "off"
            val offer = m.confirm == "offer"
            AlertDialog(
                onDismissRequest = { m.confirm = null },
                icon = { Icon(Icons.Filled.PowerSettingsNew, null) },
                title = { Text(if (offer) "The bike is off" else if (on) "Power the bike on?" else "Power the bike off?") },
                text = {
                    Text(
                        if (offer) "Power on and download new rides?"
                        else "Sends the same command as the Avinox Ride power button."
                    )
                },
                confirmButton = {
                    TextButton(onClick = { m.confirm = null; m.power(on, thenSync = offer) }) {
                        Text(if (offer) "Power on and sync" else if (on) "Power on" else "Power off")
                    }
                },
                dismissButton = { TextButton(onClick = { m.confirm = null }) { Text(if (offer) "Not now" else "Cancel") } },
            )
        }
    }
}

/** True when a sync saw the bike switched off and live Bluetooth does not show it on. */
internal fun shouldOfferPowerOn(resultMessage: String, bikeOn: Boolean): Boolean =
    resultMessage.contains("bike: off") && !bikeOn

/** The "bike: …" part of a sync result, which may follow the phone part after " · "; null when absent.
 *  Results saved by app 0.9.5 ("not in range", "busy, try again") read as the current ones. */
fun bikePart(msg: String): String? =
    when (val b = msg.split(" · ").lastOrNull { it.startsWith("bike: ") }) {
        "bike: not in range" -> "bike: not nearby"
        "bike: busy, try again" -> "bike: busy"
        else -> b
    }

/** New rides in a sync result: the bike's "N of M ride(s) downloaded". */
fun uploadedCount(msg: String): Int =
    Regex("bike: (\\d+) of").find(msg)?.groupValues?.get(1)?.toIntOrNull() ?: 0

/** True when the phone part of a sync result (everything but "bike: …") reports a failure. */
fun phoneFailed(msg: String): Boolean {
    val phone = msg.split(" · ").filterNot { it.startsWith("bike: ") }.joinToString(" · ")
    return phone.contains("failed")
}

/** "bike: 2 of 2 rides downloaded" → "2 new rides saved". */
fun shortResult(full: String, bikeOn: Boolean = false): String {
    val msg = full.substringAfter(" — ")
    if (msg.startsWith("Error") || msg.startsWith("Could not")) return msg
    if (msg.contains("no paired bike")) return "No paired bike"
    if (msg.contains("Bluetooth permission needed")) return "Bluetooth permission needed"
    if (msg.contains("Bluetooth is off")) return "Bluetooth is off"
    val n = uploadedCount(msg)
    // Phone failures come before the bike's state.
    if (n == 0 && !phoneFailed(msg)) {
        val bikeMsg = bikePart(msg)
        if (bikeMsg == "bike: off") return if (bikeOn) "Bike connected" else "Bike is off"
        if (bikeMsg == "bike: not nearby") return if (bikeOn) "Bike connected" else "Bike not nearby"
        if (bikeMsg == "bike: not checked") return if (bikeOn) "Bike connected" else "Bike not checked"
        if (bikeMsg == "bike: busy") return "Bike busy"
    }
    val done = "saved"
    return when {
        n == 1 -> "1 new ride $done"
        n > 1 -> "$n new rides $done"
        msg.contains("skipped") -> "Skipped, Avinox Ride in use"
        isUpToDate(msg) -> "Up to date"
        else -> msg.removePrefix("bike: ").ifBlank { "Not synced yet" }
    }
}

/** True when a sync result says nothing new was found (not for skipped or unknown results). */
fun isUpToDate(msg: String): Boolean {
    if (msg.contains("failed")) return false
    val bike = bikePart(msg)
    val bikeNothingNew = bike != null && bike.startsWith("bike: nothing new") && !bike.contains("more to check")
    if (bike != null && !bikeNothingNew && bike != "bike: live battery reading") return false
    return msg.contains("nothing new") || msg.contains("live battery reading")
}

/** Bike results that are states, not errors: off, not nearby, not checked, nothing new, live battery, skipped, "N new", "N of M". */
fun isBikeNonError(bike: String): Boolean =
    bike in setOf("bike: off", "bike: not nearby", "bike: not checked", "bike: downloads off", "bike: live battery reading") ||
        bike.startsWith("bike: nothing new") || bike.startsWith("bike: skipped") ||
        Regex("bike: [1-9]\\d* (new|of \\d+).*").matches(bike)

/** The last log line as a user-facing result, or [fallback] when it is missing or holds a hex dump. */
fun plainResult(line: String?, fallback: String): String =
    if (line.isNullOrBlank() || Regex("\\b(?=[0-9a-f]*\\d)[0-9a-f]{4,}\\b").containsMatchIn(line) || line.contains("answered") || line.contains("refused") || line.contains("attempt")) fallback else line

/** "just now", "5 min ago", "3 h ago", else the date and time. */
fun ago(ms: Long, now: Long): String {
    val s = (now - ms) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 6 * 3600 -> "${s / 3600} h ago"
        else -> Units.dateTime(ms)
    }
}

/** Debug-only switches set from adb (MainActivity.debugSync). */
object DemoFlags {
    var charging by androidx.compose.runtime.mutableStateOf(false)
    var plugged by androidx.compose.runtime.mutableStateOf(false)
    var discharging by androidx.compose.runtime.mutableStateOf(false)
    /** Debug only: the charging demo's battery level, -1 = use the last live reading. Compose state so the screen follows it. */
    var battery by androidx.compose.runtime.mutableIntStateOf(-1)
}
