package io.github.pr0zak.avinoxsync.suspension

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The catalog-driven setup gives the PL Carbon Pro exactly what the fixed code did. */
class SetupTest {

    private val kit = Catalog.parse(File("../../web/suspension-catalog.json").readText()).kit(null)

    // ----- the code before the catalog, copied as it was -----
    private data class Old(val fPsi: Int, val fHsc: Int, val fLsc: Int, val fHsr: Int, val fLsr: Int, val sPsi: Int, val sLsc: Int, val sLsr: Int)
    private val table = listOf(
        listOf(120, 130, 71, 9, 8, 135, 9), listOf(130, 140, 76, 8, 7, 145, 8), listOf(140, 150, 81, 7, 7, 155, 8),
        listOf(150, 160, 85, 7, 6, 165, 7), listOf(160, 170, 90, 7, 6, 175, 7), listOf(170, 180, 95, 7, 5, 185, 7),
        listOf(180, 190, 99, 6, 4, 195, 6), listOf(190, 200, 104, 5, 4, 205, 6), listOf(200, 210, 109, 4, 3, 215, 5),
        listOf(210, 220, 113, 3, 2, 225, 4), listOf(220, 230, 115, 3, 1, 235, 4), listOf(230, 240, 117, 2, 0, 245, 3),
        listOf(240, 260, 120, 1, 0, 260, 2),
    )
    private fun oldBaseline(weight: Int, style: String, wheel: String): Old {
        val row = table.firstOrNull { weight >= it[0] && weight < it[1] } ?: if (weight < 120) table.first() else table.last()
        var fPsi = row[2]; var fHsc = 5; var fLsc = 10; var fHsr = row[4]; val fLsr = row[3]
        var sPsi = row[5]; var sLsc = 5; var sLsr = row[6]
        if (wheel == "mullet") sPsi += 5
        when (style) {
            "plush" -> { fPsi -= 4; sPsi -= 8; fLsc = (fLsc + 2).coerceAtMost(16); fHsc = (fHsc + 1).coerceAtMost(8); sLsc = (sLsc + 2).coerceAtMost(10) }
            "enduro" -> { fPsi += 4; sPsi += 8; fLsc = (fLsc - 2).coerceAtLeast(0); fHsc = (fHsc - 1).coerceAtLeast(0); sLsc = (sLsc - 2).coerceAtLeast(0) }
            "park" -> { fPsi += 7; sPsi += 15; fLsc = (fLsc - 3).coerceAtLeast(0); fHsc = (fHsc - 2).coerceAtLeast(0); fHsr = (fHsr - 1).coerceAtLeast(0); sLsr = (sLsr - 1).coerceAtLeast(0) }
        }
        return Old(fPsi, fHsc, fLsc, fHsr, fLsr, sPsi, sLsc, sLsr)
    }

    private fun Setup.old() = Old(forkPsi, get(kit.adj("fork_hsc")!!), get(kit.adj("fork_lsc")!!), get(kit.adj("fork_hsr")!!),
        get(kit.adj("fork_lsr")!!), shockPsi, get(kit.adj("shock_lsc")!!), get(kit.adj("shock_lsr")!!))

    @Test
    fun baseline_matches_the_old_code_for_every_weight_style_and_wheel() {
        for (w in 90..300) for (style in listOf("balanced", "plush", "enduro", "park")) for (wheel in listOf("29", "mullet")) {
            assertEquals("$w $style $wheel", oldBaseline(w, style, wheel), baseline(kit, w, style, wheel, null).old())
        }
    }

    @Test
    fun default_setup_is_the_old_default() {
        val d = defaultSetup(kit)
        assertEquals(Old(94, 5, 10, 4, 6, 195, 5, 6), d.old())
        assertEquals("OPEN", d.lever)
        assertEquals("pl-carbon-pro", d.bike)
    }

