package io.github.pr0zak.avinoxsync.suspension

import org.json.JSONObject
import kotlin.math.abs

/** A bike with its fork and shock, from the catalog, at the fork's travel and the bike's shock stroke. */
data class Kit(val bike: Bike, val fork: Part, val shock: Part) {
    /** Every click adjuster: the fork's, then the shock's. */
    val adjs: List<Adj> = fork.adjusters.map { Adj(true, it) } + shock.adjusters.map { Adj(false, it) }

    fun adj(key: String): Adj? = adjs.firstOrNull { it.key.equals(key, ignoreCase = true) }
    fun adj(fork: Boolean, id: String): Adj? = adjs.firstOrNull { it.fork == fork && it.a.id == id }
    fun part(fork: Boolean): Part = if (fork) this.fork else shock

    /** The other dial of a pair, if any. */
    fun partner(a: Adj): Adj? = a.a.partner?.let { adj(a.fork, it) }

    /** The bike's own parts, with no swap. */
    val stock: Boolean get() = fork.id == bike.fork && shock.id == bike.shock

    /** Where this kit's setup is kept among the other bikes: the bike id, plus the parts when one is swapped. */
    val key: String get() = if (stock) bike.id else "${bike.id}|${fork.id}|${shock.id}"

    /** The same parts as the PL Carbon Pro, whose built-in profiles were written for them. */
    val stockFox: Boolean get() = fork.id == "fox36-factory-gripx2" && shock.id == "fox-floatx-factory"
}

/** The string at [k], or null when it is missing, JSON null or blank (Android's optString gives "null" for JSON null). */
fun JSONObject.str(k: String): String? = if (!has(k) || isNull(k)) null else optString(k).ifBlank { null }

/**
 * A bike with its stock parts, or with [forkId] / [shockId] fitted instead. An unknown or
 * missing bike is the catalog's first; an unknown part is the stock one. A fitted fork is at
 * [travel] mm when it comes in that travel, else at its [Part.startTravel].
 */
fun Catalog.kit(bikeId: String?, forkId: String? = null, shockId: String? = null, travel: Double? = null): Kit {
    val b = bike(bikeId) ?: defaultBike
    val stockFork = fork(b.fork)!!
    val fitted = fork(forkId)?.takeIf { it.id != b.fork }
    return Kit(
        b,
        fitted?.let { f -> f.sized(travel?.takeIf { it in f.travels } ?: f.startTravel) } ?: stockFork,
        (shock(shockId) ?: shock(b.shock)!!).sized(b.strokeMm),
    )
}

/** The kit a saved setup (or one bike's entry in it) belongs to. */
fun Catalog.kitOf(o: JSONObject): Kit =
    kit(o.str("bike"), o.str("fork_part"), o.str("shock_part"), o.optDouble("fork_travel_mm").takeIf { it.isFinite() })

/** One click adjuster on one part. [key] ("fork_hsc") is how Ask AI and the setup JSON name it. */
data class Adj(val fork: Boolean, val a: Adjuster) {
    val side: String get() = if (fork) "fork" else "shock"
    val key: String get() = "${side}_${a.id}"
    val label: String get() = "${if (fork) "Fork" else "Shock"} ${a.short}"
    val max: Int? get() = a.max
    /** Rebound knobs speed up when opened; compression knobs soften. */
    val rebound: Boolean get() = a.outWord == "faster"

    /** [d] clicks, held to one on a dial with so few clicks that each is a large step (RockShox's five positions). */
    fun turnBy(d: Int): Int = if ((a.max ?: 99) <= 4) d.coerceIn(-1, 1) else d
}

/**
 * The rider's working setup: air and clicks by [Adj.key]. [lever] is the shock lever's
 * position and [forkLever] the fork's, when the part has one.
 */
