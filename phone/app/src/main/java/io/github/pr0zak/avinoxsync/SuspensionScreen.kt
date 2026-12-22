package io.github.pr0zak.avinoxsync

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.key
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.github.pr0zak.avinoxsync.ai.AskAi
import io.github.pr0zak.avinoxsync.ai.PhoneAi
import io.github.pr0zak.avinoxsync.ai.mmText
import io.github.pr0zak.avinoxsync.suspension.clicksText
import io.github.pr0zak.avinoxsync.suspension.refitted
import io.github.pr0zak.avinoxsync.suspension.resized
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.pr0zak.avinoxsync.suspension.Adj
import io.github.pr0zak.avinoxsync.suspension.Catalog
import io.github.pr0zak.avinoxsync.suspension.Change
import io.github.pr0zak.avinoxsync.suspension.Kit
import io.github.pr0zak.avinoxsync.suspension.Part
import io.github.pr0zak.avinoxsync.suspension.SYMPTOMS
import io.github.pr0zak.avinoxsync.suspension.Sag
import io.github.pr0zak.avinoxsync.suspension.Setup
import io.github.pr0zak.avinoxsync.suspension.Symptom
import io.github.pr0zak.avinoxsync.suspension.baseline
import io.github.pr0zak.avinoxsync.suspension.defaultSetup
import io.github.pr0zak.avinoxsync.suspension.kit
import io.github.pr0zak.avinoxsync.suspension.kitOf
import io.github.pr0zak.avinoxsync.suspension.parseSetup
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/*
 * Suspension setup for the chosen bike's fork and shock, from the parts
 * catalog (web/suspension-catalog.json).
 *
 * The working setup (what the knobs are set to now) autosaves on the phone.
 * Saved profiles only change when the rider presses "Save to profile", so the
 * screen can always show how far the knobs are from the chosen profile and
 * which way to turn them to get back.
 */

private val AirOrange = Color(0xFFEB6834)
private const val NO_PROFILE = "custom"

private data class Profile(val name: String, val setup: Setup)

internal fun hueOf(name: String, rebound: Boolean = false): DialHue = when (name) {
    "blue" -> DialHue.Blue; "red" -> DialHue.Red; "black-red" -> DialHue.BlackRed; "silver" -> DialHue.Silver; "gray" -> DialHue.Gray
    "black-blue" -> DialHue.BlackBlue; "gold" -> DialHue.Gold
    else -> if (rebound) DialHue.BlackRebound else DialHue.Black
}
internal val Adj.hue: DialHue get() = hueOf(a.hue, rebound)


/** The profiles a new phone starts with. The PL Carbon Pro's parts have three written for them. */
private fun defaultProfiles(kit: Kit): List<Profile> {
    val d = defaultSetup(kit)
    if (!kit.stockFox) return listOf(Profile("Standard", d))
    fun fox(style: String, fPsi: Int, hsc: Int, lsc: Int, hsr: Int, lsr: Int, sPsi: Int, sLsc: Int, sLsr: Int) = d.copy(
        style = style, forkPsi = fPsi, shockPsi = sPsi,
        clicks = mapOf("fork_hsc" to hsc, "fork_lsc" to lsc, "fork_hsr" to hsr, "fork_lsr" to lsr, "shock_lsc" to sLsc, "shock_lsr" to sLsr),
    )
    return listOf(
        Profile("Standard Trail (29\")", d),
        Profile("Whistler Bike Park", fox("park", 101, 3, 7, 3, 5, 210, 3, 5)),
        Profile("Wet Roots & Mud", fox("plush", 90, 6, 12, 5, 7, 187, 7, 7)),
    )
}

/** "5/10/4/6" for one part's dials, in catalog order. */
private fun Setup.dialsText(kit: Kit, fork: Boolean): String = kit.adjs.filter { it.fork == fork }.joinToString("/") { shown(it) }

/** "HSC/LSC/HSR/LSR" for one part. */
private fun dialNames(kit: Kit, fork: Boolean): String = kit.adjs.filter { it.fork == fork }.joinToString("/") { it.a.short }

/** "/8", or nothing when the maker does not publish the count. */
private fun Adj.ofMax(): String = max?.let { "/$it" } ?: ""

// ---------- sag ----------

/** A measured sag, valid only at the air pressure it was taken at. */
private data class SagReading(val mm: Double, val psi: Int, val at: String)

private data class SagState(val pct: Double, val ok: Boolean, val stale: Boolean, val suggestPsi: Int, val measuredPsi: Int)

/*
 * Air springs sag roughly in inverse proportion to pressure, so scaling the
 * pressure by measured/target estimates the fix. The spring ramps up through
 * the stroke, so that overshoots: go half way, round to the pump step, and
 * measure again. Same rule as the web page.
 */
private fun sagState(spec: Sag, r: SagReading?, psiNow: Int, maxPsi: Int): SagState? {
    if (r == null || r.mm <= 0) return null
    val pct = 100 * r.mm / spec.strokeMm
    val full = r.psi * pct / spec.targetPct
    val half = r.psi + (full - r.psi) / 2
    val psi = (Math.round(half / spec.psiStep) * spec.psiStep).toInt().coerceIn(spec.psiLo, maxPsi)
    return SagState(pct, kotlin.math.abs(pct - spec.targetPct) <= 1.5, r.psi != psiNow, psi, r.psi)
}

private fun Map<String, SagReading>.toJson(): JSONObject = JSONObject().apply {
    forEach { (k, r) -> put(k, JSONObject().put("mm", r.mm).put("psi", r.psi).put("at", r.at)) }
}

private fun parseSag(o: JSONObject?): Map<String, SagReading> {
    if (o == null) return emptyMap()
    return listOf("fork", "shock").mapNotNull { k ->
        val r = o.optJSONObject(k) ?: return@mapNotNull null
        val mm = r.optDouble("mm", 0.0)
        if (mm <= 0) null else k to SagReading(mm, r.optInt("psi", 0), r.optString("at", ""))
    }.toMap()
}

// ---------- Ask AI ----------

private data class AiChange(val setting: String, val label: String, val from: Int?, val to: Int, val unit: String, val why: String)
private data class AiAnswer(val summary: String, val changes: List<AiChange>, val notes: List<String>)

private val AI_FEELS = listOf(
    "More support and pop on jumps", "Plusher over roots and chatter", "More rear traction on loose climbs",
    "Less brake dive on steeps", "Calmer at high speed in rough terrain",
)

/** "2 clicks clockwise (firmer)", "add 5 psi", or "to 3 clicks out" when there is no value to count from. */
private fun turnWords(kit: Kit, k: String, from: Int?, to: Int): String {
    if (from == null) return if (k.endsWith("psi")) "to $to psi" else "to $to ${if (to == 1) "click" else "clicks"} out"
    val d = to - from
    if (k.endsWith("psi")) return if (d > 0) "add $d psi" else "let out ${-d} psi"
    val a = kit.adj(k) ?: return ""
    val n = kotlin.math.abs(d); val w = if (n == 1) "click" else "clicks"
    return if (d < 0) "$n $w clockwise (${a.a.inWord})" else "$n $w counter-clockwise (${a.a.outWord})"
}

/** Which AI answers, and whether this phone has an Anthropic key; never the key itself. */
private data class AiKeyStatus(
    val enabled: Boolean, val source: String, val hint: String, val used: Int, val limit: Int,
    /** Counts saves, so a re-saved key with the same ending still closes the key field. */
    val saves: Int = 0,
    val phone: PhoneAi.State = PhoneAi.State.UNSUPPORTED, val engine: AskAi.Engine? = null,
)

private fun io.github.pr0zak.avinoxsync.ai.AskAi.Status.toKeyStatus() =
    AiKeyStatus(enabled, "settings", hint.orEmpty(), usedToday, dailyLimit, phone = phone, engine = engine)

private suspend fun fetchAiStatus(context: android.content.Context): AiKeyStatus =
    io.github.pr0zak.avinoxsync.ai.AskAi.status(context).toKeyStatus()

/** Save [key] (checked with Anthropic first) or, with null, remove it. */
private suspend fun saveAiKey(context: android.content.Context, key: String?): Pair<AiKeyStatus?, String?> = try {
    io.github.pr0zak.avinoxsync.ai.AskAi.saveKey(context, key).toKeyStatus() to null
} catch (e: io.github.pr0zak.avinoxsync.ai.AskAi.Failure) {
    null to e.message
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    // Not shown as is: an unexpected error's text could hold the key.
    AppLog.w("ZevoSync", "Ask AI failed: ${e.javaClass.simpleName}")
    null to "Something went wrong (${e.javaClass.simpleName})."
}

/** Ask the AI in use; returns the answer or an error message. */
private suspend fun askAi(context: android.content.Context, feel: String, setup: JSONObject): Pair<AiAnswer?, String?> = try {
    val a = io.github.pr0zak.avinoxsync.ai.AskAi.ask(context, feel, setup)
    AiAnswer(a.summary, a.changes.map { AiChange(it.setting, it.label, it.from, it.to, it.unit, it.why) }, a.notes) to null
} catch (e: io.github.pr0zak.avinoxsync.ai.AskAi.Failure) {
    null to e.message
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    // Not shown as is: an unexpected error's text could hold the key.
    AppLog.w("ZevoSync", "Ask AI failed: ${e.javaClass.simpleName}")
    null to "Something went wrong (${e.javaClass.simpleName})."
}

/** What the Bike tab and Home show about the suspension, from /api/suspension. */
data class SuspensionSummary(
    /** Active profile name, or null when the setup is custom (no profile). */
    val profile: String?,
    /** Differences from that profile (0 = matches). */
    val changes: Int,
    val weightLbs: Int,
    val style: String,
    val wheel: String,
    val forkLsc: Int,
    /** Null when the maker does not publish the number of clicks. */
    val forkLscMax: Int?,
    val forkLscName: String = "LSC",
)

/**
 * A setup that is safe to keep: fork and shock are objects, profiles (when present) is a list
 * of objects, and the whole is under 64 KB. Imports and the dashboard check this before saving,
 * so a bad file cannot leave a setup that fails on every start.
 */
fun isValidSuspension(o: JSONObject): Boolean {
    if (o.optJSONObject("fork") == null || o.optJSONObject("shock") == null) return false
    if (o.has("profiles")) {
        val a = o.optJSONArray("profiles") ?: return false
        if ((0 until a.length()).any { a.optJSONObject(it) == null }) return false
    }
    return o.toString().length <= 64 * 1024
}