    @Test
    fun a_setup_saved_by_the_old_code_loads_the_same() {
        val old = JSONObject("""{"weight_lbs":205,"style":"park","wheel":"mullet",
            "fork":{"psi":101,"hsc":3,"lsc":7,"hsr":3,"lsr":5},"shock":{"psi":210,"lsc":3,"lsr":5,"lever":"FIRM"}}""")
        val s = parseSetup(old, kit)
        assertEquals(Old(101, 3, 7, 3, 5, 210, 3, 5), s.old())
        assertEquals(listOf(205, "park", "mullet", "FIRM"), listOf(s.weightLbs, s.style, s.wheel, s.lever))
        // and saves back in the same shape, plus the bike
        val back = s.toJson(kit)
        assertEquals("pl-carbon-pro", back.getString("bike"))
        for (k in listOf("psi", "hsc", "lsc", "hsr", "lsr")) assertEquals(old.getJSONObject("fork").getInt(k), back.getJSONObject("fork").getInt(k))
        for (k in listOf("psi", "lsc", "lsr")) assertEquals(old.getJSONObject("shock").getInt(k), back.getJSONObject("shock").getInt(k))
        assertEquals("FIRM", back.getJSONObject("shock").getString("lever"))
    }

    @Test
    fun missing_values_fall_back_to_the_defaults() {
        val s = parseSetup(JSONObject("""{"fork":{"psi":90},"shock":{}}"""), kit)
        assertEquals(Old(90, 5, 10, 4, 6, 195, 5, 6), s.old())
    }

    @Test
    fun clicks_are_kept_inside_the_adjuster_range() {
        val d = defaultSetup(kit)
        val hsc = kit.adj("fork_hsc")!!
        assertEquals(8, d.with(hsc, 12).get(hsc))
        assertEquals(0, d.with(hsc, -3).get(hsc))
        assertEquals(130, d.withSetting(kit, "fork_psi", 500).forkPsi)
    }

    @Test
    fun symptoms_change_the_same_dials_as_before() {
        val d = defaultSetup(kit)
        fun s(id: String) = SYMPTOMS.first { it.id == id }
        assertEquals(listOf("shock_bottoming", "shock_short", "fork_short"), listOf("shock_bottoming", "shock_short", "fork_short").filter { !s(it).dialsFit(kit) })
        assertTrue(SYMPTOMS.all { it.fits(kit) })
        assertEquals(8, s("brake_dive").apply(kit, d).get(kit.adj("fork_lsc")!!))
        assertEquals(7, s("harsh_hands").apply(kit, d).get(kit.adj("fork_hsc")!!))
        assertEquals(4, s("bucking").apply(kit, d).get(kit.adj("shock_lsr")!!))
        assertEquals(8, s("packing_down").apply(kit, d).get(kit.adj("shock_lsr")!!))
        assertEquals(4, s("fork_bottoming").apply(kit, d).get(kit.adj("fork_hsc")!!))
        s("poor_traction").apply(kit, d).let { assertEquals(7, it.get(kit.adj("shock_lsr")!!)); assertEquals(6, it.get(kit.adj("shock_lsc")!!)) }
        assertEquals(3, s("motor_squat").apply(kit, d).get(kit.adj("shock_lsc")!!))
        assertEquals(
            "Turn the fork's inner LSC knob 2 clicks clockwise (firmer). It props the front up under braking without making square-edge hits harsh.",
            s("brake_dive").remedy(kit, d),
        )
        assertEquals("Fork LSC 2 clicks firmer", s("brake_dive").action(kit))
        assertEquals("If sag is right, a larger volume spacer helps. The shock's volume spacer is not set in the app.", s("shock_bottoming").remedy(kit, d))
        val set = d.withSpacers(kit, false, 4)
        assertEquals("If sag is right, changing the volume spacer from 0.4 to 0.6 in³ (maximum 1 in³) helps.", s("shock_bottoming").remedy(kit, set))
        assertEquals(6, s("shock_bottoming").applySpacers(kit, set).shockSpacers)
    }

    @Test
    fun changes_list_air_and_each_dial() {
        val d = defaultSetup(kit)
        val c = d.withSetting(kit, "fork_psi", 99).withSetting(kit, "shock_lsr", 4).changesFrom(kit, d)
        assertEquals(listOf(Change("Fork air", 94, 99, "psi"), Change("Shock LSR", 6, 4, "clicks")), c)
    }
}

