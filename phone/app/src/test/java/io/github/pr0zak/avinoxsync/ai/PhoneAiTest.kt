package io.github.pr0zak.avinoxsync.ai

import io.github.pr0zak.avinoxsync.suspension.Catalog
import io.github.pr0zak.avinoxsync.suspension.SYMPTOMS
import io.github.pr0zak.avinoxsync.suspension.kit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Gemini Nano names a goal; the table turns it into values inside each dial's range. */
class PhoneAiTest {
    private val cat = Catalog.parse(File("../../web/suspension-catalog.json").readText())
    private val kit = cat.kit(null)
    private val setup = JSONObject("""{"weight_lbs":180,"fork":{"psi":94,"hsc":5,"lsc":10,"hsr":4,"lsr":6},"shock":{"psi":195,"lsc":5,"lsr":6}}""")

    private fun got(reply: String, s: JSONObject = setup) = PhoneAi.build(PhoneAi.goals(reply), s, kit).changes.map { it.setting to it.to }

    @Test fun goals_turn_the_dials_the_right_way() {
        // Clicks count out from closed: firmer and slower go down, softer and faster go up.
        assertEquals(listOf("fork_lsc" to 8), got("front_dive"))
        assertEquals(listOf("fork_hsc" to 7), got("front_harsh_rocks"))
        assertEquals(listOf("shock_lsr" to 4), got("rear_kick"))
        assertEquals(listOf("shock_lsr" to 7, "shock_lsc" to 6), got("rear_grip"))
    }

    /** Diagnose and Ask AI must not disagree about the same problem. */
    @Test fun goals_agree_with_the_diagnose_table() {
        val same = mapOf("brake_dive" to "front_dive", "harsh_hands" to "front_harsh_rocks", "bucking" to "rear_kick", "packing_down" to "rear_packs",
            "fork_bottoming" to "front_bottoms", "shock_bottoming" to "rear_bottoms", "poor_traction" to "rear_grip", "motor_squat" to "rear_squat")
        for ((symptom, goal) in same) {
            val steps = SYMPTOMS.first { it.id == symptom }.steps.map { Triple(it.fork, it.id, it.delta) }
            assertEquals(symptom, steps, PhoneAi.GOALS.first { it.id == goal }.turns.map { Triple(it.fork, it.ids.first(), it.delta) })
        }
    }

    @Test fun replies_are_read_loosely_and_capped() {
        assertEquals(listOf("front_dive", "rear_kick"), PhoneAi.goals("**Front_dive**, rear_kick, pop\n").map { it.id })
        assertEquals(emptyList<String>(), PhoneAi.goals("none").map { it.id })
        assertThrows(AskAi.Failure::class.java) { PhoneAi.build(PhoneAi.goals("I cannot help."), setup, kit) }
        // Two goals on one dial: the first one named counts.
        assertEquals(listOf("shock_lsr" to 4), got("rear_kick, rear_packs"))
    }

    @Test fun the_end_the_rider_names_wins() {
        fun ids(reply: String, wish: String) = PhoneAi.atEnd(PhoneAi.goals(reply), PhoneAi.end(wish)).map { it.id }
        assertEquals(listOf("front_bottoms"), ids("rear_bottoms", "The fork bottoms out on drops"))
        assertEquals(listOf("rear_packs"), ids("front_slow", "Back end stays down over bumps"))
        assertEquals(listOf("front_bouncy"), ids("rear_kick", "The fork springs back at me"))
        // Both ends or neither named: the model's word stands.
        assertEquals(listOf("rear_kick"), ids("rear_kick", "The fork is fine but the rear kicks"))
        assertEquals(listOf("rear_kick"), ids("rear_kick", "It throws me forward"))
        // Felt at the front, fixed at the rear.
        assertEquals(listOf("rear_squat"), ids("rear_squat", "The front wheel lifts on climbs"))
        val a = PhoneAi.build(PhoneAi.goals("plush"), setup, kit, PhoneAi.end("Make the fork plusher"))
        assertEquals(listOf("fork_hsc" to 7), a.changes.map { it.setting to it.to })
        assertEquals("Understood as: a plusher ride (front).", a.summary)
    }

    @Test fun limits_and_unset_dials_are_said_not_guessed() {
        val s = JSONObject(setup.toString()).apply { getJSONObject("fork").put("lsc", 0); getJSONObject("shock").put("lsc", -1) }
        val a = PhoneAi.build(PhoneAi.goals("support"), s, kit)
        assertTrue(a.changes.isEmpty())
        assertEquals(2, a.notes.size)
        assertTrue(a.notes.toString(), a.notes[0].contains("cannot go firmer") && a.notes[1].endsWith("is not set in the app."))
        // A dial with five positions turns one at a time.
        val zeb = cat.kit(null, "rs-zeb-rc2-2027")
        val z = JSONObject("""{"fork":{"psi":147,"hsc":2,"lsc":7,"lsr":10},"shock":{"psi":195,"lsc":5,"lsr":6}}""")
        assertEquals(listOf(3), PhoneAi.build(PhoneAi.goals("front_harsh_rocks"), z, zeb).changes.map { it.to })
    }

    @Test fun every_goal_works_or_explains_itself_on_every_bike() {
        for (b in cat.bikes) for (f in cat.forksFor(b)) for (g in PhoneAi.GOALS) {
            val a = PhoneAi.build(listOf(g), setup, cat.kit(b.id, f.id))
            assertTrue("${b.id} ${f.id} ${g.id}", a.changes.isNotEmpty() || a.notes.isNotEmpty())
        }
        // About 4 characters a token: room for a 2,000 character wish inside 4,096.
        assertTrue(PhoneAi.prompt("").length < 6000)
    }

    @Test fun a_key_is_used_first_and_the_choice_counts_only_when_it_can() {
        val no = PhoneAi.State.UNSUPPORTED; val yes = PhoneAi.State.READY
        assertEquals(AskAi.Engine.CLAUDE, AskAi.pick("", true, yes))
        assertEquals(AskAi.Engine.PHONE, AskAi.pick("", false, yes))
        assertEquals(AskAi.Engine.PHONE, AskAi.pick("PHONE", true, yes))
        assertEquals(AskAi.Engine.CLAUDE, AskAi.pick("PHONE", true, no))
        assertEquals(AskAi.Engine.PHONE, AskAi.pick("CLAUDE", false, PhoneAi.State.NEEDS_DOWNLOAD))
        assertNull(AskAi.pick("PHONE", false, no))
    }
}