/** The setup kept on this phone, summarized for Home and the Bike tab; null before the first save. */
suspend fun fetchSuspensionSummary(prefs: Prefs): SuspensionSummary? = withContext(Dispatchers.IO) {
    val obj = prefs.suspensionJson.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
        ?: return@withContext null
    val kit = Catalog.load(prefs.appContext).kitOf(obj)
    val setup = parseSetup(obj, kit)
    val arr = obj.optJSONArray("profiles")
    val profiles = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
        val p = arr?.optJSONObject(i) ?: return@mapNotNull null
        Profile(p.optString("name", "Profile ${i + 1}"), parseSetup(p, kit))
    }.ifEmpty { defaultProfiles(kit) }
    val act = obj.optString("active_profile", "")
    val activeName = when {
        act.isBlank() -> profiles.first().name
        act == NO_PROFILE || act == "Working Setup" -> NO_PROFILE
        else -> act
    }
    val active = profiles.firstOrNull { it.name == activeName }
    // The Bike tab shows one fork dial: low-speed compression, or the fork's first dial.
    val shown = kit.adj(true, "lsc") ?: kit.adjs.firstOrNull { it.fork }
    SuspensionSummary(
        profile = active?.name,
        changes = active?.let { setup.changesFrom(kit, it.setup).size } ?: 0,
        weightLbs = setup.weightLbs, style = styleName(setup.style),
        wheel = if (setup.wheel == "mullet") "Mullet" else "29\"",
        forkLsc = shown?.let { setup.get(it) } ?: 0, forkLscMax = shown?.max,
        forkLscName = shown?.a?.short ?: "",
    )
}

private sealed interface SheetKind {
    data class Dial(val adj: Adj) : SheetKind
    data class Air(val fork: Boolean) : SheetKind
    data class Spacers(val fork: Boolean) : SheetKind
    data class PartInfo(val fork: Boolean) : SheetKind
    data object Rider : SheetKind
    data object Profiles : SheetKind
    data object Diagnose : SheetKind
    data class Sag(val fork: Boolean) : SheetKind
    data object Ask : SheetKind
    data object Bike : SheetKind
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuspensionScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val catalog = remember { Catalog.load(context) }
    var kit by remember { mutableStateOf(catalog.kit(null)) }
    var setup by remember { mutableStateOf(defaultSetup(kit)) }
    var profiles by remember { mutableStateOf(defaultProfiles(kit)) }
    var activeName by remember { mutableStateOf(profiles.first().name) }
    // The setups of the other bikes picked on this phone, by bike id, kept as saved.
    var otherBikes by remember { mutableStateOf(JSONObject()) }
    var loaded by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<SheetKind?>(null) }
    var showCompare by remember { mutableStateOf(false) }
    var newNameDialog by remember { mutableStateOf(false) }
    var confirmLoad by remember { mutableStateOf<Profile?>(null) }
    var sag by remember { mutableStateOf<Map<String, SagReading>>(emptyMap()) }
    var aiFeel by remember { mutableStateOf("") }
    var aiBusy by remember { mutableStateOf(false) }
    var aiAnswer by remember { mutableStateOf<AiAnswer?>(null) }
    var aiError by remember { mutableStateOf<String?>(null) }
    var aiKey by remember { mutableStateOf<AiKeyStatus?>(null) }
    var keyBusy by remember { mutableStateOf(false) }
    var keyError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sheet == SheetKind.Ask) {
        if (sheet == SheetKind.Ask) aiKey = fetchAiStatus(context)
    }

    val active = profiles.firstOrNull { it.name == activeName }
    val changes = active?.let { setup.changesFrom(kit, it.setup) } ?: emptyList()

    fun applyJson(obj: JSONObject) {
        otherBikes = obj.optJSONObject("other_bikes") ?: JSONObject()
        kit = catalog.kitOf(obj)
        setup = parseSetup(obj, kit)
        sag = parseSag(obj.optJSONObject("sag"))
        val arr = obj.optJSONArray("profiles")
        val read = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
            val p = arr?.optJSONObject(i) ?: return@mapNotNull null
            Profile(p.optString("name", "Profile ${i + 1}"), parseSetup(p, kit))
        }
        profiles = read.ifEmpty { defaultProfiles(kit) }
        val act = obj.optString("active_profile", "")
        activeName = when {
            act.isBlank() -> profiles.first().name
            act == NO_PROFILE || act == "Working Setup" -> NO_PROFILE
            else -> act
        }
    }

    // Load the setup kept on this phone (the defaults until the first change).
    LaunchedEffect(Unit) {
        prefs.suspensionJson.takeIf { it.isNotBlank() }
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?.let { applyJson(it) }
        loaded = true
    }

    /** This bike's setup, sag and profiles, as saved. */
    fun bikeJson(): JSONObject = setup.toJson(kit).apply {
        put("active_profile", if (active != null) activeName else NO_PROFILE)
        put("sag", sag.toJson())
        put("profiles", JSONArray().apply { profiles.forEach { p -> put(p.setup.toJson(kit).put("name", p.name)) } })
    }

    fun payload(): String = bikeJson().apply { if (otherBikes.length() > 0) put("other_bikes", otherBikes) }.toString()

    /**
     * Switches to [k] (another bike, or a fork or shock fitted): this setup is kept, and the
     * other one comes back as it was, or starts from its defaults.
     */
    fun pickKit(k: Kit) {
        if (k.key == kit.key) {
            // The same parts at another fork travel.
            if (k.fork.sag.strokeMm != kit.fork.sag.strokeMm) {
                setup = resized(kit, k, setup)
                // The sag reading stays in mm; its percentage follows the travel.
                kit = k
            }
            return
        }
        val keep = JSONObject(otherBikes.toString()).put(kit.key, bikeJson())
        val saved = keep.optJSONObject(k.key)
        keep.remove(k.key)
        if (saved != null) {
            applyJson(saved.put("other_bikes", keep))
        } else {
            setup = refitted(kit, k, setup)
            kit = k
            profiles = defaultProfiles(k)
            activeName = NO_PROFILE
            sag = emptyMap()
            otherBikes = keep
        }
    }

    // Autosave on the phone shortly after the last change.
    LaunchedEffect(setup, profiles, activeName, sag, kit) {
        if (!loaded) return@LaunchedEffect
        delay(700)
        val body = payload()
        if (body == prefs.suspensionJson) return@LaunchedEffect
        prefs.suspensionJson = body
    }

    fun saveToProfile(name: String) {
        val idx = profiles.indexOfFirst { it.name.equals(name, ignoreCase = true) }
        val entry = Profile(if (idx >= 0) profiles[idx].name else name, setup)
        profiles = if (idx >= 0) profiles.toMutableList().apply { set(idx, entry) } else profiles + entry
        activeName = entry.name
        scope.launch { snackbar.showSnackbar("Saved to \"${entry.name}\"") }
    }

    fun loadProfile(p: Profile) {
        setup = p.setup.copy(lever = setup.lever, forkLever = setup.forkLever).withinLimits(kit) // it can be from another fork travel
        activeName = p.name
        sheet = null
    }

    val c = Avx.c
    Scaffold(
        topBar = {
            Bar("Suspension", "${kit.fork.short} fork · ${kit.shock.short} shock · clicks out from closed", onBack) {
                ProfilePill(active?.name, changes.size) { sheet = SheetKind.Profiles }
                Spacer(Modifier.width(8.dp))
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = c.app,
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BikeRow(kit) { sheet = SheetKind.Bike }

            // Match status: which profile, and how far the knobs are from it.
            MatchBanner(active?.name, changes) { sheet = SheetKind.Profiles }

            for (fork in listOf(true, false)) {
                PartPanel(kit, fork, setup, active,
                    onDial = { sheet = SheetKind.Dial(it) }, onAir = { sheet = SheetKind.Air(fork) },
                    onSpacers = { sheet = SheetKind.Spacers(fork) }, onInfo = { sheet = SheetKind.PartInfo(fork) },
                    onLever = { setup = setup.withLever(fork, it) })
            }

            // Sag
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Straighten, null, tint = c.accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Sag", style = AvxType.num(19, FontWeight.Bold), color = c.ink, modifier = Modifier.weight(1f))
                    Text("Set air first, then damping", fontSize = 12.sp, color = c.ink2)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(true, false).forEach { fork ->
                        val spec = kit.part(fork).sag
                        val st = sagState(spec, sag[if (fork) "fork" else "shock"], setup.psi(fork), kit.part(fork).maxPsi(setup.spacers(fork)))
                        DialTile(Modifier.weight(1f), if (fork) "Fork" else "Shock", badge = null, onClick = { sheet = SheetKind.Sag(fork) }) {
                            if (st == null) {
                                Text("—", style = AvxType.num(26), color = c.mute)
                                Text("Tap to measure", fontSize = 11.5.sp, color = c.ink2)
                            } else {
                                Num("%.1f".format(st.pct), 26, unit = "%", color = if (st.ok && !st.stale) c.accent else c.warn)
                                Text(
                                    when {
                                        st.stale -> "Air changed: measure again"
                                        st.ok -> "On target (${spec.targetPct}%)"
                                        else -> "About ${st.suggestPsi} psi"
                                    },
                                    fontSize = 11.5.sp, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // Rider and bike
            val base = baseline(kit, setup.weightLbs, setup.style, setup.wheel, setup)
            Panel(Modifier.clickable(onClickLabel = "Edit rider and bike") { sheet = SheetKind.Rider }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Rider and bike", style = AvxType.num(19, FontWeight.Bold), color = c.ink, modifier = Modifier.weight(1f))
                    Num("${Units.weight(setup.weightLbs)}", 20, unit = Units.weightUnit)
                }
                Text("${styleName(setup.style)} · ${if (setup.wheel == "mullet") "27.5\" mullet" else "${setup.wheel}\""}${if (setup.wheel == kit.bike.wheels.first()) " (stock)" else ""}", fontSize = 13.sp, color = c.ink2)
                Spacer(Modifier.height(8.dp))
                Lbl("Suggested start")
                Text(
                    "Fork ${base.forkPsi} psi · ${base.dialsText(kit, true)}   Shock ${base.shockPsi} psi · ${base.dialsText(kit, false)}",
                    style = AvxType.mono, color = c.ink2, modifier = Modifier.padding(top = 2.dp),
                )
                Text("Edit →", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.accent, modifier = Modifier.padding(top = 8.dp))
            }

            // Diagnose
            Panel(Modifier.clickable(onClickLabel = "Diagnose") { sheet = SheetKind.Diagnose }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Build, null, tint = c.accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Symptoms", style = AvxType.num(19, FontWeight.Bold), color = c.ink)
                        Text("Pick the symptom to get a dial change.", fontSize = 12.sp, color = c.ink2)
                        Text("Diagnose →", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.accent, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }

            // Ask AI
            Panel(Modifier.clickable(onClickLabel = "Ask AI") { sheet = SheetKind.Ask }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = c.accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Ask AI", style = AvxType.num(19, FontWeight.Bold), color = c.ink)
                        Text(
                            aiAnswer?.summary ?: "Describe how the bike should feel; get suggested dial changes.",
                            fontSize = 12.sp, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(if (aiAnswer != null) "See suggestions →" else "Ask →", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            color = c.accent, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }

            Text(
                if (loaded) "Saved on this phone on each change" else "Loading…",
                style = AvxType.mono, color = c.mute,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 16.dp), textAlign = TextAlign.Center,
            )
        }
    }

    // ---------- sheets ----------
    val current = sheet
    if (current != null) {
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { sheet = null },
            sheetState = state,
            containerColor = Avx.c.panel,
        ) {
            val scrolls = current is SheetKind.Dial || current is SheetKind.Spacers || current is SheetKind.PartInfo
            Column(Modifier.fillMaxWidth().then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(horizontal = 18.dp).padding(bottom = 18.dp).navigationBarsPadding()) {
                when (current) {
                    is SheetKind.Dial -> DialSheet(kit, current.adj, setup, active, onSwitch = { sheet = SheetKind.Dial(it) },
                        onChange = { a, v -> setup = setup.with(a, v) }, onUnset = { setup = setup.unset(it) }, onDone = { sheet = null })
                    is SheetKind.Air -> AirSheet(kit, current.fork, setup, active, onChange = { setup = it }, onDone = { sheet = null })
                    is SheetKind.Spacers -> SpacerSheet(kit, current.fork, setup, active, onChange = { setup = it }, onDone = { sheet = null })
                    is SheetKind.PartInfo -> PartSheet(kit, current.fork, setup, onDone = { sheet = null })
                    SheetKind.Rider -> RiderSheet(kit, setup, onChange = { setup = it }, onDone = { sheet = null })
                    SheetKind.Bike -> BikeSheet(catalog, kit, onPick = { pickKit(it) }, onDone = { sheet = null })
                    SheetKind.Profiles -> ProfileSheet(
                        kit, profiles, activeName, changes,
                        onLoad = { p -> if (changes.isNotEmpty() && p.name != activeName) confirmLoad = p else loadProfile(p) },
                        onSave = { active?.let { saveToProfile(it.name) } },
                        onSaveNew = { newNameDialog = true },
                        onDelete = { p ->
                            profiles = profiles.filterNot { it.name == p.name }
                            if (activeName == p.name) activeName = NO_PROFILE
                        },
                        onDetach = { activeName = NO_PROFILE },
                        onCompare = { showCompare = true },
                    )
                    is SheetKind.Sag -> SagSheet(
                        kit, current.fork, setup, sag[if (current.fork) "fork" else "shock"],
                        onReading = { r ->
                            val k = if (current.fork) "fork" else "shock"
                            sag = if (r == null) sag - k else sag + (k to r)
                        },
                        onSetPsi = { setup = it },
                        onSwitch = { sheet = SheetKind.Sag(it) },
                        onDone = { sheet = null },
                    )
                    SheetKind.Ask -> AskSheet(
                        kit, setup, aiFeel, aiBusy, aiAnswer, aiError,
                        enabled = true,
                        keyStatus = aiKey, keyBusy = keyBusy, keyError = keyError,
                        onKey = { key ->
                            keyBusy = true; keyError = null
                            scope.launch {
                                val (st, err) = saveAiKey(context, key)
                                if (st != null) aiKey = st.copy(saves = (aiKey?.saves ?: 0) + 1)
                                keyError = err; keyBusy = false
                            }
                        },
                        onEngine = { e ->
                            Prefs(context).aiEngine = e.name
                            scope.launch { aiKey = fetchAiStatus(context).copy(saves = aiKey?.saves ?: 0) }
                        },
                        onDownloaded = { scope.launch { aiKey = fetchAiStatus(context).copy(saves = aiKey?.saves ?: 0) } },
                        onFeel = { aiFeel = it },
                        onAsk = {
                            aiBusy = true; aiError = null; aiAnswer = null
                            val body = setup.toJson(kit).apply {
                                put("active_profile", if (active != null) activeName else NO_PROFILE)
                                put("sag", sag.toJson())
                            }
                            scope.launch {
                                val (a, err) = askAi(context, aiFeel.trim(), body)
                                aiAnswer = a; aiError = err; aiBusy = false
                                aiKey = fetchAiStatus(context).copy(saves = aiKey?.saves ?: 0) // the day's question count
                            }
                        },
                        onApply = { list ->
                            val before = setup
                            setup = list.fold(setup) { acc, ch -> acc.withSetting(kit, ch.setting, ch.to) }
                            scope.launch {
                                val r = snackbar.showSnackbar("Applied ${list.size} ${if (list.size == 1) "change" else "changes"}", actionLabel = "Undo", duration = SnackbarDuration.Long)
                                if (r == SnackbarResult.ActionPerformed) setup = before
                            }
                        },
                        onClear = { aiAnswer = null; aiError = null },
                    )
                    SheetKind.Diagnose -> DiagnoseSheet(kit, setup) { what, change ->
                        val before = setup
                        setup = change(setup)
                        sheet = null
                        scope.launch {
                            val r = snackbar.showSnackbar("Applied: $what", actionLabel = "Undo", duration = SnackbarDuration.Long)
                            if (r == SnackbarResult.ActionPerformed) setup = before
                        }
                    }
                }
            }
        }
    }

    if (newNameDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newNameDialog = false },
            title = { Text("Save as new profile") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, placeholder = { Text("e.g. Moab slickrock") }) },
            confirmButton = { Button(shape = AvxButtonShape, onClick = { if (name.isNotBlank()) { saveToProfile(name.trim()); newNameDialog = false; sheet = null } }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { newNameDialog = false }) { Text("Cancel") } },
        )
    }

    confirmLoad?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmLoad = null },
            title = { Text("Load \"${p.name}\"?") },
            text = { Text("${changes.size} unsaved ${if (changes.size == 1) "change" else "changes"} to \"$activeName\" will be lost.") },
            confirmButton = { Button(shape = AvxButtonShape, onClick = { loadProfile(p); confirmLoad = null }) { Text("Load") } },
            dismissButton = { TextButton(onClick = { confirmLoad = null }) { Text("Cancel") } },
        )
    }

    if (showCompare) CompareDialog(kit, setup, profiles) { showCompare = false }
}