data class Setup(
    val bike: String,
    val weightLbs: Int = 180,
    val style: String = "balanced",
    val wheel: String = "29",
    val forkPsi: Int,
    val shockPsi: Int,
    val clicks: Map<String, Int>,
    val lever: String? = null,
    val forkLever: String? = null,
    /** Volume spacers or tokens fitted, as [Spacers] counts them; [UNSET] when not known. */
    val forkSpacers: Int = UNSET,
    val shockSpacers: Int = UNSET,
) {
    fun lever(fork: Boolean): String? = if (fork) forkLever else lever
    fun withLever(fork: Boolean, v: String): Setup = if (fork) copy(forkLever = v) else copy(lever = v)

    /** Clicks out; [UNSET] when no source gives a starting value and the rider has not set it. */
    fun get(a: Adj): Int = clicks[a.key] ?: UNSET

    /** The value as shown: "—" while unset. */
    fun shown(a: Adj): String = clicksText(get(a))
    fun psi(fork: Boolean): Int = if (fork) forkPsi else shockPsi
    fun spacers(fork: Boolean): Int = if (fork) forkSpacers else shockSpacers

    /** [a] set to [v], kept between 0 and the adjuster's clicks (or 99 when the maker does not say). */
    fun with(a: Adj, v: Int): Setup = copy(clicks = clicks + (a.key to v.coerceIn(0, a.max ?: 99)))

    /** [a] back to not set. */
    fun unset(a: Adj): Setup = copy(clicks = clicks + (a.key to UNSET))

    companion object {
        /** A dial with no known value. Saved as -1. */
        const val UNSET = -1
    }

    fun withPsi(kit: Kit, fork: Boolean, v: Int): Setup {
        val part = kit.part(fork)
        val x = v.coerceIn(part.sag.psiLo, part.maxPsi(spacers(fork)))
        return if (fork) copy(forkPsi = x) else copy(shockPsi = x)
    }

    /** [v] spacers, kept inside the maker's limit, with the pressure lowered where that many allow less. */
    fun withSpacers(kit: Kit, fork: Boolean, v: Int): Setup {
        val row = kit.part(fork).spacerRow
        val n = if (v < 0 || row == null) UNSET else v.coerceAtMost(row.max)
        return (if (fork) copy(forkSpacers = n) else copy(shockSpacers = n)).let { it.withPsi(kit, fork, it.psi(fork)) }
    }

    /** Spacers and pressures inside what the maker allows for [kit] at its travel and stroke. */
    fun withinLimits(kit: Kit): Setup = withSpacers(kit, true, forkSpacers).withSpacers(kit, false, shockSpacers)

    /** "fork_psi", "shock_psi" or an adjuster key. */
    fun getSetting(kit: Kit, k: String): Int? = when (k) {
        "fork_psi" -> forkPsi
        "shock_psi" -> shockPsi
        else -> kit.adj(k)?.let { get(it) }
    }

    fun withSetting(kit: Kit, k: String, v: Int): Setup = when (k) {
        "fork_psi" -> withPsi(kit, true, v)
        "shock_psi" -> withPsi(kit, false, v)
        else -> kit.adj(k)?.let { with(it, v) } ?: this
    }

    /** The values that are the same kind of thing in both setups, in screen order. */
    fun changesFrom(kit: Kit, other: Setup): List<Change> = buildList {
        // As it would load: one saved at another travel or stroke can be past the limits at this one.
        val p = other.withinLimits(kit)
        // A profile saved before the app kept spacers says nothing about them.
        fun spacerChange(fork: Boolean) {
            val sp = kit.part(fork).takeIf { it.spacerRow != null }?.spacers ?: return
            val was = p.spacers(fork); val now = spacers(fork)
            if (was >= 0 && was != now) add(Change("${if (fork) "Fork" else "Shock"} ${sp.inText}", was, now, "spacers", sp.text(was), sp.text(now)))
        }
        if (forkPsi != p.forkPsi) add(Change("Fork air", p.forkPsi, forkPsi, "psi"))
        kit.adjs.filter { it.fork }.forEach { a -> if (get(a) != p.get(a)) add(Change(a.label, p.get(a), get(a), "clicks")) }
        spacerChange(true)
        kit.adjs.filter { !it.fork }.forEach { a -> if (get(a) != p.get(a)) add(Change(a.label, p.get(a), get(a), "clicks")) }
        if (shockPsi != p.shockPsi) add(Change("Shock air", p.shockPsi, shockPsi, "psi"))
        spacerChange(false)
    }

    fun toJson(kit: Kit): JSONObject = JSONObject().apply {
        put("bike", bike)
        if (kit.fork.id != kit.bike.fork) { put("fork_part", kit.fork.id); put("fork_travel_mm", kit.fork.sag.strokeMm) }
        if (kit.shock.id != kit.bike.shock) put("shock_part", kit.shock.id)
        put("weight_lbs", weightLbs); put("style", style); put("wheel", wheel)
        for (fork in listOf(true, false)) {
            val o = JSONObject().put("psi", psi(fork))
            kit.adjs.filter { it.fork == fork }.forEach { o.put(it.a.id, get(it)) }
            lever(fork)?.let { o.put("lever", it) }
            if (spacers(fork) >= 0) o.put("spacers", spacers(fork))
            put(if (fork) "fork" else "shock", o)
        }
    }
}

