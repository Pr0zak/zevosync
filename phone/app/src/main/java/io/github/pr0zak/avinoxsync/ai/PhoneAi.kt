package io.github.pr0zak.avinoxsync.ai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import io.github.pr0zak.avinoxsync.AppLog
import io.github.pr0zak.avinoxsync.suspension.Kit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Ask AI with Gemini Nano, the model Android keeps on the phone (Pixel 9 and
 * later, and some other phones), through ML Kit's Prompt API. No key, and the
 * question does not leave the phone.
 *
 * It is a small model: asked for dial changes, it turned some the wrong way
 * (measured on a Pixel 11). So it only says which known problem or wish the
 * rider's words describe ([GOALS]), and the table here says which dial turns
 * which way. Its own sentences are not shown.
 */
object PhoneAi {
    const val NAME = "Gemini Nano"

    enum class State { UNSUPPORTED, NEEDS_DOWNLOAD, DOWNLOADING, READY }

    private const val MAX_GOALS = 2
    private const val TIMEOUT_MS = 120_000L

    suspend fun state(): State = try {
        val model = Generation.getClient()
        try {
            when (model.checkStatus()) {
                FeatureStatus.AVAILABLE -> State.READY
                FeatureStatus.DOWNLOADABLE -> State.NEEDS_DOWNLOAD
                FeatureStatus.DOWNLOADING -> State.DOWNLOADING
                else -> State.UNSUPPORTED
            }
        } finally { model.close() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        State.UNSUPPORTED
    }

    /** Has Android download the model; emits the share done (0..1), or null while the size is not known. */
    fun download(): Flow<Float?> = flow {
        val model = Generation.getClient()
        try {
            var total = 0L
            emit(null)
            model.download().collect { s ->
                when (s) {
                    is DownloadStatus.DownloadStarted -> total = s.bytesToDownload
                    is DownloadStatus.DownloadProgress -> emit(if (total > 0) (s.totalBytesDownloaded.toFloat() / total).coerceIn(0f, 1f) else null)
                    is DownloadStatus.DownloadFailed -> throw s.e
                    else -> Unit
                }
            }
        } finally { model.close() }
    }

    /** What a failure means, in words to show. */
    fun message(e: GenAiException): String = when (e.errorCode) {
        GenAiException.ErrorCode.BUSY -> "$NAME is busy."
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> "Android's battery limit for $NAME in this app is reached."
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> "$NAME answers only while ZevoSync is open on the phone's screen."
        GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE -> "Not enough free storage for $NAME."
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE, GenAiException.ErrorCode.AICORE_INCOMPATIBLE -> "$NAME needs a newer version of Android AICore."
        GenAiException.ErrorCode.NOT_AVAILABLE, GenAiException.ErrorCode.NOT_SUPPORTED,
        GenAiException.ErrorCode.FEATURE_NOT_FOUND -> "$NAME is not available on this phone."
        else -> "$NAME failed (error ${e.errorCode})."
    }

    suspend fun ask(wish: String, setup: JSONObject, kit: Kit): AskAi.Answer {
        val end = end(wish)
        return build(atEnd(goals(reply(wish)), end), setup, kit, end)
    }

    /** The model's own words for [wish]. */
    internal suspend fun reply(wish: String): String {
        val model = Generation.getClient()
        try {
            val request = generateContentRequest(TextPart(prompt(wish))) {
                temperature = 0f
                maxOutputTokens = 40
            }
            return withTimeoutOrNull(TIMEOUT_MS) { answer { model.generateContent(request).candidates.firstOrNull()?.text.orEmpty() } }
                ?: throw AskAi.Failure("$NAME did not answer in ${TIMEOUT_MS / 1000} s.")
        } catch (e: GenAiException) {
            AppLog.w("ZevoSync", "Ask AI: $NAME error ${e.errorCode}")
            throw AskAi.Failure(message(e))
        } finally { model.close() }
    }

    /** Runs [block], waiting and trying again when the model is busy with another app. */
    private suspend fun answer(block: suspend () -> String): String {
        var wait = 1_000L
        repeat(4) {
            try { return block() } catch (e: GenAiException) {
                if (e.errorCode != GenAiException.ErrorCode.BUSY) throw e
                delay(e.retryDelay.toMillis().takeIf { it in 1..15_000 } ?: wait)
                wait *= 2
            }
        }
        return block()
    }

    /**
     * Something a rider asks for. [about] is what the model matches the words against; [turns] are in clicks out
     * (negative: firmer or slower), the first of [Turn.ids] the bike has being the one turned.
     */
    internal class Goal(val id: String, val about: String, val title: String, vararg val turns: Turn)

    internal class Turn(val fork: Boolean, val ids: List<String>, val delta: Int, val why: String)

    private fun fork(id: String, delta: Int, why: String) = Turn(true, id.split("/"), delta, why)
    private fun shock(id: String, delta: Int, why: String) = Turn(false, id.split("/"), delta, why)

    internal val GOALS = listOf(
        Goal("front_dive", "the front or fork dives, drops, sinks or is too soft when braking or on steep descents", "Less dive at the front",
            fork("lsc", -2, "Holds the front up under braking.")),
        Goal("front_harsh_rocks", "hands, wrists or arms hurt, or the front is harsh or spiky on rocks, roots and square edges", "Softer hits at the front",
            fork("hsc/lsc", 2, "Softens sharp hits at the bars.")),
        Goal("front_harsh_small", "the fork is stiff or harsh on small bumps, or the front tire slides, washes out or lacks grip", "A more supple front",
            fork("lsc", 2, "Lets the fork move on small bumps, for more front grip.")),
        Goal("front_slow", "the front or fork comes back up slowly, or stays low or packs down over repeated bumps or roots", "A quicker front",
            fork("lsr", 2, "The fork comes back up sooner, ready for the next hit.")),
        Goal("front_bouncy", "the front or fork springs back too fast, bounces after a landing, or pushes the bars up", "A calmer front",
            fork("lsr", -2, "The fork comes back up more slowly.")),
        Goal("front_bottoms", "the fork bottoms out, clunks or hits the end of its travel on landings", "Less bottoming at the front",
            fork("hsc/lsc", -1, "Resists the end of the travel on hard hits.")),
        Goal("rear_kick", "the rear, back, tail or shock kicks, bucks, pops up or throws the rider forward, on jumps or bumps", "Less kick from the rear",
            shock("lsr", -2, "The shock pushes back more slowly.")),
        Goal("rear_packs", "the rear or back end gets stiffer, harsher or lower with each repeated bump, or comes back slowly", "A rear that recovers between bumps",
            shock("lsr", 2, "The shock extends again before the next bump.")),
        Goal("rear_grip", "the rear wheel slips, spins, skips or lacks traction, mostly on climbs or loose and wet ground", "More rear grip",
            shock("lsr", 1, "The tire follows the ground sooner."), shock("lsc", 1, "Lets the rear move on small bumps under power.")),
        Goal("rear_harsh", "the rear is always stiff or harsh, or single bumps come through the saddle or pedals", "A softer rear",
            shock("hsc/lsc", 2, "Softens hits at the rear.")),
        Goal("pedal_bob", "pedal bob: the bike, rear or shock bobs, bounces or pumps up and down while pedaling", "Less pedal bob",
            shock("lsc", -2, "Holds the rear up under power.")),
        Goal("rear_squat", "the rear or back sinks or squats when pedaling or climbing, or the steering is light, or the front wanders or lifts on steep climbs", "Less squat at the rear",
            shock("lsc", -2, "Holds the rear up under power.")),
        Goal("rear_bottoms", "the shock or rear bottoms out or hits the end of its stroke on landings", "Less bottoming at the rear",
            shock("hsc/lsc", -1, "Resists the end of the stroke on hard hits.")),
        Goal("support", "the bike wallows or feels vague or mushy in corners and berms, or needs more support", "More support front and rear",
            fork("lsc", -1, "Holds the front up in corners."), shock("lsc", -1, "Holds the rear up in corners.")),
        Goal("pop", "the bike feels dead, or the rider wants more pop or lift on jumps", "More pop",
            shock("lsc", -1, "Gives a firmer platform to push off."), shock("lsr", 1, "Gives more energy back at the lip.")),
        Goal("plush", "the rider wants the bike plusher, softer or more comfortable", "A plusher ride front and rear",
            fork("hsc/lsc", 2, "Softens sharp hits at the front."), shock("lsc", 1, "Lets the rear move on small bumps.")),
        Goal("calm", "the whole bike feels nervous, bouncy or unstable, mostly at speed", "A calmer bike at speed",
            fork("lsr", -1, "The fork comes back up more slowly."), shock("lsr", -1, "The shock pushes back more slowly.")),
        // No turns: air sets the sag, and only a measured sag says how much.
        Goal("sag", "the fork or rear always sits too low or too high, or has too much or too little sag", "Sag"),
    )

    /** The same text for every bike, so what is measured on one phone and bike holds for the others. */
    internal fun prompt(wish: String): String = """A mountain bike rider says how the suspension feels or how it should feel. Choose the line that describes it best.

${GOALS.joinToString("\n") { "${it.id}: ${it.about}" }}
none: the chain skips, gears slip, brakes are weak or noisy, tires, saddle, seatpost, handlebar, repairs, or any other topic

Fork, bars, hands and nose mean the front. Shock, saddle, back end and tail mean the rear.
If the rider clearly says two different things, choose two lines. Otherwise choose one.
Answer with the name of the line only, such as front_dive. With two, put a comma between them.

The rider says: ${wish.replace('\n', ' ')}
Answer:"""

    /** The goals named in the model's reply, in its order. */
    internal fun goals(text: String): List<Goal> =
        Regex("[a-z]+(_[a-z]+)*").findAll(text.lowercase()).mapNotNull { m -> GOALS.firstOrNull { it.id == m.value } }.distinct().take(MAX_GOALS).toList()

    internal enum class End { FRONT, REAR }

    private val FRONT = Regex("""\b(fork|front|nose|hands?|wrists?|arms?|forearms?)\b""", RegexOption.IGNORE_CASE)
    // "back" alone can be a direction: "the fork springs back".
    private val REAR = Regex("""\b(rear|shock|tail|saddle|(the|my) back|back (end|wheel|tire))\b""", RegexOption.IGNORE_CASE)

    /** The end of the bike [wish] names, or null when it names both or neither. */
    internal fun end(wish: String): End? {
        val front = FRONT.containsMatchIn(wish)
        return if (front == REAR.containsMatchIn(wish)) null else if (front) End.FRONT else End.REAR
    }

    /**
     * The same problem at the other end. rear_squat has no entry: "the front lifts on climbs" names the front and
     * is fixed at the rear.
     */
    private val TO_REAR = mapOf("front_dive" to "rear_squat", "front_harsh_rocks" to "rear_harsh", "front_harsh_small" to "rear_harsh",
        "front_slow" to "rear_packs", "front_bouncy" to "rear_kick", "front_bottoms" to "rear_bottoms")
    private val TO_FRONT = mapOf("rear_kick" to "front_bouncy", "rear_packs" to "front_slow", "rear_grip" to "front_harsh_small",
        "rear_harsh" to "front_harsh_rocks", "rear_bottoms" to "front_bottoms")

    /** The model sometimes names the wrong end; when the rider named only one, that one counts. */
    internal fun atEnd(goals: List<Goal>, end: End?): List<Goal> {
        val swap = when (end) { End.FRONT -> TO_FRONT; End.REAR -> TO_REAR; null -> return goals }
        return goals.map { g -> swap[g.id]?.let { id -> GOALS.first { it.id == id } } ?: g }.distinct()
    }

    internal fun build(goals: List<Goal>, setup: JSONObject, kit: Kit, end: End? = null): AskAi.Answer {
        if (goals.isEmpty()) throw AskAi.Failure("$NAME found no suspension change for this.")
        val changes = LinkedHashMap<String, JSONObject>()
        val notes = LinkedHashSet<String>()
        if (goals.any { it.id == "sag" }) notes += "Air pressure sets the sag, not a dial. The Sag card works out the pressure from a measured sag."
        // "A plusher fork" asks for the fork only: a goal that turns both ends then turns the one named.
        fun oneEnd(g: Goal) = end != null && g.turns.map { it.fork }.distinct().size == 2
        for (t in goals.flatMap { g -> g.turns.filter { !oneEnd(g) || it.fork == (end == End.FRONT) } }) {
            val part = if (t.fork) "fork" else "shock"
            val a = t.ids.firstNotNullOfOrNull { kit.adj(t.fork, it) }
            if (a == null) { notes += "The $part has no dial for this."; continue }
            // The first goal the model named decides a dial that two goals turn.
            if (a.key in changes) continue
            val now = setup.optJSONObject(part)?.optInt(a.a.id, -1) ?: -1
            if (now < 0) { notes += "${a.label} is not set in the app."; continue }
            val to = (now + a.turnBy(t.delta)).coerceIn(0, a.max ?: 99)
            if (to == now) { notes += "${a.label} cannot go ${if (t.delta < 0) a.a.inWord else a.a.outWord}: it is at the end of its range."; continue }
            changes[a.key] = JSONObject().put("setting", a.key).put("to", to).put("why", t.why)
        }
        return AskAi.Answer("Understood as: " + goals.joinToString("; ") { g ->
            val title = g.title.replaceFirstChar(Char::lowercase)
            if (oneEnd(g)) title.removeSuffix(" front and rear") + if (end == End.FRONT) " (front)" else " (rear)" else title
        } + ".", AskAi.clean(changes.values.toList(), setup, kit), notes.toList())
    }
}
