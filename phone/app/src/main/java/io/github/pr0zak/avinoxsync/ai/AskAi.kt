package io.github.pr0zak.avinoxsync.ai

import android.content.Context
import io.github.pr0zak.avinoxsync.Prefs
import io.github.pr0zak.avinoxsync.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.pr0zak.avinoxsync.suspension.Catalog
import io.github.pr0zak.avinoxsync.suspension.Kit
import io.github.pr0zak.avinoxsync.suspension.kit
import io.github.pr0zak.avinoxsync.suspension.kitOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Ask AI on the phone, with Claude (the rider's own API key) or, on phones
 * that have it, Gemini Nano without a key ([PhoneAi]).
 *
 * For Claude: the rider's setup and wish go to Claude with the adjuster ranges; the
 * answer comes back as structured changes, each clamped to the adjuster's
 * real range here, so a bad suggestion can never set an impossible value.
 * The API key is kept in [SecretStore]; a daily cap limits spend.
 *
 * Plain HTTPS to the Messages API rather than Anthropic's Java SDK: the SDK
 * would more than double the APK (minify is off), for one request type.
 */
object AskAi {
    const val MODEL = "claude-opus-5-5"
    const val DAILY_LIMIT = 40

    enum class Engine { CLAUDE, PHONE }

    /** [engine] answers the next question, null when neither can. [enabled]: a key is saved. */
    data class Status(
        val enabled: Boolean, val hint: String?, val usedToday: Int, val dailyLimit: Int,
        val phone: PhoneAi.State = PhoneAi.State.UNSUPPORTED, val engine: Engine? = null,
    )

    /**
     * Which AI answers: the rider's choice when it can be used, else Claude when
     * there is a key (someone who added a key wants it), else the phone's own.
     */
    internal fun pick(choice: String, hasKey: Boolean, phone: PhoneAi.State): Engine? {
        val hasPhone = phone != PhoneAi.State.UNSUPPORTED
        return when {
            choice == Engine.PHONE.name && hasPhone -> Engine.PHONE
            hasKey -> Engine.CLAUDE
            hasPhone -> Engine.PHONE
            else -> null
        }
    }
    data class Change(val setting: String, val label: String, val side: String, val key: String, val from: Int?, val to: Int, val unit: String, val why: String)
    data class Answer(val summary: String, val changes: List<Change>, val notes: List<String>)

    /** An error to show as is. */
    class Failure(message: String) : Exception(message)

    private class Spec(val label: String, val side: String, val key: String, val lo: Int, val hi: Int, val unit: String, val step: Int)

    /** The spacers in a saved setup's fork or shock, or -1. */
    private fun spacers(setup: JSONObject?, fork: Boolean): Int = setup?.optJSONObject(if (fork) "fork" else "shock")?.optInt("spacers", -1) ?: -1

    /** Air and every click adjuster of the bike's fork and shock, with their ranges. */
    private fun settings(kit: Kit, setup: JSONObject?): LinkedHashMap<String, Spec> {
        val out = LinkedHashMap<String, Spec>()
        for (fork in listOf(true, false)) {
            val part = kit.part(fork)
            val side = if (fork) "fork" else "shock"
            val name = if (fork) "Fork" else "Shock"
            out["${side}_psi"] = Spec("$name air", side, "psi", part.sag.psiLo, part.maxPsi(spacers(setup, fork)), "psi", part.sag.psiStep)
            kit.adjs.filter { it.fork == fork }.forEach { a ->
                out[a.key] = Spec(a.label, side, a.a.id, 0, a.max ?: 99, "clicks", 1)
            }
        }
        return out
    }

    /** The system prompt for this bike's parts. */
    internal fun systemPrompt(kit: Kit, setup: JSONObject? = null): String {
        val specs = settings(kit, setup)
        fun part(fork: Boolean): String {
            val p = kit.part(fork)
            val side = if (fork) "fork" else "shock"
            val head = if (fork) "Fork: ${p.name}${p.travelMm?.let { ", $it mm travel" } ?: ""}, air spring. Target sag about ${p.sag.targetPct}%."
                else "Shock: ${p.name}${kit.bike.shockSize?.let { ", $it mm" } ?: ""} (${mmText(p.sag.strokeMm)} mm stroke). Target sag about ${p.sag.targetPct}%."
            val psi = specs.getValue("${side}_psi")
            val lines = mutableListOf(head, "- ${side}_psi: air pressure, ${psi.lo}-${psi.hi} psi, set in ${psi.step} psi steps.")
            kit.adjs.filter { it.fork == fork }.forEach { a ->
                val range = a.max?.let { "0-$it clicks" } ?: "clicks (the maker does not publish how many)"
                lines += "- ${a.key}: $range. ${a.a.what}"
            }
            p.lever?.let { l -> lines += "- The ${side}'s ${l.label.lowercase()} (${l.positions.joinToString("/")}) is set while riding; never change it." }
            val row = p.spacerRow
            p.spacers?.let { sp -> if (row != null) lines += "- ${sp.name}: ${if (sp.position) "one token in a numbered position, " else ""}0 to ${sp.text(row.max)}; more means more support near the end of the travel. They are inside the ${side}, so suggest a change to them in notes only, inside this range." }
            return lines.joinToString("\n")
        }
        val wheels = if ("mullet" in kit.bike.wheels) "29\" wheels stock (a 27.5\" rear \"mullet\" is possible)" else "29\" wheels"
        return """You are a mountain-bike suspension tuner helping one rider set up their e-MTB. The rider describes how they want the bike to feel; you suggest a few concrete changes to the settings below and explain each in plain words.

The bike: ${kit.bike.name}, a full-power e-MTB (DJI Avinox motor, up to 120 Nm in boost), $wheels${kit.bike.rearTravelMm?.let { ", $it mm rear travel" } ?: ""}.

${part(true)}

${part(false)}

Every click value is counted OUT from fully closed (clockwise). More clicks means softer compression or faster rebound; fewer clicks means firmer compression or slower rebound. Say "clockwise" (firmer/slower) or "counter-clockwise" (softer/faster) when you explain.

How to tune:
- Sag and air pressure come first. If a sag reading is outside the target, fix air before damping, and say so. If no sag reading is given, suggest the rider measure it.
- A sag reading is valid only at the pressure it was measured at. If the pressure has changed since, the reading is stale; say so.
- Keep changes small: 1-3 clicks or a few psi per setting, and at most 4 settings. One ride's test should be able to tell whether it worked.
- Keep the fork and shock balanced; if you change one end a lot, consider the other.
- If the request is something damping or air cannot fix (tire pressure, volume spacers, bar height, a service), put it in notes instead of forcing a change.
- If the request contradicts itself, explain the trade-off and pick the best compromise.
- Return only settings whose value actually changes, using the absolute new value.
"""
    }

    /** The answer's JSON schema. */
    private fun schema(kit: Kit): Map<String, Any> = mapOf(
        "type" to "object",
        "additionalProperties" to false,
        "required" to listOf("summary", "changes", "notes"),
        "properties" to mapOf(
            "summary" to mapOf("type" to "string", "description" to "Two or three sentences on the plan."),
            "changes" to mapOf(
                "type" to "array",
                "items" to mapOf(
                    "type" to "object",
                    "additionalProperties" to false,
                    "required" to listOf("setting", "to", "why"),
                    "properties" to mapOf(
                        "setting" to mapOf("type" to "string", "enum" to settings(kit, null).keys.toList()),
                        "to" to mapOf("type" to "integer", "description" to "The new absolute value (psi or clicks out)."),
                        "why" to mapOf("type" to "string", "description" to "One or two sentences: what the rider will feel."),
                    ),
                ),
            ),
            "notes" to mapOf(
                "type" to "array", "items" to mapOf("type" to "string"),
                "description" to "Checks or advice beyond the knobs; may be empty.",
            ),
        ),
    )

    suspend fun status(context: Context): Status {
        val key = SecretStore(context).get(SecretStore.ANTHROPIC_KEY)
        val phone = PhoneAi.state()
        return Status(!key.isNullOrEmpty(), key?.takeLast(4)?.let { "…$it" }, usedToday(context), DAILY_LIMIT,
            phone, pick(Prefs(context).aiEngine, !key.isNullOrEmpty(), phone))
    }

    /** Checks [key] with Anthropic, then keeps it; null removes the key. */
    suspend fun saveKey(context: Context, key: String?): Status = withContext(Dispatchers.IO) {
        val store = SecretStore(context)
        if (key == null) {
            store.put(SecretStore.ANTHROPIC_KEY, null)
            return@withContext status(context)
        }
        val k = key.trim()
        if (!SecretStore.isHeaderSafe(k)) throw Failure("The key is empty or contains spaces or other characters a key does not have.")
        if (k.length > 300) throw Failure("The key is too long.")
        val (code, _) = try {
            call("GET", "$API/v1/models?limit=1", k, null, 20_000)
        } catch (e: IOException) {
            throw Failure("Could not reach the Anthropic API.")
        }
        when (code) {
            200 -> Unit
            401, 403 -> throw Failure("Anthropic rejected this API key.")
            else -> throw Failure("Anthropic API error $code.")
        }
        store.put(SecretStore.ANTHROPIC_KEY, k)
        status(context)
    }

    /** Checks the saved key with Anthropic (GET /v1/models); a sentence saying what happened. */
    suspend fun testKey(context: Context): String = withContext(Dispatchers.IO) {
        val key = SecretStore(context).get(SecretStore.ANTHROPIC_KEY) ?: return@withContext "No key saved."
        val code = try {
            call("GET", "$API/v1/models?limit=1", key, null, 20_000).first
        } catch (e: IOException) {
            return@withContext "Could not reach the Anthropic API."
        }
        when (code) {
            200 -> "Anthropic accepted the key."
            401, 403 -> "Anthropic rejected the key."
            else -> "Anthropic API error $code."
        }
    }

    /** Asks the AI in use for changes toward [feel], given [setup] (the screen's setup JSON with sag). */
    suspend fun ask(context: Context, feel: String, setup: JSONObject): Answer = withContext(Dispatchers.IO) {
        val st = status(context)
        val wish = feel.trim()
        if (wish.isEmpty()) throw Failure("No feel entered.")
        if (wish.length > 2000) throw Failure("Longer than 2000 characters.")
        if (st.engine == Engine.PHONE) {
            if (st.phone != PhoneAi.State.READY) throw Failure("${PhoneAi.NAME} is not downloaded yet.")
            return@withContext PhoneAi.ask(wish, setup, Catalog.load(context).kitOf(setup))
        }
        val key = SecretStore(context).get(SecretStore.ANTHROPIC_KEY)
            ?: throw Failure("Ask AI is off: no Anthropic API key.")
        // Check and count together, so parallel questions cannot pass the cap.
        val allowed = synchronized(this@AskAi) { if (usedToday(context) >= DAILY_LIMIT) false else { countUse(context); true } }
        if (!allowed) throw Failure("Daily Ask AI limit reached ($DAILY_LIMIT).")

        val kit = Catalog.load(context).kitOf(setup)
        val body = JSONObject()
            .put("model", MODEL)
            .put("max_tokens", 16000)
            .put("system", systemPrompt(kit, setup))
            .put("messages", JSONArray().put(JSONObject()
                .put("role", "user")
                .put("content", "Current setup:\n${describe(setup, kit)}\n\nThe feel I want:\n$wish")))
            .put("output_config", JSONObject()
                .put("effort", "medium")
                .put("format", JSONObject().put("type", "json_schema").put("schema", JSONObject(schema(kit)))))
            // A request the model declines is retried on a fallback model.
            .put("fallbacks", "default")
        val (code, text) = try {
            call("POST", "$API/v1/messages", key, body.toString(), 150_000, beta = "server-side-fallback-2026-07-01")
        } catch (e: IOException) {
            throw Failure("Could not reach the Anthropic API.")
        }
        when (code) {
            200 -> Unit
            401, 403 -> throw Failure("Anthropic rejected this API key.")
            429 -> throw Failure("Anthropic is rate limiting requests.")
            else -> throw Failure("Anthropic API error $code.")
        }
        val resp = runCatching { JSONObject(text) }.getOrNull() ?: throw Failure("No usable answer.")
        val stop = resp.optString("stop_reason")
        if (stop == "refusal") throw Failure("The model declined this request.")
        val blocks = resp.optJSONArray("content") ?: JSONArray()
        val answer = (0 until blocks.length()).mapNotNull { blocks.optJSONObject(it) }
            .filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }
        val o = runCatching { JSONObject(answer) }.getOrNull()
            ?: throw Failure("No usable answer (stop reason ${stop.ifEmpty { "none" }}).")
        val changes = o.optJSONArray("changes") ?: JSONArray()
        val notes = o.optJSONArray("notes") ?: JSONArray()
        Answer(
            o.optString("summary"),
            clean((0 until changes.length()).mapNotNull { changes.optJSONObject(it) }, setup, kit),
            (0 until notes.length()).map { notes.optString(it) }.filter { it.isNotBlank() },
        )
    }

    private const val API = "https://api.anthropic.com"

    /** One request; returns the status and the body (the error body on failure). */
    private fun call(method: String, url: String, key: String, body: String?, timeoutMs: Int, beta: String? = null): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.instanceFollowRedirects = false // the key goes to api.anthropic.com only
        conn.connectTimeout = 15_000
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("x-api-key", key)
        conn.setRequestProperty("anthropic-version", "2026-10-21")
        beta?.let { conn.setRequestProperty("anthropic-beta", it) }
        try {
            if (body != null) {
                val bytes = body.toByteArray()
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    /** The most one answer may move a dial (clicks) or the air (share of the pressure set now). */
    private const val MAX_CLICKS = 3
    private const val MAX_AIR = 0.2

    /**
     * Clamp each change to its adjuster's range (air in the part's pump steps) and to a small step from where it
     * is now; drop no-ops and repeats. The prompt asks for small changes, but nothing makes the model keep to it.
     */
    internal fun clean(changes: List<JSONObject>, setup: JSONObject, kit: Kit): List<Change> {
        val specs = settings(kit, setup)
        val out = LinkedHashMap<String, Change>()
        for (c in changes) {
            val name = c.optString("setting")
            val spec = specs[name] ?: continue
            if (!c.has("to")) continue
            val cur = setup.optJSONObject(spec.side)?.let { if (it.has(spec.key) && !it.isNull(spec.key)) it.optInt(spec.key) else null }
                ?.takeIf { it >= 0 }   // -1: a dial that is not set
            val raw = c.optDouble("to")
            if (raw.isNaN()) continue
            var to = raw.toInt().coerceIn(spec.lo, spec.hi)
            // For a 5 psi step, to / 5 never ends in .5 for a whole number, so this matches Python's round().
            if (spec.step > 1) to = ((to / spec.step.toDouble()).roundToInt() * spec.step).coerceIn(spec.lo, spec.hi)
            var why = c.optString("why").take(600)
            if (cur != null) {
                val most = if (spec.key == "psi") ((cur * MAX_AIR / spec.step).toInt() * spec.step).coerceAtLeast(spec.step) else MAX_CLICKS
                // The range comes last: a value saved outside it still ends up inside.
                val near = to.coerceIn(cur - most, cur + most).coerceIn(spec.lo, spec.hi)
                // The answer's own words may name the larger change.
                if (near != to) why = "$why The answer said $to; one change is limited to $most ${spec.unit}.".trim()
                to = near
            }
            if (cur == to) continue
            out[name] = Change(name, spec.label, spec.side, spec.key, cur, to, spec.unit, why)
        }
        return out.values.toList()
    }

    private fun describe(setup: JSONObject, kit: Kit): String {
        val f = setup.optJSONObject("fork") ?: JSONObject()
        val s = setup.optJSONObject("shock") ?: JSONObject()
        // Every value is cut short: the setup may come from the dashboard, and only
        // numbers and short words belong here.
        fun v(o: JSONObject, k: String): String = if (o.has(k) && !o.isNull(k)) o.get(k).toString().take(24) else "None"
        val wheel = if (setup.optString("wheel") == "mullet") "27.5 in mullet" else "29 in"
        fun dials(fork: Boolean, o: JSONObject) = kit.adjs.filter { it.fork == fork }.joinToString(", ") { a -> if (o.optInt(a.a.id, 0) < 0) "${a.a.short} not set" else "${a.a.short} ${v(o, a.a.id)}${a.max?.let { "/$it" } ?: ""}" }
        val lines = mutableListOf(
            "Rider weight with gear: ${v(setup, "weight_lbs")} lb. Riding style: ${v(setup, "style")}. Rear wheel: $wheel.",
            "Fork now: ${v(f, "psi")} psi, ${dials(true, f)}" +
                (kit.fork.lever?.let { l -> ", ${l.label.lowercase()} ${if (f.has("lever") && !f.isNull("lever")) v(f, "lever") else l.positions.first()}" } ?: "") + ".",
            "Shock now: ${v(s, "psi")} psi, ${dials(false, s)}" +
                (kit.shock.lever?.let { l -> ", ${l.label.lowercase()} ${if (s.has("lever") && !s.isNull("lever")) v(s, "lever") else l.positions.first()}" } ?: "") + ".",
        )
        for (fork in listOf(true, false)) {
            val part = kit.part(fork)
            val sp = part.spacers ?: continue
            if (part.spacerRow == null) continue
            val n = spacers(setup, fork)
            val stock = part.spacerRow?.stock ?: -1
            lines += "${if (fork) "Fork" else "Shock"} ${sp.inText}: ${if (n < 0) "not known" else sp.text(n)}${if (stock >= 0) " (from the factory: ${sp.text(stock)})" else ""}."
        }
        val sag = setup.optJSONObject("sag") ?: JSONObject()
        for ((side, stroke, label) in listOf(Triple("fork", kit.fork.sag.strokeMm, "Fork"), Triple("shock", kit.shock.sag.strokeMm, "Shock"))) {
            val r = sag.optJSONObject(side) ?: JSONObject()
            val mm = r.optDouble("mm")
            if (mm.isNaN() || mm <= 0) { lines += "$label sag: not measured."; continue }
            val pct = 100 * mm / stroke
            val atPsi = v(r, "psi")
            val nowPsi = (if (side == "fork") f else s).let { v(it, "psi").takeIf { p -> p != "None" } }
            val stale = atPsi != "None" && nowPsi != null && atPsi != nowPsi
            val mmText = if (mm == Math.floor(mm)) mm.toLong().toString() else mm.toString()
            lines += "$label sag: $mmText mm of ${mmText(stroke)} mm = ${"%.1f".format(java.util.Locale.ROOT, pct)}%, measured at $atPsi psi" +
                (r.optString("at").take(32).takeIf { it.isNotBlank() && it != "null" }?.let { " on $it" } ?: "") +
                (if (stale) " (stale: air is now $nowPsi psi)." else ".")
        }
        val profile = if (setup.isNull("active_profile")) "" else setup.optString("active_profile")
        if (profile.isNotBlank() && profile != "custom") lines += "Started from the saved profile \"${profile.take(60)}\"."
        return lines.joinToString("\n")
    }

    private fun usedToday(context: Context): Int {
        val sp = context.getSharedPreferences("avinox_sync", Context.MODE_PRIVATE)
        return if (sp.getString("ai_used_day", "") == LocalDate.now().toString()) sp.getInt("ai_used", 0) else 0
    }

    private fun countUse(context: Context) {
        val sp = context.getSharedPreferences("avinox_sync", Context.MODE_PRIVATE)
        val today = LocalDate.now().toString()
        val n = if (sp.getString("ai_used_day", "") == today) sp.getInt("ai_used", 0) else 0
        sp.edit().putString("ai_used_day", today).putInt("ai_used", n + 1).commit()
    }
}

/** "160" or "52.5". */
internal fun mmText(mm: Double): String = if (mm == Math.floor(mm)) mm.toLong().toString() else mm.toString()