private fun styleName(s: String) = when (s) { "plush" -> "Plush"; "enduro" -> "Enduro"; "park" -> "Park"; else -> "Balanced" }

private fun delta(now: Int, profile: Int?, unit: String): String? =
    if (profile == null || now == profile) null else "${if (now > profile) "+" else ""}${now - profile} $unit"

private fun changedNames(s: Setup, p: Setup?, vararg adj: Adj): List<String> =
    if (p == null) emptyList() else adj.filter { s.get(it) != p.get(it) }.map { it.a.short }

private fun pairBadge(s: Setup, p: Setup?, vararg adj: Adj): String? {
    if (p == null) return null
    val diff = adj.filter { s.get(it) != p.get(it) }
    return when (diff.size) {
        0 -> null
        1 -> diff[0].let { a -> val d = s.get(a) - p.get(a); "${a.a.short} ${if (d > 0) "+" else ""}$d" }
        else -> "${diff.size} changed"
    }
}

@Composable
private fun ProfilePill(name: String?, changes: Int, onClick: () -> Unit) {
    val c = Avx.c
    val (bg, fg) = when {
        name == null -> c.panel2 to c.ink2
        changes > 0 -> c.warn.copy(alpha = 0.14f) to c.warn
        else -> c.accentSoft to c.accent
    }
    Row(
        Modifier.minimumInteractiveComponentSize().clip(AvxButtonShape).background(bg).clickable(onClickLabel = "Setup profiles", role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            (name ?: "No profile").let { if (it.length > 16) it.take(15) + "…" else it } + " ▾",
            color = fg, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        )
    }
}