/** [was] and [now]: the two values as shown. */
data class Change(val label: String, val from: Int, val to: Int, val unit: String, val was: String = clicksText(from), val now: String = clicksText(to))

/** A number of clicks as shown: "—" for a dial that is not set. */
fun clicksText(v: Int): String = if (v < 0) "—" else "$v"

/** A new setup for [kit]: the parts' catalog defaults, or the baseline for 180 lb where they give none. */
fun defaultSetup(kit: Kit): Setup {
    val base = baseline(kit, 180, "balanced", kit.bike.wheels.first(), null)
    val clicks = kit.adjs.associate { a -> a.key to (kit.part(a.fork).default[a.a.id] ?: base.get(a)) }
    return base.copy(
        forkPsi = kit.fork.default["psi"] ?: base.forkPsi,
        shockPsi = kit.shock.default["psi"] ?: base.shockPsi,
        clicks = clicks,
    )
}

/**
 * Reads a saved setup (or profile) for [kit], as `fork: {psi, hsc, …, spacers}` and `shock: {psi, lsc, lsr, lever, spacers}`.
 * Missing values come from [d], except the spacers: older saves have no count, so a missing one is left as not set.
 */
fun parseSetup(o: JSONObject, kit: Kit, d: Setup = defaultSetup(kit)): Setup {
    val f = o.optJSONObject("fork"); val s = o.optJSONObject("shock")
    val clicks = kit.adjs.associate { a ->
        val src = if (a.fork) f else s
        a.key to (if (src != null && src.has(a.a.id) && !src.isNull(a.a.id)) src.optInt(a.a.id, d.get(a)).coerceAtMost(a.max ?: 99) else d.get(a))
    }
    return Setup(
        bike = kit.bike.id,
        weightLbs = o.optInt("weight_lbs", d.weightLbs),
        style = o.optString("style", d.style),
        wheel = o.optString("wheel", d.wheel).takeIf { it in kit.bike.wheels } ?: d.wheel,
        forkPsi = f?.optInt("psi", d.forkPsi) ?: d.forkPsi,
        shockPsi = s?.optInt("psi", d.shockPsi) ?: d.shockPsi,
        clicks = clicks,
        lever = kit.shock.lever?.let { l -> s?.optString("lever", d.lever ?: l.positions.first())?.takeIf { it in l.positions } ?: d.lever ?: l.positions.first() },
        forkSpacers = f?.optInt("spacers", Setup.UNSET) ?: Setup.UNSET,
        shockSpacers = s?.optInt("spacers", Setup.UNSET) ?: Setup.UNSET,
        forkLever = kit.fork.lever?.let { l -> f?.optString("lever", d.forkLever ?: l.positions.first())?.takeIf { it in l.positions } ?: d.forkLever ?: l.positions.first() },
    ).withinLimits(kit)
}

/**
 * Starting point from rider weight, riding style and wheel setup.
 *
 * Air: Amflow's shock table for the bike (nearest weight), else the part's chart, its lines
 * by weight and travel, the maker's rule of weight in lb as psi, or the catalog default.
 * Clicks: the chart's row, the lines by weight, FOX's table by air pressure, the maker's
 * start, the default, or as in [current]. Then the riding style's offsets, and 5 psi more
 * in the shock for a mullet on a bike sold with 29" wheels. Volume spacers are inside the
 * part, so they stay as in [current].
 */