/** The other builds: starting points from Amflow's shock tables and FOX's charts. */
class OtherBikesTest {
    private val cat = Catalog.parse(java.io.File("../../web/suspension-catalog.json").readText())
    private fun k(id: String) = cat.kit(id)
    private fun Setup.v(kit: Kit, key: String) = get(kit.adj(key)!!)

    @Test
    fun every_bike_has_a_valid_default_setup() {
        for (b in cat.bikes) {
            val kit = cat.kit(b.id)
            val d = defaultSetup(kit)
            assertEquals(b.id, d.bike)
            assertEquals(b.wheels.first(), d.wheel)
            for (a in kit.adjs) a.max?.let { m -> assertTrue("${b.id} ${a.key}", d.get(a) in Setup.UNSET..m) }
            for (fork in listOf(true, false)) {
                val s = kit.part(fork).sag
                assertTrue("${b.id} psi", d.psi(fork) in s.psiLo..s.psiHi)
            }
        }
    }

    @Test
    fun pl_carbon_starts_from_amflow_and_fox() {
        val kit = k("pl-carbon")
        val s = baseline(kit, 180, "balanced", "29", null)
        assertEquals(99, s.forkPsi)              // FOX 36 E-Bike+ column, 180-190 lb
        assertEquals(7, s.v(kit, "fork_lsr"))    // FOX GRIP rebound, 180-190 lb
        assertEquals("OPEN", s.forkLever)
        assertEquals(160, s.shockPsi)            // Amflow PL Carbon table, 80 kg (180 lb = 81.6 kg)
        assertEquals(7, s.v(kit, "shock_lsr"))   // FOX FLOAT rebound at 160-180 psi
    }

    @Test
    fun px_carbon_pro_uses_amflow_pressure_and_no_mullet_bump() {
        val kit = k("px-carbon-pro")
        val s = baseline(kit, 180, "balanced", "mullet", null)
        assertEquals(178, s.shockPsi)            // Amflow PX table, 80 kg; sold as a mullet, so no +5
        assertEquals(99, s.forkPsi)
    }

    @Test
    fun px_carbon_shock_starts_at_weight_in_psi() {
        val kit = k("px-carbon")
        val s = baseline(kit, 180, "balanced", "mullet", null)
        assertEquals(180, s.shockPsi)            // FOX: weight in lb as psi
        assertEquals(6, s.v(kit, "shock_lsr"))   // FLOAT X rebound at 180-200 psi
    }

    @Test
    fun pr_carbon_rhythm_rebound_has_no_made_up_start() {
        val kit = k("pr-carbon")
        val s = baseline(kit, 180, "balanced", "mullet", null)
        assertEquals(Setup.UNSET, s.v(kit, "shock_lsr"))
        assertEquals("—", s.shown(kit.adj("shock_lsr")!!))
        assertEquals(7, s.v(kit, "fork_lsr"))    // FOX AWL HD rebound, 180-190 lb
        // Diagnose leaves an unknown dial alone
        val out = SYMPTOMS.first { it.id == "bucking" }.apply(kit, s)
        assertEquals(Setup.UNSET, out.v(kit, "shock_lsr"))
    }

    @Test
    fun symptoms_only_show_for_dials_the_bike_has() {
        val ids = SYMPTOMS.filter { it.fits(k("pl-carbon")) }.map { it.id }
        assertEquals(listOf("bucking", "packing_down", "fork_bottoming", "shock_bottoming", "fork_short", "shock_short"), ids)   // the last four by volume spacers
    }

    @Test
    fun fork_lever_saves_and_loads() {
        val kit = k("pl-carbon")
        val s = defaultSetup(kit).withLever(true, "FIRM")
        val back = parseSetup(s.toJson(kit), kit)
        assertEquals("FIRM", back.forkLever)
        assertEquals("pl-carbon", back.bike)
    }
}

/** A different fork or shock fitted. */
class SwapTest {
    private val cat = Catalog.parse(java.io.File("../../web/suspension-catalog.json").readText())