/** Whether the knobs match the active profile, as a chip and one line. */
@Composable
private fun MatchBanner(profile: String?, changes: List<Change>, onClick: () -> Unit) {
    val c = Avx.c
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Setup profiles", onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            profile == null -> Chip("Custom", c.ink2, c.panel2)
            changes.isEmpty() -> Chip("Matches", c.accent, c.accentSoft)
            else -> Chip("${changes.size} changed", c.warn, c.warn.copy(alpha = 0.14f))
        }
        Spacer(Modifier.width(10.dp))
        Text(
            when {
                profile == null -> "No profile picked: the dials are saved as they are"
                changes.isEmpty() -> "Every dial matches \"$profile\""
                else -> changes.joinToString(" · ") { "${it.label} ${it.was}→${it.now}" }
            },
            fontSize = 12.sp, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The tiles for one part: the catalog's layout, or one made from its adjusters. */
private fun layoutOf(kit: Kit, fork: Boolean): List<io.github.pr0zak.avinoxsync.suspension.LayoutRow> {
    val part = kit.part(fork)
    if (part.layout.isNotEmpty()) return part.layout
    val tiles = mutableListOf(io.github.pr0zak.avinoxsync.suspension.Tile("air", emptyList(), if (fork) part.airLabel else "Air"))
    val seen = mutableSetOf<String>()
    val singles = mutableListOf<String>()
    for (a in part.adjusters) {
        if (a.id in seen) continue
        seen += a.id
        val p = a.partner
        // Two dials that are not one inside the other are drawn side by side.
        if (p != null && (a.outer || part.adjuster(p)!!.outer)) {
            seen += p
            val group = if (a.outWord == "faster") "Rebound" else "Compression"
            tiles += io.github.pr0zak.avinoxsync.suspension.Tile("pair", listOf(a.id), group)
        } else singles += a.id
    }
    // Compression and rebound in tiles of their own when there are more than two; else side by side.
    val groups = if (singles.size > 2) singles.groupBy { part.adjuster(it)!!.outWord == "faster" }.values.flatMap { it.chunked(2) } else singles.chunked(2)
    groups.forEach { ids ->
        val kinds = ids.map { if (part.adjuster(it)!!.outWord == "faster") "Rebound" else "Compression" }.toSet()
        tiles += io.github.pr0zak.avinoxsync.suspension.Tile("dials", ids, kinds.singleOrNull() ?: "Dials")
    }
    if (tiles.size % 2 == 1 && tiles.any { it.type == "pair" }) tiles += io.github.pr0zak.avinoxsync.suspension.Tile("legend", emptyList(), "")
    return tiles.chunked(2).map { io.github.pr0zak.avinoxsync.suspension.LayoutRow(null, it) }
}

@Composable
private fun PartPanel(kit: Kit, fork: Boolean, setup: Setup, active: Profile?, onDial: (Adj) -> Unit, onAir: () -> Unit, onSpacers: () -> Unit, onInfo: () -> Unit, onLever: (String) -> Unit) {
    val c = Avx.c
    val part = kit.part(fork)
    val sagMm = part.sag.strokeMm * part.sag.targetPct / 100
    val spec = listOfNotNull(
        part.name,
        if (fork) part.travelMm?.let { "$it mm" } else kit.bike.shockSize,
        "sag ${part.sag.targetPct}% (${"%.2f".format(sagMm / 25.4)}\")",
    ).joinToString(" · ")
    val ap = active?.setup
    val layout = layoutOf(kit, fork)
    val hasLeverTile = layout.any { r -> r.tiles.any { it.type == "lever" } }
    Panel {
        PartHead(if (fork) "Fork" else "Shock", spec, onInfo)
        layout.forEachIndexed { i, row ->
            if (row.note != null) ViewNote(row.note) else if (i == 0) Spacer(Modifier.height(8.dp)) else Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.tiles.forEach { t ->
                    when (t.type) {
                        "air" -> DialTile(Modifier.weight(1f), t.label.ifBlank { "Air" }, badge = delta(setup.psi(fork), ap?.psi(fork), "psi"), onClick = onAir) {
                            if (fork) {
                                AirCap(hueOf(part.airHue), Modifier.size(104.dp))
                                ValueLine(listOf(Triple("Air", "${setup.psi(true)}", "psi")), changed = listOf("Air").filter { ap != null && setup.psi(true) != ap.psi(true) })
                            } else {
                                Box(Modifier.height(64.dp), contentAlignment = Alignment.Center) {
                                    Num("${setup.psi(false)}", 36, unit = "psi", color = if (ap != null && setup.psi(false) != ap.psi(false)) c.warn else c.ink)
                                }
                            }
                            SpacerButton(part, setup, ap, onSpacers)
                            if (!hasLeverTile) part.lever?.let { l ->
                                Lbl(l.label, Modifier.padding(bottom = 4.dp))
                                LeverSwitch(l.positions, setup.lever(fork) ?: l.positions.first(), onLever)
                            }
                        }
                        "pair" -> {
                            val one = kit.adj(fork, t.of.first())!!
                            val two = kit.partner(one)!!
                            val outer = if (one.a.outer) one else two
                            val inner = if (outer == one) two else one
                            DialTile(Modifier.weight(1f), t.label, badge = pairBadge(setup, ap, outer, inner), onClick = { onDial(inner) }) {
                                if (outer.max != null && inner.max != null) {
                                    ConcentricDial(setup.get(outer), outer.max!!, setup.get(inner), inner.max!!, outer.hue, Modifier.size(104.dp), innerHue = inner.hue, numbers = false, outerHex = outer.a.tool != null, innerHex = inner.a.tool != null,
                                        outerProfile = ap?.get(outer), innerProfile = ap?.get(inner))
                                }
                                ValueLine(listOf(Triple(outer.a.short, setup.shown(outer), outer.ofMax()), Triple(inner.a.short, setup.shown(inner), inner.ofMax())),
                                    changed = changedNames(setup, ap, outer, inner))
                            }
                        }
                        "lever" -> DialTile(Modifier.weight(1f), t.label.ifBlank { part.lever?.label ?: "Lever" }, badge = null, onClick = null) {
                            part.lever?.let { l ->
                                Spacer(Modifier.height(8.dp))
                                Lbl(l.label, Modifier.padding(bottom = 4.dp))
                                LeverSwitch(l.positions, setup.lever(fork) ?: l.positions.first(), onLever)
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        "dials" -> {
                            val adjs = t.of.mapNotNull { kit.adj(fork, it) }
                            DialTile(Modifier.weight(1f), t.label.ifBlank { "Dials" }, badge = pairBadge(setup, ap, *adjs.toTypedArray()), onClick = null) {
                                Row {
                                    adjs.forEach { a ->
                                        Column(
                                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { onDial(a) },
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            val max = a.max
                                            if (max != null) AdjusterDial(setup.get(a), max, a.hue, Modifier.size(70.dp), profile = ap?.get(a), numbers = false, hex = a.a.tool != null)
                                            ValueLine(listOf(Triple(a.a.short, setup.shown(a), a.ofMax())), changed = changedNames(setup, ap, a))
                                        }
                                    }
                                }
                            }
                        }
                        else -> Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).border(1.dp, c.line, RoundedCornerShape(14.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("Outer ring = high speed", "Inner knob = low speed", "0 = turned fully clockwise", "Count clicks out ↺").forEach {
                                Text(it, fontSize = 11.5.sp, color = c.ink2)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The bike the setup is for, with a way to pick another. */
@Composable
private fun BikeRow(kit: Kit, onClick: () -> Unit) {
    val c = Avx.c
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.panel).border(1.dp, c.line, RoundedCornerShape(14.dp))
            .clickable(onClickLabel = "Pick the bike", role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Lbl("Bike")
                Text(kit.bike.name, fontWeight = FontWeight.SemiBold, color = c.ink)
                if (!kit.stock) Text(
                    listOfNotNull(
                        kit.fork.takeIf { it.id != kit.bike.fork }?.let { "Fork fitted: ${it.name}" },
                        kit.shock.takeIf { it.id != kit.bike.shock }?.let { "Shock fitted: ${it.name}" },
                    ).joinToString(" · "),
                    fontSize = 12.sp, color = c.ink2,
                )
            }
            Text("Change", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.accent)
        }
        kit.bike.missing?.let { Text(it, fontSize = 12.sp, color = c.ink2, modifier = Modifier.padding(top = 4.dp)) }
    }
}

@Composable
private fun BikeSheet(catalog: Catalog, kit: Kit, onPick: (Kit) -> Unit, onDone: () -> Unit) {
    val c = Avx.c
    @Composable
    fun option(on: Boolean, title: String, lines: List<Pair<String, Color>>, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(if (on) c.accentSoft else c.panel2)
                .border(1.dp, if (on) c.accent.copy(alpha = 0.5f) else c.line, RoundedCornerShape(12.dp))
                .selectable(selected = on, role = Role.RadioButton, onClick = onClick).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = if (on) c.accent else c.ink)
                lines.forEach { (t, col) -> Text(t, fontSize = 12.sp, color = col) }
            }
            if (on) Icon(Icons.Filled.CheckCircle, null, tint = c.accent, modifier = Modifier.size(20.dp))
        }
    }
    SheetTitle("Your bike")
    Text("Each bike and each fitted part keeps its own dials and profiles.", fontSize = 12.5.sp, color = c.ink2)
    Spacer(Modifier.height(10.dp))
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        catalog.bikes.forEach { b ->
            val fork = catalog.fork(b.fork)!!
            val shock = catalog.shock(b.shock)!!
            option(b.id == kit.bike.id, b.name, listOf(
                "${fork.short} · ${shock.short}${b.shockSize?.let { " $it" } ?: ""}" to c.ink2,
                (if (b.status == "full") "Every setting published" else "Some settings not published") to (if (b.status == "full") c.mute else c.warn),
            )) { onPick(catalog.kit(b.id)) }
        }
        for (forkSide in listOf(true, false)) {
            Spacer(Modifier.height(10.dp))
            val now = kit.part(forkSide)
            val stockId = if (forkSide) kit.bike.fork else kit.bike.shock
            PartPicker(
                if (forkSide) "Fork fitted" else "Shock fitted${kit.bike.shockSize?.let { " (this bike takes $it)" } ?: ""}",
                if (forkSide) catalog.forksFor(kit.bike) else catalog.shocksFor(kit.bike), now.id, stockId,
            ) { id ->
                if (id != now.id) onPick(if (forkSide) catalog.kit(kit.bike.id, id, kit.shock.id) else catalog.kit(kit.bike.id, kit.fork.id, id, kit.fork.sag.strokeMm))
            }
            if (now.id == stockId) continue
            if (forkSide && now.travels.size > 1) {
                Text("Fork travel (mm)", fontSize = 13.sp, color = c.ink2, modifier = Modifier.padding(top = 4.dp))
                Segmented(now.travels.sorted().map { mmText(it) to mmText(it) }, mmText(now.sag.strokeMm)) { mm ->
                    onPick(catalog.kit(kit.bike.id, now.id, kit.shock.id, mm.toDouble()))
                }
            }
            val fit = if (forkSide) kit.bike.forkNote?.takeIf { now.sag.strokeMm > 160 } else kit.bike.fitNotes[now.id]
            listOfNotNull(fit, now.note).forEach { Text(it, fontSize = 12.sp, color = c.ink2) }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp)) { Text("Done", fontWeight = FontWeight.SemiBold) }
    }
}

/** A labelled field that opens the list of parts: the bike's own first, then a heading per maker. */
@Composable
private fun PartPicker(label: String, parts: List<Part>, picked: String, stockId: String, onPick: (String) -> Unit) {
    val c = Avx.c
    var open by remember { mutableStateOf(false) }
    fun full(p: Part) = if (p.id == stockId) "${p.name} (stock)" else p.name
    Column {
        Text(label, fontSize = 13.sp, color = c.ink2)
        Spacer(Modifier.height(6.dp))
        Box {
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().clip(shape).background(c.panel2).border(1.dp, c.line, shape)
                    .clickable(role = Role.DropdownList, onClickLabel = "Pick a part") { open = true }.heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(parts.firstOrNull { it.id == picked }?.let { full(it) } ?: "", color = c.ink, modifier = Modifier.weight(1f))
                Icon(Icons.Filled.KeyboardArrowDown, null, tint = c.accent)
            }
            // A menu as tall as the screen runs under the navigation bar, and its last rows cannot be reached.
            val tallest = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.6f).dp
            DropdownMenu(open, { open = false }, Modifier.heightIn(max = tallest), shape = shape, containerColor = c.panel, border = androidx.compose.foundation.BorderStroke(1.dp, c.line)) {
                @Composable
                fun item(p: Part, text: String) = DropdownMenuItem(
                    { Text(text, color = if (p.id == picked) c.accent else c.ink) }, { open = false; onPick(p.id) },
                    trailingIcon = { if (p.id == picked) Icon(Icons.Filled.Check, "Picked", tint = c.accent, modifier = Modifier.width(20.dp)) },
                )
                parts.firstOrNull { it.id == stockId }?.let { item(it, full(it)) }
                // The maker is the first word of every name in the catalog.
                for ((maker, list) in parts.filter { it.id != stockId }.groupBy { it.name.substringBefore(' ') }) {
                    Text(maker, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.ink2,
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 2.dp).semantics { heading() })
                    list.forEach { item(it, it.name.substringAfter(' ')) }
                }
            }
        }
    }
}