fun baseline(kit: Kit, weight: Int, style: String, wheel: String, current: Setup?): Setup {
    fun side(fork: Boolean) = if (fork) "fork" else "shock"
    fun psiFor(fork: Boolean): Int {
        val part = kit.part(fork)
        if (!fork && kit.bike.shockPsiKg.isNotEmpty()) {
            val kg = weight / 2.20462
            return kit.bike.shockPsiKg.minByOrNull { abs(it.first - kg) }!!.second
        }
        part.chartRow(weight)?.let { return it.psi }
        part.atWeight(weight)["psi"]?.let { return it }
        if (part.psiRule == "weight") return weight
        return part.default["psi"] ?: current?.psi(fork) ?: part.sag.psiLo
    }
    val psi = mapOf(true to psiFor(true), false to psiFor(false))
    val clicks = mutableMapOf<String, Int>()
    // Dials with only the rider's own value: a riding style would move them again each time it is applied.
    val own = mutableSetOf<String>()
    for (fork in listOf(true, false)) {
        val part = kit.part(fork)
        val row = part.chartRow(weight)
        val lines = part.atWeight(weight)
        val byPsi = part.byPsi(psi.getValue(fork))
        for (a in part.adjusters) {
            val key = "${side(fork)}_${a.id}"
            val v = row?.clicks?.get(a.id) ?: lines[a.id] ?: byPsi?.get(a.id) ?: a.start ?: part.default[a.id]
                ?: current?.clicks?.get(key)?.also { own += key }
            if (v != null) clicks[key] = v
        }
    }
    var fPsi = psi.getValue(true)
    var sPsi = psi.getValue(false)
    fun bump(fork: Boolean, id: String, d: Int) {
        val a = kit.adj(fork, id) ?: return
        if (a.key in own) return
        val v = clicks[a.key]?.takeIf { it >= 0 } ?: return
        clicks[a.key] = (v + a.turnBy(d)).coerceIn(0, a.max ?: 99)
    }
    if (wheel == "mullet" && kit.bike.wheels.first() != "mullet") sPsi += 5
    when (style) {
        "plush" -> { fPsi -= 4; sPsi -= 8; bump(true, "lsc", 2); bump(true, "hsc", 1); bump(false, "lsc", 2) }
        "enduro" -> { fPsi += 4; sPsi += 8; bump(true, "lsc", -2); bump(true, "hsc", -1); bump(false, "lsc", -2) }
        "park" -> { fPsi += 7; sPsi += 15; bump(true, "lsc", -3); bump(true, "hsc", -2); bump(true, "hsr", -1); bump(false, "lsr", -1) }
    }
    return Setup(
        bike = kit.bike.id, weightLbs = weight, style = style, wheel = wheel,
        forkPsi = fPsi, shockPsi = sPsi,
        clicks = kit.adjs.associate { a -> a.key to (clicks[a.key] ?: current?.get(a) ?: Setup.UNSET) },
        lever = kit.shock.lever?.positions?.first(),
        forkLever = kit.fork.lever?.positions?.first(),
        forkSpacers = current?.forkSpacers ?: Setup.UNSET, shockSpacers = current?.shockSpacers ?: Setup.UNSET,
    ).withinLimits(kit) // the offsets above can leave the part's published range
}

/**
 * [setup] after the fork's travel changes from [old] to [new] (same parts). A fork still at its
 * starting values moves to the ones for the new travel; one the rider has changed stays as it is.
 */
fun resized(old: Kit, new: Kit, setup: Setup): Setup {
    val from = baseline(old, setup.weightLbs, setup.style, setup.wheel, setup)
    val to = baseline(new, setup.weightLbs, setup.style, setup.wheel, setup)
    val dials = old.adjs.filter { it.fork }
    val untouched = setup.forkPsi == from.forkPsi && dials.all { setup.get(it) == from.get(it) }
    val moved = if (untouched) setup.copy(forkPsi = to.forkPsi, clicks = setup.clicks + dials.associate { it.key to to.get(it) }) else setup
    // A pressure or a spacer count the rider set can be above the maximum at the new travel.
    return moved.withinLimits(new)
}

/**
 * The first setup for [new] when the rider had [setup] on [old]: the starting values for the same rider. When only the
 * fork or the shock changed on the same bike, the other one keeps its settings.
 */
fun refitted(old: Kit, new: Kit, setup: Setup): Setup {
    val sameBike = old.bike.id == new.bike.id
    val start = baseline(new, setup.weightLbs, setup.style, if (sameBike) setup.wheel else new.bike.wheels.first(), defaultSetup(new))
    if (!sameBike) return start
    return listOf(true, false).fold(start) { s, fork ->
        if (new.part(fork).id != old.part(fork).id) return@fold s
        val kept = s.copy(clicks = s.clicks + setup.clicks.filterKeys { it.startsWith(if (fork) "fork_" else "shock_") })
        if (fork) kept.copy(forkPsi = setup.forkPsi, forkLever = setup.forkLever, forkSpacers = setup.forkSpacers)
        else kept.copy(shockPsi = setup.shockPsi, lever = setup.lever, shockSpacers = setup.shockSpacers)
    }.withinLimits(new)
}