    @Test
    fun a_fitted_part_replaces_the_stock_one_and_is_saved() {
        val kit = cat.kit("pl-carbon-pro", "fox38-factory-gripx2-2026", null)
        assertEquals("fox38-factory-gripx2-2026", kit.fork.id)
        assertEquals("fox-floatx-factory", kit.shock.id)
        assertEquals("pl-carbon-pro|fox38-factory-gripx2-2026|fox-floatx-factory", kit.key)
        val json = defaultSetup(kit).toJson(kit)
        assertEquals("fox38-factory-gripx2-2026", json.getString("fork_part"))
        assertTrue(!json.has("shock_part"))
        assertEquals(kit.key, cat.kitOf(json).key)
        assertEquals("pl-carbon-pro", cat.kit("pl-carbon-pro").key)
    }

    @Test
    fun fox38_starts_from_its_own_chart() {
        val kit = cat.kit("pl-carbon-pro", "fox38-factory-gripx2-2026", null)
        val s = baseline(kit, 180, "balanced", "29", null)
        assertEquals(106, s.forkPsi)                       // 38 E-Bike+ column, 180-190 lb
        assertEquals(18, kit.adj("fork_lsc")!!.max)
        assertEquals(10, s.get(kit.adj("fork_lsc")!!))
        val k27 = cat.kit("pl-carbon-pro", "fox38-factory-gripx2-2027", null)
        assertEquals(80, baseline(k27, 180, "balanced", "29", null).forkPsi)  // 2027 chart
    }

    @Test
    fun float_x2_starts_from_fox_table_by_pressure() {
        val kit = cat.kit("px-carbon-pro", null, "fox-floatx2-2026")
        val s = baseline(kit, 180, "balanced", "mullet", null)
        assertEquals(178, s.shockPsi)                       // Amflow PX table still sets the air
        fun v(k: String) = s.get(kit.adj(k)!!)
        assertEquals(listOf(9, 5, 9, 4), listOf(v("shock_lsr"), v("shock_hsr"), v("shock_lsc"), v("shock_hsc")))  // 160-180 psi row
        assertTrue(SYMPTOMS.all { it.fits(kit) })
    }

    @Test
    fun an_unknown_part_id_falls_back_to_stock() {
        assertEquals("fox36-factory-gripx2", cat.kit("pl-carbon-pro", "nope", null).fork.id)
    }

    private fun Setup.v(k: Kit, key: String) = get(k.adj(key)!!)

    @Test
    fun rockshox_starts_from_its_e_bike_values() {
        // TrailHead's e-bike values in docs/BIKES.md, 160 mm of travel.
        fun fork(id: String, lb: Int) = cat.kit("pl-carbon-pro", id, null, 160.0).let { k -> baseline(k, lb, "balanced", "29", null).let { listOf(it.forkPsi, it.v(k, "fork_lsr")) } }
        assertEquals(listOf(157, 9), fork("rs-zeb-rc2-2027", 180))
        assertEquals(listOf(80, 9), fork("rs-zeb-rc2-2026", 180))
        assertEquals(listOf(90, 10), fork("rs-lyrik-rc2-2026", 180))
        val k = cat.kit("pl-carbon-pro", null, "rs-superdeluxe-rc2t-2027")
        val s = baseline(k, 180, "balanced", "29", null)
        assertEquals(180, s.shockPsi)
        assertEquals(listOf(2, 2), listOf(s.v(k, "shock_hsc"), s.v(k, "shock_lsc")))
        assertTrue("${s.v(k, "shock_lsr")}", s.v(k, "shock_lsr") in 7..8)       // TrailHead: 8 of 15 clicks; the catalog counts 14
    }

    @Test
    fun a_fitted_fork_keeps_its_travel_and_the_stock_one_has_none_saved() {
        val k = cat.kit("pl-carbon-pro", "rs-zeb-rc2-2027", null, 150.0)
        val o = defaultSetup(k).toJson(k)
        assertEquals(150.0, o.getDouble("fork_travel_mm"), 0.0)
        assertEquals(150.0, cat.kitOf(o).fork.sag.strokeMm, 0.0)
        assertTrue(!defaultSetup(cat.kit(null)).toJson(cat.kit(null)).has("fork_travel_mm"))
        // A setup saved before the travel was kept, and a travel the fork does not come in.
        assertEquals(170.0, cat.kit(null, "fox38-factory-gripx2-2026").fork.sag.strokeMm, 0.0)
        assertEquals(170.0, cat.kit(null, "fox38-factory-gripx2-2026", null, 155.0).fork.sag.strokeMm, 0.0)
    }