/** The volume spacers or tokens in the Air tile, a button of its own; nothing when the maker gives no limit for this size. */
@Composable
private fun SpacerButton(part: Part, setup: Setup, profile: Setup?, onClick: () -> Unit) {
    val c = Avx.c
    val sp = part.spacers ?: return
    val max = part.spacerRow?.max ?: return
    val n = setup.spacers(part.fork)
    val was = profile?.spacers(part.fork) ?: Setup.UNSET
    Box(
        Modifier.padding(vertical = 4.dp).heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp)).background(c.panel).border(1.dp, c.line, RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = "Set the ${sp.inText}", onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { ValueLine(listOf(Triple(sp.brief, sp.number(n), if (n < 0) "" else "/${sp.number(max)}")), changed = if (was >= 0 && was != n) listOf(sp.brief) else emptyList()) }
}

@Composable
private fun PartHead(title: String, spec: String, onInfo: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = "Show details", onClick = onInfo).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = AvxType.num(21, FontWeight.Bold), color = Avx.c.ink)
        Spacer(Modifier.width(8.dp))
        Text(spec, fontSize = 11.sp, lineHeight = 14.sp, color = Avx.c.mute, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text("›", fontSize = 24.sp, color = Avx.c.accent, modifier = Modifier.padding(horizontal = 6.dp).clearAndSetSemantics { })
    }
}

@Composable
private fun ViewNote(text: String) {
    Row(Modifier.padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Visibility, null, Modifier.size(13.dp), tint = Avx.c.mute)
        Spacer(Modifier.width(5.dp))
        Text(text, fontSize = 11.5.sp, color = Avx.c.mute)
    }
}

@Composable
private fun DialTile(modifier: Modifier, label: String, badge: String?, onClick: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    val c = Avx.c
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(c.panel2).border(1.dp, c.line, RoundedCornerShape(14.dp))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
    ) {
        Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Lbl(label, Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 2.dp))
            content()
        }
        if (badge != null) {
            Text(badge, color = c.warn, style = AvxType.mono, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(6.dp))
                    .background(c.warn.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}

@Composable
private fun ValueLine(items: List<Triple<String, String, String>>, changed: List<String>) {
    val c = Avx.c
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
        items.forEach { (name, v, unit) ->
            Row(verticalAlignment = Alignment.Bottom) {
                Text("$name ", style = AvxType.mono, fontSize = 11.5.sp, color = c.mute, modifier = Modifier.padding(bottom = 2.dp))
                Text(v, style = AvxType.num(18), color = if (name in changed) c.warn else c.ink)
                Text(unit, fontSize = 11.sp, color = c.ink2, modifier = Modifier.padding(bottom = 2.dp))
            }
        }
    }
}

@Composable
private fun LeverSwitch(positions: List<String>, value: String, onChange: (String) -> Unit) {
    val c = Avx.c
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.app).border(1.dp, c.line, RoundedCornerShape(10.dp)).padding(3.dp)) {
        // The first position is open (mint); the firmer ones are amber.
        positions.mapIndexed { i, v -> v to (if (i == 0) c.accent else c.warn) }.forEach { (v, col) ->
            val on = value == v
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) col else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onChange(v) }.padding(vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) { Text(v, style = AvxType.mono, fontSize = 11.5.sp, color = if (!on) c.ink2 else if (v == positions.first()) c.accentInk else Color(0xFF14181C)) }
        }
    }
}

@Composable
private fun Segmented(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val c = Avx.c
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.panel2).border(1.dp, c.line, RoundedCornerShape(12.dp)).padding(3.dp)) {
        options.forEach { (k, label) ->
            val on = k == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (on) c.ink else Color.Transparent)
                    .clickable { onSelect(k) }.padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (on) c.app else c.ink2, maxLines = 1) }
        }
    }
}

@Composable
private fun StepButton(top: String, bottom: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Avx.c
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(c.panel2).border(1.dp, c.line, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(top, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = if (enabled) c.ink else c.mute, textAlign = TextAlign.Center)
        Text(bottom, fontSize = 11.sp, color = c.mute)
    }
}

/** The "how far to turn" box. */
@Composable
private fun TurnHint(text: String, ok: Boolean) {
    val c = Avx.c
    val col = if (ok) c.accent else c.warn
    Row(
        // One line in the dial and air sheets; a fixed minimum height so the sheet does not
        // change size as the hint changes.
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).background(col.copy(alpha = 0.12f))
            .border(1.dp, col.copy(alpha = 0.35f), RoundedCornerShape(14.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (ok) "✓" else "↻", fontSize = 20.sp, color = col)
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 13.sp, color = c.ink)
    }
}

/** A sheet's title. */
@Composable
private fun SheetTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = AvxType.num(24, FontWeight.Bold), color = Avx.c.ink, modifier = modifier)
}

/** Primary (mint) and secondary (outlined) sheet buttons. */
@Composable
private fun SheetButtons(secondary: String, secondaryEnabled: Boolean, onSecondary: () -> Unit, primary: String, onPrimary: () -> Unit) {
    val c = Avx.c
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = onSecondary, enabled = secondaryEnabled, modifier = Modifier.weight(1f).height(48.dp),
            shape = RoundedCornerShape(14.dp), border = androidx.compose.foundation.BorderStroke(1.dp, c.line)) {
            Text(secondary, color = if (secondaryEnabled) c.ink else c.mute)
        }
        Button(onClick = onPrimary, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text(primary, fontWeight = FontWeight.SemiBold) }
    }
}