// ---------- Diagnose ----------

/** One dial change: [delta] in clicks out (negative = clockwise, firmer or slower). */
data class Step(val fork: Boolean, val id: String, val delta: Int)

/** More ([up]) or fewer spacers in one part. */
data class SpacerStep(val fork: Boolean, val up: Boolean)

class Symptom(
    val id: String,
    val name: String,
    val summary: String,
    val steps: List<Step>,
    /** The other fix, for the symptoms that spacers help with. */
    val spacer: SpacerStep? = null,
    private val text: (Kit, (Step) -> String) -> String,
) {
    /** The bike has every adjuster the fix turns, and each has a known value in [setup]. */
    fun dialsFit(kit: Kit, setup: Setup? = null): Boolean = steps.isNotEmpty() && steps.all { st ->
        val a = kit.adj(st.fork, st.id) ?: return@all false
        setup == null || setup.get(a) >= 0
    }

    /** Shown only when the dials or the spacers can fix it on this bike. */
    fun fits(kit: Kit, setup: Setup? = null): Boolean = dialsFit(kit, setup) || spacer != null && kit.part(spacer.fork).spacerRow != null

    /** The spacer count to go to, or null when it is not known or already at its limit. */
    fun spacersTo(kit: Kit, setup: Setup): Int? {
        val st = spacer ?: return null
        val part = kit.part(st.fork)
        val row = part.spacerRow ?: return null
        val now = setup.spacers(st.fork).takeIf { it >= 0 } ?: return null
        val change = part.spacers!!.change
        return (if (st.up) now + change else now - change).coerceIn(0, row.max).takeIf { it != now }
    }

    fun remedy(kit: Kit, setup: Setup): String =
        listOfNotNull(if (dialsFit(kit, setup)) text(kit) { s -> turn(kit, s) } else null, spacerText(kit, setup)).joinToString(" ")

    /** "If sag is right, changing the volume spacers from 1 to 2 (maximum 6) helps." */
    private fun spacerText(kit: Kit, setup: Setup): String? {
        val st = spacer ?: return null
        val part = kit.part(st.fork)
        val row = part.spacerRow ?: return null
        val sp = part.spacers!!
        val now = setup.spacers(st.fork)
        val to = spacersTo(kit, setup)
        val also = if (dialsFit(kit, setup)) "also " else ""
        val limit = if (st.up) " (maximum ${sp.text(row.max)})" else ""
        return when {
            to != null -> "If sag is right, ${if (sp.position) "moving the token" else "changing the ${sp.inText}"} from ${sp.number(now)} to ${sp.text(to)}$limit ${also}helps."
            now >= 0 -> if (st.up) "The ${sp.inText} ${verb(sp)} already at the maximum, ${sp.text(now)}." else "The ${sp.inText} ${verb(sp)} already at 0."
            else -> {
                val one = !sp.name.endsWith("s")
                val what = when {
                    sp.position -> if (st.up) "a higher token position" else "a lower token position"
                    one -> if (st.up) "a larger ${sp.inText}" else "a smaller ${sp.inText}"
                    else -> if (st.up) "more ${sp.inText}" else "fewer ${sp.inText}"
                }
                "If sag is right, $what ${also}${if (one) "helps" else "help"}. The ${if (st.fork) "fork" else "shock"}'s ${sp.inText} ${verb(sp)} not set in the app."
            }
        }
    }

    private fun verb(sp: Spacers) = if (sp.name.endsWith("s")) "are" else "is"

    /** "Fork LSC 2 clicks firmer". */
    fun action(kit: Kit): String = steps.joinToString(", ") { s ->
        val a = kit.adj(s.fork, s.id)!!
        val n = abs(a.turnBy(s.delta))
        "${a.label} $n ${if (n == 1) "click" else "clicks"} ${if (s.delta < 0) a.a.inWord else a.a.outWord}"
    }

    /** "Fork volume spacers 1 → 2", or null when there is no such change. */
    fun spacerAction(kit: Kit, setup: Setup): String? {
        val to = spacersTo(kit, setup) ?: return null
        val fork = spacer!!.fork
        val sp = kit.part(fork).spacers!!
        return "${if (fork) "Fork" else "Shock"} ${sp.inText} ${sp.number(setup.spacers(fork))} → ${sp.text(to)}"
    }

    /** Turns each dial; a dial with no known value is left as it is. */
    fun apply(kit: Kit, setup: Setup): Setup = steps.fold(setup) { acc, s ->
        val a = kit.adj(s.fork, s.id)!!
        if (acc.get(a) < 0) acc else acc.with(a, acc.get(a) + a.turnBy(s.delta))
    }

    fun applySpacers(kit: Kit, setup: Setup): Setup = spacersTo(kit, setup)?.let { setup.withSpacers(kit, spacer!!.fork, it) } ?: setup

    companion object {
        /** "the fork's inner LSC knob 2 clicks clockwise (firmer)". */
        fun turn(kit: Kit, s: Step): String {
            val a = kit.adj(s.fork, s.id)!!
            val n = abs(a.turnBy(s.delta))
            val dir = if (s.delta < 0) "clockwise (${a.a.inWord})" else "counter-clockwise (${a.a.outWord})"
            return "the ${a.side}'s ${a.a.name} $n ${if (n == 1) "click" else "clicks"} $dir"
        }
    }
}