    @Test
    fun a_newly_fitted_fork_gets_its_own_values_and_the_shock_keeps_its_settings() {
        val a = cat.kit(null); val b = cat.kit(null, "rs-zeb-rc2-2027")
        val s = refitted(a, b, defaultSetup(a).withSetting(a, "shock_lsr", 3))
        assertEquals(baseline(b, 180, "balanced", "29", null).forkPsi, s.forkPsi)
        assertEquals(listOf(2, 7), listOf(s.v(b, "fork_hsc"), s.v(b, "fork_lsc")))
        assertEquals(listOf(195, 3), listOf(s.shockPsi, s.v(b, "shock_lsr")))
        // Another bike starts from its own values and wheels.
        val c = cat.kit("px-carbon-pro")
        val other = refitted(a, c, defaultSetup(a))
        assertEquals(listOf(178, "mullet"), listOf(other.shockPsi, other.wheel))
        // Clicks past the dial's end, as saved by an earlier version, load at the end.
        assertEquals(4, parseSetup(JSONObject("""{"fork":{"hsc":5}}"""), b).v(b, "fork_hsc"))
    }

    @Test
    fun a_new_travel_moves_only_an_untouched_fork() {
        val a = cat.kit(null, "rs-zeb-rc2-2027", null, 160.0); val b = cat.kit(null, "rs-zeb-rc2-2027", null, 180.0)
        val s = baseline(a, 180, "balanced", "29", null)
        assertEquals(baseline(b, 180, "balanced", "29", null).forkPsi, resized(a, b, s).forkPsi)
        assertEquals(s.forkPsi + 3, resized(a, b, s.copy(forkPsi = s.forkPsi + 3)).forkPsi)
        // 160 mm takes 4 tokens, 180 mm takes 3.
        assertEquals(3, resized(a, b, s.withSpacers(a, true, 4)).forkSpacers)
    }

    @Test
    fun spacers_start_unset_save_and_show_as_a_change() {
        val k = cat.kit(null)
        val d = defaultSetup(k)
        assertEquals(Setup.UNSET, d.forkSpacers)
        assertTrue(!d.toJson(k).getJSONObject("fork").has("spacers"))
        val s = d.withSpacers(k, true, 9)
        assertEquals(6, s.forkSpacers)
        assertEquals(6, parseSetup(s.toJson(k), k).forkSpacers)
        assertEquals(listOf("Fork volume spacers"), d.withSpacers(k, true, 2).changesFrom(k, s).map { it.label })
        assertEquals(3, k.fork.spacerRow!!.stock)     // FOX's E-Bike+ count at 160 mm
        assertEquals(6, baseline(k, 200, "park", "29", s).forkSpacers)
    }

    @Test
    fun five_tokens_lower_the_vivids_maximum_pressure() {
        val k = cat.kit("px-carbon", null, "rs-vivid-rc2t")
        val s = defaultSetup(k).withPsi(k, false, 360)
        assertEquals(360, s.shockPsi)
        assertEquals(300, s.withSpacers(k, false, 5).shockPsi)
    }

    @Test
    fun every_part_starts_inside_its_limits() {
        for (b in cat.bikes) for (k in cat.forksFor(b).map { cat.kit(b.id, it.id) } + cat.shocksFor(b).map { cat.kit(b.id, null, it.id) })
            for (w in listOf(120, 180, 260)) for (style in listOf("balanced", "plush", "enduro", "park")) {
                val s = baseline(k, w, style, "29", null)
                for (f in listOf(true, false)) assertTrue("${k.key} $w", s.psi(f) in k.part(f).sag.psiLo..k.part(f).maxPsi(-1))
                for (a in k.adjs) assertTrue("${k.key} ${a.key}", s.get(a) in Setup.UNSET..(a.max ?: 99))
                assertEquals(k.key, cat.kitOf(s.toJson(k)).key)
            }
    }
}