/** [text] with room for [other] too, so the sheet keeps its height when switching between a pair of dials. */
@Composable
private fun SteadyText(text: String, other: String?, align: TextAlign = TextAlign.Start) {
    Box(Modifier.fillMaxWidth()) {
        if (other != null && other != text) Text(other, fontSize = 12.5.sp, textAlign = align, modifier = Modifier.fillMaxWidth().alpha(0f).clearAndSetSemantics { })
        Text(text, fontSize = 12.5.sp, color = Avx.c.ink2, textAlign = align, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun DialSheet(kit: Kit, adj: Adj, setup: Setup, active: Profile?, onSwitch: (Adj) -> Unit, onChange: (Adj, Int) -> Unit, onUnset: (Adj) -> Unit, onDone: () -> Unit) {
    val v = setup.get(adj)
    val pv = active?.setup?.get(adj)
    val partner = kit.partner(adj)
    val part = if (adj.fork) "Fork" else "Shock"
    val group = if (adj.rebound) "rebound" else "compression"
    Text(
        if (partner != null || adj.a.short.equals(group, ignoreCase = true)) "$part $group" else "$part $group (${adj.a.short})",
        style = AvxType.num(24, FontWeight.Bold), color = Avx.c.ink,
    )
    SteadyText(adj.a.where, partner?.a?.where)
    // A concentric pair is drawn as one; two separate dials share only the switch.
    val outer = partner?.let { p -> listOf(adj, p).firstOrNull { it.a.outer } }
    val inner = outer?.let { if (it == adj) partner else adj }
    if (partner != null) {
        Spacer(Modifier.height(10.dp))
        val pair = if (outer != null && inner != null) listOf(outer, inner) else kit.adjs.filter { it == adj || it == partner }
        Segmented(pair.map { it.key to "${it.a.short} · ${it.a.tool ?: it.a.part}" }, adj.key) { k -> kit.adj(k)?.let(onSwitch) }
    }
    val max = adj.max
    val onPart = kit.part(adj.fork)
    Spacer(Modifier.height(10.dp))
    // Where the dial sits on the part, beside the dial itself.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val locator = minOf(maxWidth * 0.275f, 110.dp)
        val dial = minOf(if (onPart.drawing != null) maxWidth - locator - 6.dp else maxWidth, 300.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            DialLocator(onPart, adj, Modifier.width(locator))
            // The bottom of the dial square is empty (the gap in the sweep), so let it overhang the text below.
            val square = Modifier.wrapContentHeight(Alignment.Top, unbounded = true).size(dial)
            if (max != null) Box(Modifier.width(dial).height(dial * 0.87f), contentAlignment = Alignment.TopCenter) {
                if (outer != null && inner != null && outer.max != null && inner.max != null) {
                    ConcentricDial(
                        setup.get(outer), outer.max!!, setup.get(inner), inner.max!!, outer.hue, square,
                        outerProfile = active?.setup?.get(outer), innerProfile = active?.setup?.get(inner), innerHue = inner.hue,
                        outerHex = outer.a.tool != null, innerHex = inner.a.tool != null,
                        focus = if (adj == outer) DialFocus.Outer else DialFocus.Inner, arrows = adj.a.outWord to adj.a.inWord,
                        labelColor = Avx.c.ink2,
                    ) { onChange(adj, it) }
                } else {
                    // A dial of its own per adjuster: switching between two is not a turn, so no click or glow.
                    key(adj.key) { AdjusterDial(v, max, adj.hue, square, profile = pv, every = if (max <= 8) 1 else 2, hex = adj.a.tool != null, arrows = adj.a.outWord to adj.a.inWord, labelColor = Avx.c.ink2) { onChange(adj, it) } }
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    SteadyText(adj.a.what, partner?.a?.what, TextAlign.Center)
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StepButton("↻ 1 click in", adj.a.inWord, Modifier.weight(1f)) { onChange(adj, if (v < 0) 0 else v - 1) }
        Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(setup.shown(adj), style = AvxType.num(48, FontWeight.Bold), color = Avx.c.ink)
            Lbl(if (v < 0) "not set" else if (max != null) "of $max out" else "clicks out")
        }
        StepButton("1 click out ↺", adj.a.outWord, Modifier.weight(1f)) { onChange(adj, if (v < 0) 0 else v + 1) }
    }
    Spacer(Modifier.height(16.dp))
    // The way back to the profile is on the Reset button: the value, and the clicks and
    // direction (↻ clockwise, ↺ counter-clockwise) when the dial is off it.
    val back = if (pv == null || pv == v || v < 0 || pv < 0) "" else " · ${kotlin.math.abs(v - pv)} ${if (pv < v) "↻" else "↺"}"
    SheetButtons(if (pv != null) "Reset to ${clicksText(pv)}$back" else "Reset", pv != null && pv != v, { pv?.let { if (it < 0) onUnset(adj) else onChange(adj, it) } }, "Done", onDone)
}

@Composable
private fun AirSheet(kit: Kit, fork: Boolean, setup: Setup, active: Profile?, onChange: (Setup) -> Unit, onDone: () -> Unit) {
    val part = kit.part(fork)
    val v = setup.psi(fork)
    // The most that can be set now: the profile's pressure can be above the maximum with these spacers.
    val pv = active?.setup?.psi(fork)?.coerceAtMost(part.maxPsi(setup.spacers(fork)))
    val step = part.sag.psiStep
    fun set(x: Int) { onChange(setup.withPsi(kit, fork, x)) }
    SheetTitle(if (fork) "Fork air" else "Shock air")
    Text(part.airWhere, fontSize = 12.5.sp, color = Avx.c.ink2)
    Spacer(Modifier.height(18.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StepButton("− $step", "softer", Modifier.weight(1f)) { set(v - step) }
        Column(Modifier.width(120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$v", style = AvxType.num(56, FontWeight.Bold), color = AirOrange)
            Lbl("psi")
        }
        StepButton("+ $step", "firmer", Modifier.weight(1f)) { set(v + step) }
    }
    Spacer(Modifier.height(14.dp))
    val sagMm = part.sag.strokeMm * part.sag.targetPct / 100
    Text(
        "Target sag ${part.sag.targetPct}%, about ${"%.2f".format(sagMm / 25.4)}\" (${"%.0f".format(sagMm)} mm) of ${part.sag.what}.",
        fontSize = 13.sp, color = Avx.c.ink,
    )
    Text(
        "After adding air, compress it about 25% of travel 10 times to equalize the chambers, then check again.",
        fontSize = 12.5.sp, color = Avx.c.ink2,
    )
    Spacer(Modifier.height(16.dp))
    val back = if (pv == null || pv == v) "" else " · ${if (pv > v) "+" else "−"}${kotlin.math.abs(pv - v)}"
    SheetButtons(if (pv != null) "Reset to $pv$back" else "Reset", pv != null && pv != v, { pv?.let { set(it) } }, "Done", onDone)
}

/** How many volume spacers or tokens are fitted, with the maker's factory count and limits. */
@Composable
private fun SpacerSheet(kit: Kit, fork: Boolean, setup: Setup, active: Profile?, onChange: (Setup) -> Unit, onDone: () -> Unit) {
    val part = kit.part(fork)
    val sp = part.spacers ?: return
    val row = part.spacerRow ?: return
    val v = setup.spacers(fork)
    val stock = row.stock ?: Setup.UNSET
    val pv = active?.setup?.spacers(fork)?.takeIf { it >= 0 }?.coerceAtMost(row.max)
    fun set(x: Int) { onChange(setup.withSpacers(kit, fork, x.coerceAtLeast(0))) }
    val size = "${mmText(row.mm)} mm of ${if (fork) "travel" else "stroke"}"
    SheetTitle("${if (fork) "Fork" else "Shock"} ${sp.inText}")
    Text(if (sp.position) "A higher position gives more support near the end of the stroke." else "${if (sp.name.endsWith("s")) "They fill part of the air chamber and add" else "It fills part of the air chamber and adds"} support near the end of the ${if (fork) "travel" else "stroke"}.",
        fontSize = 12.5.sp, color = Avx.c.ink2)
    Spacer(Modifier.height(18.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StepButton("− ${sp.number(1)}", "less support", Modifier.weight(1f), enabled = v != 0) { set(if (v < 0) stock.coerceAtLeast(0) else v - 1) }
        // Read out again after each step.
        Column(Modifier.widthIn(min = 120.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(sp.number(v), style = AvxType.num(56, FontWeight.Bold), color = Avx.c.ink, maxLines = 1, softWrap = false)
            Lbl(if (v < 0) "not set" else "of ${sp.text(row.max)}")
        }
        // From not set, both buttons start at the factory count, or 0.
        StepButton("+ ${sp.number(1)}", "more support", Modifier.weight(1f), enabled = v < row.max) { set(if (v < 0) stock.coerceAtLeast(0) else v + 1) }
    }
    Spacer(Modifier.height(14.dp))
    Text(
        "At $size: ${if (stock >= 0) "${sp.text(stock)} from the factory, " else ""}${sp.text(row.max)} at most." +
            if (stock < 0) " The factory setting depends on the bike." else "",
        fontSize = 13.sp, color = Avx.c.ink,
    )
    sp.psiHi?.takeIf { it.first <= row.max }?.let { (from, psi) ->
        Text("With ${sp.text(from)} or more, the maximum pressure is $psi psi. The app lowers a higher pressure to $psi psi.", fontSize = 13.sp, color = Avx.c.ink, modifier = Modifier.padding(top = 4.dp))
    }
    sp.note?.let { Text(it, fontSize = 12.5.sp, color = Avx.c.ink2, modifier = Modifier.padding(top = 4.dp)) }
    Text("Let out all the air before opening the ${if (fork) "fork" else "shock"}. A change here also affects sag.", fontSize = 12.5.sp, color = Avx.c.ink2, modifier = Modifier.padding(top = 4.dp))
    Spacer(Modifier.height(16.dp))
    SheetButtons(if (pv != null) "Reset to ${sp.number(pv)}" else "Reset", pv != null && pv != v, { pv?.let { set(it) } }, "Done", onDone)
}

/** The maker's manuals for a part, one per model year; each opens in the browser. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualLinks(side: String, part: Part) {
    if (part.manuals.isEmpty()) return
    val context = LocalContext.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    // "FOX manual  2025 ↗  2026 ↗": the shared words once, then a link per year.
    part.manuals.groupBy { it.label.substringBeforeLast(' ') }.forEach { (title, list) ->
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("$side: $title", fontSize = 12.sp, color = Avx.c.ink2, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 4.dp))
            list.forEach { m ->
                Box(
                    Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClickLabel = "Open in the browser") {
                            // A phone without a browser has nothing to open it with.
                            runCatching { uri.openUri(m.url) }.onFailure {
                                android.widget.Toast.makeText(context, "No app on this phone opens web pages.", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }.semantics { contentDescription = "$side: ${m.label}" }.padding(6.dp),
                ) { Text("${m.label.substringAfterLast(' ')} ↗", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Avx.c.accent) }
            }
        }
    }
}

/** What the catalog knows about a part: drawing, sizes and limits, its dials, and the maker's manuals. */
@Composable
private fun PartSheet(kit: Kit, fork: Boolean, setup: Setup, onDone: () -> Unit) {
    val part = kit.part(fork)
    val c = Avx.c
    val s = part.sag
    SheetTitle(part.name)
    Text(if (part.fork) "Fork" else "Shock", fontSize = 12.5.sp, color = c.ink2)
    Spacer(Modifier.height(14.dp))
    val facts = buildList {
        val sizes = part.sizes.sorted()
        add((if (part.fork) "Travel" else "Stroke") to "${mmText(s.strokeMm)} mm" + if (sizes.size > 1) "\nSizes: ${sizes.joinToString(", ") { mmText(it) }} mm" else "")
        add("Target sag" to "${s.targetPct}% = ${"%.1f".format(s.strokeMm * s.targetPct / 100)} mm")
        add("Maximum pressure" to "${part.maxPsi(setup.spacers(part.fork))} psi")
        part.spacers?.let { sp ->
            val row = part.spacerRow ?: return@let
            val stock = row.stock ?: Setup.UNSET
            add(sp.name to "${sp.text(row.max)} at most" + if (stock >= 0) ", ${sp.text(stock)} from the factory" else "")
        }
        part.lever?.let { add(it.label to it.positions.joinToString(" / ")) }
        add("Air valve" to part.airWhere)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        DialLocator(part, null, Modifier.width(132.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            facts.forEach { (label, value) ->
                Column(Modifier.semantics(mergeDescendants = true) { }) {
                    Text(label, fontSize = 11.5.sp, lineHeight = 15.sp, color = c.ink2)
                    Text(value, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                }
            }
        }
    }
    Spacer(Modifier.height(18.dp))
    Text("Dials", style = AvxType.num(18, FontWeight.Bold), color = c.ink, modifier = Modifier.semantics { heading() })
    part.adjusters.forEach { a ->
        Column(Modifier.padding(top = 8.dp).semantics(mergeDescendants = true) { }) {
            Text("${a.short} · ${a.tool ?: a.part} · ${a.max?.let { "$it clicks" } ?: "click count not published"}", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
            Text(a.what, fontSize = 12.5.sp, color = c.ink2)
            Text(a.where, fontSize = 12.5.sp, color = c.ink2)
        }
    }
    part.note?.let { Text(it, fontSize = 12.5.sp, color = c.ink2, modifier = Modifier.padding(top = 12.dp)) }
    if (part.manuals.isNotEmpty()) {
        Spacer(Modifier.height(18.dp))
        Text("Maker's pages", style = AvxType.num(18, FontWeight.Bold), color = c.ink, modifier = Modifier.semantics { heading() })
        ManualLinks(if (part.fork) "Fork" else "Shock", part)
    }
    Spacer(Modifier.height(16.dp))
    Button(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp)) { Text("Done", fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun RiderSheet(kit: Kit, setup: Setup, onChange: (Setup) -> Unit, onDone: () -> Unit) {
    val base = baseline(kit, setup.weightLbs, setup.style, setup.wheel, setup)
    SheetTitle("Rider and bike")
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Weight with gear", color = Avx.c.ink2, modifier = Modifier.weight(1f))
        Num("${Units.weight(setup.weightLbs)}", 24, unit = Units.weightUnit, color = Avx.c.accent)
    }
    Slider(
        setup.weightLbs.toFloat(), { onChange(setup.copy(weightLbs = it.toInt())) }, valueRange = 120f..260f, steps = 139,
        colors = androidx.compose.material3.SliderDefaults.colors(
            thumbColor = Avx.c.accent, activeTrackColor = Avx.c.accent, inactiveTrackColor = Avx.c.panel2,
            activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
        ),
    )
    Lbl("Riding style")
    Spacer(Modifier.height(6.dp))
    Segmented(listOf("balanced" to "Balanced", "plush" to "Plush", "enduro" to "Enduro", "park" to "Park"), setup.style) { onChange(setup.copy(style = it)) }
    Spacer(Modifier.height(10.dp))
    Lbl("Rear wheel")
    Spacer(Modifier.height(6.dp))
    Segmented(kit.bike.wheels.mapIndexed { i, w -> w to ((if (w == "mullet") "27.5\" mullet" else "$w\"") + if (i == 0) " (stock)" else "") }, setup.wheel) { onChange(setup.copy(wheel = it)) }
    if (setup.wheel != kit.bike.wheels.first()) {
        Text("Also set the wheel size in Avinox Ride.", fontSize = 12.5.sp, color = Avx.c.warn, modifier = Modifier.padding(top = 6.dp))
    }
    Spacer(Modifier.height(14.dp))
    Lbl("Suggested start")
    Text(
        listOf(true, false).joinToString("\n") { f ->
            "${if (f) "Fork" else "Shock"} ${base.psi(f)} psi · " + kit.adjs.filter { it.fork == f }.joinToString(" · ") { "${it.a.short} ${base.shown(it)}" }
        },
        style = AvxType.mono, color = Avx.c.ink2, modifier = Modifier.padding(top = 2.dp),
    )
    Spacer(Modifier.height(12.dp))
    SheetButtons("Set dials to this", true, { onChange(base.copy(lever = setup.lever, forkLever = setup.forkLever)); onDone() }, "Done", onDone)
}

@Composable
private fun ProfileSheet(
    kit: Kit,
    profiles: List<Profile>,
    activeName: String,
    changes: List<Change>,
    onLoad: (Profile) -> Unit,
    onSave: () -> Unit,
    onSaveNew: () -> Unit,
    onDelete: (Profile) -> Unit,
    onDetach: () -> Unit,
    onCompare: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf<Profile?>(null) }
    val hasActive = profiles.any { it.name == activeName }
    Row(verticalAlignment = Alignment.CenterVertically) {
        SheetTitle("Setup profiles", Modifier.weight(1f))
        TextButton(onClick = onCompare) { Text("Compare") }
    }
    if (hasActive && changes.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Avx.c.warn.copy(alpha = 0.12f)).border(1.dp, Avx.c.warn.copy(alpha = 0.35f), RoundedCornerShape(14.dp)).padding(12.dp)) {
            Text("${changes.size} unsaved ${if (changes.size == 1) "change" else "changes"} from \"$activeName\"", fontWeight = FontWeight.Bold, color = Avx.c.warn)
            changes.forEach { c ->
                Text("${c.label}: ${c.was} → ${c.now}${if (c.unit == "psi") " psi" else ""}", style = AvxType.mono, color = Avx.c.ink)
            }
            Spacer(Modifier.height(8.dp))
            Button(shape = AvxButtonShape, onClick = onSave, modifier = Modifier.fillMaxWidth()) { Text("Save to \"$activeName\"") }
        }
    }
    Spacer(Modifier.height(10.dp))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        profiles.forEach { p ->
            val on = p.name == activeName
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (on) Avx.c.accentSoft else Avx.c.panel2)
                    .border(1.dp, if (on) Avx.c.accent.copy(alpha = 0.5f) else Avx.c.line, RoundedCornerShape(12.dp))
                    .clickable { onLoad(p) }.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontWeight = FontWeight.SemiBold, color = if (on) Avx.c.accent else Avx.c.ink)
                    Text(
                        "Fork ${p.setup.forkPsi} psi · ${p.setup.dialsText(kit, true)}  ·  Shock ${p.setup.shockPsi} psi · ${p.setup.dialsText(kit, false)}",
                        style = AvxType.mono, fontSize = 11.sp, color = Avx.c.ink2,
                    )
                }
                if (on) Icon(Icons.Filled.CheckCircle, null, tint = Avx.c.accent, modifier = Modifier.size(20.dp))
                IconButton(onClick = { confirmDelete = p }) { Icon(Icons.Filled.Delete, "Delete ${p.name}", tint = Avx.c.mute, modifier = Modifier.size(18.dp)) }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(shape = AvxButtonShape, onClick = onSaveNew, modifier = Modifier.weight(1f).height(46.dp)) { Text("Save as new…") }
        OutlinedButton(shape = AvxButtonShape, onClick = onDetach, enabled = hasActive, modifier = Modifier.weight(1f).height(46.dp)) { Text("No profile") }
    }
    Text("Fork values read ${dialNames(kit, true)}, shock ${dialNames(kit, false)}, in clicks out.", fontSize = 11.5.sp,
        color = Avx.c.mute, modifier = Modifier.padding(top = 8.dp))

    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"${p.name}\"?") },
            text = { Text("Deletes the profile on the phone and on the dashboard.") },
            confirmButton = { Button(shape = AvxButtonShape, onClick = { onDelete(p); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DiagnoseSheet(kit: Kit, setup: Setup, onApply: (String, (Setup) -> Setup) -> Unit) {
    var picked by remember { mutableStateOf<Symptom?>(null) }
    SheetTitle("What does it feel like?")
    Spacer(Modifier.height(10.dp))
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val fitting = SYMPTOMS.filter { it.fits(kit, setup) }
        if (fitting.isEmpty()) Text(if (SYMPTOMS.any { it.fits(kit) }) "The symptoms for this bike use dials that are not set yet (shown as —)." else "No symptom here applies to this bike's dials.", fontSize = 13.sp, color = Avx.c.ink2)
        fitting.forEach { s ->
            val on = picked?.id == s.id
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (on) Avx.c.accentSoft else Avx.c.panel2)
                    .border(1.dp, if (on) Avx.c.accent.copy(alpha = 0.5f) else Avx.c.line, RoundedCornerShape(12.dp))
                    .clickable { picked = if (on) null else s }.padding(12.dp),
            ) {
                Text(s.name, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    color = Avx.c.ink)
                if (on) {
                    Spacer(Modifier.height(4.dp))
                    Text(s.summary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Avx.c.ink)
                    Text(s.remedy(kit, setup), fontSize = 13.sp, color = Avx.c.ink2)
                    Spacer(Modifier.height(8.dp))
                    val fixes = listOfNotNull(
                        if (s.dialsFit(kit, setup)) s.action(kit) to { x: Setup -> s.apply(kit, x) } else null,
                        s.spacerAction(kit, setup)?.let { it to { x: Setup -> s.applySpacers(kit, x) } },
                    )
                    fixes.forEach { (what, change) ->
                        Button(onClick = { onApply(what, change) }, contentPadding = PaddingValues(horizontal = 14.dp), shape = RoundedCornerShape(12.dp)) { Text("Apply: $what") }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CompareDialog(kit: Kit, current: Setup, profiles: List<Profile>, onDismiss: () -> Unit) {
    val options = listOf(Profile("Current dials", current)) + profiles
    var a by remember { mutableStateOf(0) }
    var b by remember { mutableStateOf(if (options.size > 1) 1 else 0) }
    val pa = options[a.coerceIn(0, options.lastIndex)].setup
    val pb = options[b.coerceIn(0, options.lastIndex)].setup
    val rows = buildList {
        add(Triple("Fork air", pa.forkPsi, pb.forkPsi))
        kit.adjs.filter { it.fork }.forEach { add(Triple(it.label, pa.get(it), pb.get(it))) }
        add(Triple("Shock air", pa.shockPsi, pb.shockPsi))
        kit.adjs.filter { !it.fork }.forEach { add(Triple(it.label, pa.get(it), pb.get(it))) }
    }
    val rebound = kit.adjs.filter { it.rebound }.map { it.label }.toSet()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compare setups") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(a to { i: Int -> a = i }, b to { i: Int -> b = i }).forEachIndexed { k, (idx, set) ->
                        Column(Modifier.weight(1f)) {
                            Text(if (k == 0) "A (tap to change)" else "B (tap to change)", style = AvxType.label, color = Avx.c.mute)
                            Text(options[idx].name, maxLines = 1, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Avx.c.panel2)
                                    .clickable { set((idx + 1) % options.size) }.padding(8.dp))
                        }
                    }
                }
                rows.forEach { (label, va, vb) ->
                    val psi = label.endsWith("air")
                    val d = vb - va
                    val word = when {
                        d == 0 -> "same"
                        va < 0 || vb < 0 -> "—"
                        psi -> if (d > 0) "+$d psi" else "$d psi"
                        else -> if (label in rebound) { if (d > 0) "$d faster" else "${-d} slower" } else if (d > 0) "$d softer" else "${-d} firmer"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1.2f), style = MaterialTheme.typography.bodySmall)
                        Text(if (va < 0) "—" else "$va", Modifier.weight(0.6f), style = AvxType.num(15))
                        Text(if (vb < 0) "—" else "$vb", Modifier.weight(0.6f), style = AvxType.num(15))
                        Text(word, Modifier.weight(1f), textAlign = TextAlign.End, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            color = if (d == 0) Avx.c.mute else Avx.c.warn)
                    }
                }
                Text("Clicks are counted out from closed, so more clicks is softer or faster.", fontSize = 11.5.sp, color = Avx.c.mute)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun SagSheet(
    kit: Kit, fork: Boolean, setup: Setup, reading: SagReading?,
    onReading: (SagReading?) -> Unit, onSetPsi: (Setup) -> Unit, onSwitch: (Boolean) -> Unit, onDone: () -> Unit,
) {
    val c = Avx.c
    val spec = kit.part(fork).sag
    val psiNow = setup.psi(fork)
    val targetMm = spec.strokeMm * spec.targetPct / 100
    val st = sagState(spec, reading, psiNow, kit.part(fork).maxPsi(setup.spacers(fork)))
    fun record(mm: Double) {
        val v = (Math.round(mm / spec.mmStep) * spec.mmStep).coerceIn(0.0, spec.strokeMm)
        onReading(if (v <= 0) null else SagReading(v, psiNow, java.time.LocalDate.now().toString()))
    }
    SheetTitle("Sag")
    Text("Target ${spec.targetPct}% = ${"%.1f".format(targetMm)} mm (${"%.2f".format(targetMm / 25.4)}\") of ${spec.what}", fontSize = 12.5.sp, color = c.ink2)
    Spacer(Modifier.height(10.dp))
    Segmented(listOf("fork" to "Fork", "shock" to "Shock"), if (fork) "fork" else "shock") { onSwitch(it == "fork") }
    Spacer(Modifier.height(16.dp))
    val mm = reading?.mm
    val stepLbl = if (spec.mmStep < 1) "0.5" else "1"
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StepButton("− $stepLbl mm", "less", Modifier.weight(1f)) { record((mm ?: targetMm) - spec.mmStep) }
        Column(Modifier.width(120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (mm == null) "—" else if (spec.mmStep < 1) "%.1f".format(mm) else "%.0f".format(mm),
                style = AvxType.num(48, FontWeight.Bold), color = if (st == null) c.mute else if (st.ok && !st.stale) c.accent else c.warn)
            Lbl(if (st == null) "mm measured" else "mm · ${"%.1f".format(st.pct)}%")
        }
        StepButton("+ $stepLbl mm", "more", Modifier.weight(1f)) { record((mm ?: targetMm) + spec.mmStep) }
    }
    if (reading != null) {
        Text("${"%.2f".format(reading.mm / 25.4)}\" · measured at ${reading.psi} psi${if (reading.at.isNotBlank()) " · ${reading.at}" else ""}",
            style = AvxType.mono, fontSize = 11.sp, color = c.mute, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    }
    Spacer(Modifier.height(12.dp))
    when {
        st == null -> TurnHint("Enter the measured reading with − and +. Starts at the target.", ok = false)
        st.stale -> TurnHint("Measured at ${st.measuredPsi} psi; the air is now $psiNow psi.", ok = false)
        st.ok -> TurnHint("${"%.1f".format(st.pct)}% is on target.", ok = true)
        else -> TurnHint(
            "${if (st.pct > spec.targetPct) "Sag above target" else "Sag below target"}. About ${st.suggestPsi} psi " +
                "(${if (st.suggestPsi > psiNow) "+" else "−"}${kotlin.math.abs(st.suggestPsi - psiNow)}).",
            ok = false,
        )
    }
    Spacer(Modifier.height(8.dp))
    Text(spec.how, fontSize = 12.5.sp, color = c.ink2)
    Spacer(Modifier.height(12.dp))
    val canSet = st != null && !st.ok && !st.stale && st.suggestPsi != psiNow
    if (canSet) {
        SheetButtons("Clear", true, { onReading(null) }, "Set ${st!!.suggestPsi} psi") {
            onSetPsi(setup.withPsi(kit, fork, st.suggestPsi))
        }
    } else {
        SheetButtons("Clear", reading != null, { onReading(null) }, "Done", onDone)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskSheet(
    kit: Kit, setup: Setup, feel: String, busy: Boolean, answer: AiAnswer?, error: String?, enabled: Boolean,
    keyStatus: AiKeyStatus?, keyBusy: Boolean, keyError: String?, onKey: (String?) -> Unit,
    onEngine: (AskAi.Engine) -> Unit, onDownloaded: () -> Unit,
    onFeel: (String) -> Unit, onAsk: () -> Unit, onApply: (List<AiChange>) -> Unit, onClear: () -> Unit,
) {
    val c = Avx.c
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SheetTitle("Ask AI")
        val onPhone = keyStatus?.engine == AskAi.Engine.PHONE
        Text(if (onPhone) "How the bike should feel. ${PhoneAi.NAME} on this phone answers, and the question stays on the phone."
            else "How the bike should feel. Dials, sag readings and weight are sent with it.", fontSize = 12.5.sp, color = c.ink2)
        if (keyStatus != null && keyStatus.enabled && keyStatus.phone != PhoneAi.State.UNSUPPORTED) {
            Spacer(Modifier.height(10.dp))
            Segmented(listOf(AskAi.Engine.PHONE.name to PhoneAi.NAME, AskAi.Engine.CLAUDE.name to "Claude"), keyStatus.engine?.name.orEmpty()) {
                if (!busy) onEngine(AskAi.Engine.valueOf(it))
            }
        }
        if (onPhone && keyStatus?.phone != PhoneAi.State.READY) {
            Spacer(Modifier.height(10.dp))
            PhoneAiDownload(keyStatus?.phone == PhoneAi.State.DOWNLOADING, onDownloaded)
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AI_FEELS.forEach { f ->
                Text(f, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (feel == f) c.accentInk else c.ink,
                    modifier = Modifier.clip(AvxButtonShape).background(if (feel == f) c.accent else c.panel2)
                        .border(1.dp, c.line, AvxButtonShape).clickable { onFeel(f) }.padding(horizontal = 11.dp, vertical = 6.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            feel, onFeel, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6,
            placeholder = { Text("e.g. The rear feels dead on jumps; I want more pop but keep it grippy on roots.") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
        )
        Spacer(Modifier.height(10.dp))
        val off = keyStatus == null || keyStatus.engine == null || onPhone && keyStatus.phone != PhoneAi.State.READY
        Button(onClick = onAsk, enabled = enabled && !off && !busy && feel.isNotBlank(), modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Thinking…")
            } else Text("Ask AI", fontWeight = FontWeight.SemiBold)
        }
        if (keyStatus != null && keyStatus.engine == null) Text("Ask AI is off: no API key, and this phone has no ${PhoneAi.NAME} for apps.", fontSize = 12.5.sp, color = c.ink2, modifier = Modifier.padding(top = 6.dp))
        error?.let { Text(it, fontSize = 13.sp, color = c.warn, modifier = Modifier.padding(top = 10.dp)) }
        answer?.let { a ->
            val live = a.changes.filter { setup.getSetting(kit, it.setting) != it.to }
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.panel2).border(1.dp, c.line, RoundedCornerShape(14.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(a.summary, fontSize = 13.5.sp, color = c.ink)
                if (a.changes.isEmpty()) Text("No dial changes suggested.", fontSize = 12.5.sp, color = c.ink2)
                a.changes.forEach { ch ->
                    val done = setup.getSetting(kit, ch.setting) == ch.to
                    Column(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(ch.label, fontWeight = FontWeight.Bold, color = if (done) c.mute else c.ink)
                            Spacer(Modifier.width(8.dp))
                            Text("${ch.from?.let { clicksText(it) } ?: "—"} → ${ch.to}${if (ch.unit == "psi") " psi" else ""}", style = AvxType.num(15), color = if (done) c.mute else c.warn)
                        }
                        Text(if (done) "applied" else turnWords(kit, ch.setting, ch.from, ch.to), style = AvxType.mono, fontSize = 11.sp, color = c.ink2)
                        Text(ch.why, fontSize = 12.5.sp, color = c.ink2)
                    }
                }
                a.notes.forEach { n -> Text("• $n", fontSize = 12.5.sp, color = c.ink2) }
            }
            Spacer(Modifier.height(12.dp))
            if (live.isNotEmpty()) {
                SheetButtons("Clear", true, onClear, "Apply ${live.size}") { onApply(live) }
                Text("Applies to the dials here.", fontSize = 11.5.sp, color = c.mute, modifier = Modifier.padding(top = 8.dp))
            } else {
                OutlinedButton(onClick = onClear, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, c.line)) {
                    Text("Clear", color = c.ink)
                }
            }
        }
        if (enabled && keyStatus != null) {
            Spacer(Modifier.height(16.dp))
            var showKey by remember { mutableStateOf(false) }
            // With the phone's own AI in use, a key is an extra: offered, not asked for.
            if (keyStatus.enabled || !onPhone || showKey) AiKeySection(keyStatus, keyBusy, keyError, onKey)
            else TextButton(onClick = { showKey = true }) { Text("Use Claude with an API key") }
        }
    }
}

/** Has Android download Gemini Nano, with its progress. */
@Composable
private fun PhoneAiDownload(running: Boolean, onDone: () -> Unit) {
    val c = Avx.c
    var busy by remember { mutableStateOf(running) }
    var share by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // Android does the download; when one is already running this follows it.
    LaunchedEffect(busy) {
        if (!busy) return@LaunchedEffect
        error = null
        try {
            PhoneAi.download().collect { share = it }
            // Android can end the download without saying that it failed.
            if (PhoneAi.state() == PhoneAi.State.READY) onDone() else error = "The download did not finish."
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: com.google.mlkit.genai.common.GenAiException) {
            error = PhoneAi.message(e)
        } catch (e: Exception) {
            error = "The download failed (${e.javaClass.simpleName})."
        }
        busy = false
    }
    Column(Modifier.fillMaxWidth().border(1.dp, c.line, RoundedCornerShape(14.dp)).padding(12.dp)) {
        Text("${PhoneAi.NAME} is not on this phone yet. Android downloads it once, for all apps.", fontSize = 12.5.sp, color = c.ink2)
        Spacer(Modifier.height(8.dp))
        if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(share?.let { "Downloading, ${(it * 100).toInt()}%" } ?: "Downloading…", fontSize = 13.sp, color = c.ink)
        } else Button(onClick = { busy = true }, shape = RoundedCornerShape(14.dp)) { Text("Download", fontWeight = FontWeight.SemiBold) }
        error?.let { Text(it, fontSize = 13.sp, color = c.warn, modifier = Modifier.padding(top = 8.dp)) }
    }
}

/** Which Anthropic key this phone uses, or a field to add one. */
@Composable
private fun AiKeySection(st: AiKeyStatus, busy: Boolean, error: String?, onKey: (String?) -> Unit) {
    val c = Avx.c
    var editing by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var testNote by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // A saved key closes the field.
    LaunchedEffect(st.enabled, st.saves) { if (st.enabled) { editing = false; key = "" } }
    Column(Modifier.fillMaxWidth().border(1.dp, c.line, RoundedCornerShape(14.dp)).padding(12.dp)) {
        if (st.enabled && !editing) {
            Text("API key ${st.hint}", fontSize = 13.sp, color = c.ink)
            Text("${st.used} of ${st.limit} questions today", fontSize = 12.sp, color = c.ink2)
            Row {
                TextButton(enabled = !testing, onClick = {
                    testing = true
                    testNote = null
                    scope.launch {
                        testNote = io.github.pr0zak.avinoxsync.ai.AskAi.testKey(context)
                        testing = false
                    }
                }) { Text(if (testing) "Testing…" else "Test") }
                TextButton(onClick = { editing = true }) { Text("Change") }
                if (st.source == "settings") TextButton(onClick = { confirmRemove = true }, enabled = !busy) { Text("Remove") }
            }
        } else {
            Text("Anthropic API key (platform.claude.com → API Keys). Kept encrypted on this phone; each question is billed to it.",
                fontSize = 12.sp, color = c.ink2)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                key, { key = it.trim() }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("sk-ant-…") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { onKey(key) }, enabled = !busy && key.isNotBlank(), shape = RoundedCornerShape(14.dp)) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Checking…")
                    } else Text("Save key", fontWeight = FontWeight.SemiBold)
                }
                if (editing) TextButton(onClick = { editing = false; key = "" }) { Text("Cancel") }
            }
        }
        testNote?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Anthropic accepted")) c.good else c.warn, modifier = Modifier.padding(top = 4.dp)) }
        error?.let { Text(it, fontSize = 13.sp, color = c.warn, modifier = Modifier.padding(top = 8.dp)) }
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text("Remove the API key?") },
        text = { Text(if (st.phone == PhoneAi.State.UNSUPPORTED) "Ask AI turns off until a key is added again." else "Ask AI then uses ${PhoneAi.NAME} on this phone.") },
        confirmButton = { TextButton(onClick = { confirmRemove = false; onKey(null) }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
    )
}