val SYMPTOMS = listOf(
    Symptom("brake_dive", "Fork dives under braking or in steep berms",
        "The fork has too little compression support.", listOf(Step(true, "lsc", -2))) { kit, t ->
        // A fork with one compression dial firms up on hits as well.
        "Turn ${t(Step(true, "lsc", -2))}. It props the front up under braking" +
            if (kit.adj(true, "hsc") != null) " without making square-edge hits harsh." else ", and hits feel firmer too."
    },
    Symptom("harsh_hands", "Harsh hands and arm pump in rock gardens",
        "High-speed compression is too firm and spikes on sharp edges.", listOf(Step(true, "hsc", 2))) { _, t ->
        "Turn ${t(Step(true, "hsc", 2))}. Also check the front tire is at 21–24 psi."
    },
    Symptom("bucking", "Rear kicks up on jumps",
        "Shock rebound is too fast and kicks the rear up when unweighting.", listOf(Step(false, "lsr", -2))) { _, t ->
        "Turn ${t(Step(false, "lsr", -2))}."
    },
    Symptom("packing_down", "Rear packs down and gets harsh over repeated bumps",
        "Rebound is too slow, so the shock cannot recover before the next hit.", listOf(Step(false, "lsr", 2))) { _, t ->
        "Turn ${t(Step(false, "lsr", 2))}."
    },
    Symptom("fork_bottoming", "Fork bottoms out too easily",
        "Not enough support at the end of the fork's travel.", listOf(Step(true, "hsc", -1)), SpacerStep(true, up = true)) { _, t ->
        "Turn ${t(Step(true, "hsc", -1))}."
    },
    Symptom("shock_bottoming", "Shock bottoms out too easily",
        "Not enough support at the end of the shock's stroke.", listOf(Step(false, "hsc", -1)), SpacerStep(false, up = true)) { _, t ->
        "Turn ${t(Step(false, "hsc", -1))}."
    },
    Symptom("fork_short", "Fork never uses all its travel",
        "The fork gets too firm near the end of its travel.", emptyList(), SpacerStep(true, up = false)) { _, _ -> "" },
    Symptom("shock_short", "Shock never uses all its stroke",
        "The shock gets too firm near the end of its stroke.", emptyList(), SpacerStep(false, up = false)) { _, _ -> "" },
    Symptom("poor_traction", "Rear tire skips and loses grip on loose climbs",
        "The rear is too stiff to follow loose rock and roots.", listOf(Step(false, "lsr", 1), Step(false, "lsc", 1))) { _, t ->
        "Turn ${t(Step(false, "lsr", 1))} and ${t(Step(false, "lsc", 1))}, so the tire can trace the ground under motor torque."
    },
    Symptom("motor_squat", "Front wanders or lifts on steep climbs (120 Nm boost)",
        "Motor torque squats the rear suspension.", listOf(Step(false, "lsc", -2))) { _, t ->
        "Turn ${t(Step(false, "lsc", -2))} to hold the seat angle without losing grip."
    },
)
