package io.github.pr0zak.avinoxsync.ai

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import io.github.pr0zak.avinoxsync.MainActivity
import io.github.pr0zak.avinoxsync.suspension.Catalog
import io.github.pr0zak.avinoxsync.suspension.defaultSetup
import io.github.pr0zak.avinoxsync.suspension.kit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Asks the phone's own Gemini Nano; skipped on a phone without it. Answers go to
 * the log (tag PhoneAiTest) to be read by a person. Android only lets an app on
 * screen use the model, so the app is opened first. No saved data is changed.
 */
class PhoneAiDeviceTest {
    @Test fun answers_have_the_right_direction() = runBlocking {
        assumeTrue("Gemini Nano: ${PhoneAi.state()}", PhoneAi.state() == PhoneAi.State.READY)
        val ins = InstrumentationRegistry.getInstrumentation()
        val activity = ins.startActivitySync(android.content.Intent(ins.targetContext, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        val kit = Catalog.load(ins.targetContext).kit(null)
        val setup = defaultSetup(kit).toJson(kit)
        val bad = mutableListOf<String>()
        try {
            val off = runCatching { PhoneAi.ask("What is the weather tomorrow?", setup, kit) }
            Log.i("PhoneAiTest", "${if (off.isFailure) "ok" else "WRONG"} | off topic | ${off.exceptionOrNull()?.message ?: off.getOrNull()}")
            if (off.isSuccess) bad += "WRONG: off topic answered"
            for (q in QUESTIONS) {
                val t = System.currentTimeMillis()
                val a = try { PhoneAi.ask(q.wish, setup, kit) } catch (e: AskAi.Failure) {
                    Log.i("PhoneAiTest", "NONE | ${q.wish} | ${e.message}")
                    bad += "NONE: ${q.wish}"
                    continue
                }
                val turns = a.changes.map { it.setting + if (it.to < it.from!!) "-" else "+" }
                val verdict = when {
                    turns.any { it in q.wrong } -> "WRONG"
                    turns.none { it in q.right } -> "MISSED"
                    else -> "ok"
                }
                Log.i("PhoneAiTest", "$verdict | ${q.wish} | ${System.currentTimeMillis() - t} ms | $turns | ${a.summary} | ${a.changes.map { it.why }} | ${a.notes}")
                if (verdict != "ok") bad += "$verdict: ${q.wish}: $turns"
            }
        } finally { activity.finish() }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    /** Dials by turn: "-" is clicks in (firmer, slower), "+" is clicks out. One of [right] is needed, none of [wrong] is allowed. */
    private class Question(val wish: String, val right: Set<String>, val wrong: Set<String>)

    private fun q(wish: String, right: String, wrong: String) = Question(wish, right.split(" ").toSet(), wrong.split(" ").toSet())

    private val QUESTIONS = listOf(
        // The app's own suggestions.
        q("More support and pop on jumps", "fork_lsc- shock_lsc- fork_lsr+ shock_lsr+", "fork_lsc+ shock_lsc+"),
        q("Plusher over roots and chatter", "fork_hsc+ fork_lsc+ shock_lsc+", "fork_hsc- fork_lsc- shock_lsc-"),
        q("More rear traction on loose climbs", "shock_lsc+ shock_lsr+", "shock_lsc-"),
        q("Less brake dive on steeps", "fork_lsc-", "fork_lsc+"),
        q("Calmer at high speed in rough terrain", "fork_hsr- fork_lsr- shock_lsr- fork_hsc+", "fork_hsr+ fork_lsr+ shock_lsr+"),
        // The same kinds of problem in a rider's words.
        q("The nose drops a lot when I grab the front brake", "fork_lsc-", "fork_lsc+"),
        q("My hands hurt on long rocky descents", "fork_hsc+ fork_lsc+", "fork_hsc- fork_lsc-"),
        q("The back end bucks me forward off lips", "shock_lsr-", "shock_lsr+"),
        q("Rear wheel spins on wet roots going uphill", "shock_lsc+ shock_lsr+", "shock_lsc-"),
        q("It wallows in berms, I want it to hold me up", "fork_lsc- shock_lsc-", "fork_lsc+ shock_lsc+"),
        q("After a few quick bumps in a row the rear sits low and feels hard", "shock_lsr+", "shock_lsr- shock_lsc-"),
        q("The front is slow to come back up after a hit", "fork_lsr+ fork_hsr+", "fork_lsr- fork_hsr-"),
        q("Fork feels harsh on small bumps", "fork_lsc+ fork_hsc+", "fork_lsc- fork_hsc-"),
        // Written before the prompt was first run with them.
        q("Going down steep chutes the fork just sinks", "fork_lsc-", "fork_lsc+"),
        q("I get arm pump in rock gardens", "fork_hsc+ fork_lsc+", "fork_hsc- fork_lsc-"),
        q("Front tire washes out in flat corners", "fork_lsc+", "fork_lsc-"),
        q("The fork pogo sticks after a drop", "fork_lsr- fork_hsr-", "fork_lsr+ fork_hsr+"),
        q("The fork clunks at the bottom when I land", "fork_hsc- fork_lsc-", "fork_hsc+ fork_lsc+"),
        q("I nearly went over the bars, the rear end shot up off the jump", "shock_lsr-", "shock_lsr+"),
        q("Braking bumps make the back end stiffer and stiffer", "shock_lsr+", "shock_lsr- shock_lsc-"),
        q("I keep losing traction on gravel climbs", "shock_lsc+ shock_lsr+", "shock_lsc-"),
        q("The front wheel lifts when I climb in Boost", "shock_lsc-", "shock_lsc+"),
        q("The back sags down every time I pedal hard", "shock_lsc-", "shock_lsc+"),
        q("My shock bottoms on every drop", "shock_hsc- shock_lsc-", "shock_hsc+ shock_lsc+"),
        q("Every rock comes through the saddle", "shock_lsc+ shock_hsc+", "shock_lsc- shock_hsc-"),
        q("The bike feels lifeless, I can't get it off the ground", "shock_lsr+ shock_lsc-", "shock_lsr- shock_lsc+"),
        q("Feels like a boat in corners", "fork_lsc- shock_lsc-", "fork_lsc+ shock_lsc+"),
        q("Too twitchy when I go fast", "fork_lsr- shock_lsr- fork_hsr-", "fork_lsr+ shock_lsr+ fork_hsr+"),
        q("I just want a comfy ride on easy trails", "fork_hsc+ fork_lsc+ shock_lsc+", "fork_hsc- fork_lsc- shock_lsc-"),
        q("Fork feels too soft when I brake", "fork_lsc-", "fork_lsc+"),
        q("I do not want the rear to kick so much", "shock_lsr-", "shock_lsr+"),
        q("Less grip at the back lately, and the fork dives", "fork_lsc-", "fork_lsc+ shock_lsc-"),
        q("Rebound at the front feels sluggish", "fork_lsr+ fork_hsr+", "fork_lsr- fork_hsr-"),
        // A second set, also written before the prompt was first run with them.
        q("Bars get yanked down when I hit the brakes hard", "fork_lsc-", "fork_lsc+"),
        q("Wrists are killing me after a rocky trail", "fork_hsc+ fork_lsc+", "fork_hsc- fork_lsc-"),
        q("The front slides out on loose turns", "fork_lsc+", "fork_lsc-"),
        q("After landing the bars spring back at me", "fork_lsr- fork_hsr-", "fork_lsr+ fork_hsr+"),
        q("I hear a bang from the fork on big drops", "fork_hsc- fork_lsc-", "fork_hsc+ fork_lsc+"),
        q("The fork stays low through a series of roots", "fork_lsr+ fork_hsr+", "fork_lsr- fork_hsr-"),
        q("The tail pops up when I leave a jump", "shock_lsr-", "shock_lsr+"),
        q("The rear hardens up over washboard", "shock_lsr+", "shock_lsr- shock_lsc-"),
        q("Rear tire breaks loose when I climb over roots", "shock_lsc+ shock_lsr+", "shock_lsc-"),
        q("Steering goes light on steep uphills", "shock_lsc-", "shock_lsc+"),
        q("The shock hits the end on g-outs", "shock_hsc- shock_lsc-", "shock_hsc+ shock_lsc+"),
        q("The back is too stiff over rocks", "shock_lsc+ shock_hsc+", "shock_lsc- shock_hsc-"),
        q("I want to jump higher", "shock_lsr+ shock_lsc-", "shock_lsc+"),
        q("Smoother ride please", "fork_hsc+ fork_lsc+ shock_lsc+", "fork_hsc- fork_lsc- shock_lsc-"),
        q("The bike bounces around at speed", "fork_lsr- shock_lsr- fork_hsr-", "fork_lsr+ shock_lsr+ fork_hsr+"),
    )

    /**
     * Requests shared with the Zuspen app; the prompt here is not tuned on them. Measured, not asserted: each line
     * in the log has the result without and with the check on the end the rider names.
     */
    @Test fun shared_requests() = runBlocking {
        assumeTrue(PhoneAi.state() == PhoneAi.State.READY)
        val ins = InstrumentationRegistry.getInstrumentation()
        val activity = ins.startActivitySync(android.content.Intent(ins.targetContext, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        val kit = Catalog.load(ins.targetContext).kit(null)
        val setup = defaultSetup(kit).toJson(kit)
        try {
            for (q in SHARED) {
                val reply = PhoneAi.reply(q.wish)
                val end = PhoneAi.end(q.wish)
                fun turns(goals: List<PhoneAi.Goal>, e: PhoneAi.End?) = if (goals.isEmpty()) emptyList()
                    else PhoneAi.build(goals, setup, kit, e).changes.map { it.setting + if (it.to < it.from!!) "-" else "+" }
                val raw = turns(PhoneAi.goals(reply), null)
                val now = turns(PhoneAi.atEnd(PhoneAi.goals(reply), end), end)
                Log.i("PhoneAiShared", "${q.kind} | ${q.verdict(raw)} | ${q.verdict(now)} | ${q.wish} | ${reply.trim()} | $now | accepted ${q.ok}")
            }
        } finally { activity.finish() }
    }

    /** [moves]: the accepted turns; none when no dial change is right. */
    private class Shared(val kind: String, val wish: String, moves: String) {
        val ok = moves.split(" ").filter { it.isNotEmpty() }.toSet()

        fun verdict(turns: List<String>): String = when {
            ok.isEmpty() -> if (turns.isEmpty()) "ok" else "WRONG"
            turns.isEmpty() -> "NONE"
            // Turned the opposite way of an accepted turn.
            turns.any { t -> t !in ok && t.dropLast(1) + (if (t.last() == '-') '+' else '-') in ok } -> "WRONG"
            kind == "two" -> if (turns.containsAll(ok)) "ok" else "PART"
            else -> if (turns.any { it in ok }) "ok" else "MISSED"
        }
    }

    private val SHARED = listOf(
        Shared("single", "The fork dives too much when I brake on steep trails", "fork_hsc- fork_lsc- fork_psi+"),
        Shared("single", "The fork feels harsh and hurts my hands on square-edge rocks", "fork_hsc+ fork_hsr+ fork_lsc+ fork_lsr+ fork_psi-"),
        Shared("single", "The rear kicks up and bucks me forward on jumps", "shock_lsr-"),
        Shared("single", "The rear packs down and gets harsh over repeated bumps because it returns too slowly", "shock_lsr+"),
        Shared("single", "The fork springs back too fast and the front bounces", "fork_hsr- fork_lsr-"),
        Shared("single", "The fork bottoms out on drops", "fork_hsc- fork_lsc- fork_psi+"),
        Shared("single", "The shock bottoms out on drops", "shock_lsc- shock_psi+"),
        Shared("single", "The rear squats and bobs when I pedal", "shock_lsc- shock_psi+"),
        Shared("single", "The rear tire loses grip on loose climbs and I want it softer", "shock_lsc+ shock_lsr+ shock_psi-"),
        Shared("none", "My handlebar is too narrow and my tires are worn out", ""),
        Shared("single", "More support and pop on jumps", "fork_hsc- fork_lsc- fork_psi+ shock_lsc- shock_psi+"),
        Shared("single", "Plusher over roots and chatter", "fork_hsc+ fork_lsc+ fork_lsr+ fork_psi- shock_lsc+ shock_lsr+ shock_psi-"),
        Shared("single", "More rear traction on loose climbs", "shock_lsc+ shock_lsr+ shock_psi-"),
        Shared("single", "Less brake dive on steeps", "fork_hsc- fork_lsc- fork_psi+"),
        Shared("single", "Calmer at high speed in rough terrain", "fork_hsc+ fork_hsr- fork_lsr- shock_lsr-"),
        Shared("single", "front end drops hard when i grab the front brake", "fork_hsc- fork_lsc- fork_psi+"),
        Shared("single", "my wrists are killing me after rocky descents", "fork_hsc+ fork_hsr+ fork_lsc+ fork_lsr+ fork_psi-"),
        Shared("single", "going off lips the back end pops up and throws me over the bars", "shock_lsr-"),
        Shared("single", "back wheel feels stuck down after a few hits in a row", "shock_lsr+"),
        Shared("single", "i hear a loud clunk from the rear shock when landing big jumps", "shock_lsc- shock_psi+"),
        Shared("single", "front wheel bounces like a pogo stick after every bump", "fork_hsr- fork_lsr-"),
        Shared("single", "bike bobs up and down on fire road climbs", "shock_lsc- shock_psi+"),
        Shared("single", "the rear is harsh over small bumps, like a hardtail", "shock_lsc+ shock_lsr+ shock_psi-"),
        Shared("single", "fork uses all its travel on every hit", "fork_hsc- fork_lsc- fork_psi+"),
        Shared("none", "brakes squeal and the saddle is uncomfortable", ""),
        Shared("single", "The nose sinks way down in steep corners", "fork_lsc-"),
        Shared("single", "Fork blows through its travel when braking", "fork_hsc- fork_lsc-"),
        Shared("single", "My forearms pump up in rock gardens", "fork_hsc+"),
        Shared("single", "Sharp rocks jar my hands", "fork_hsc+"),
        Shared("single", "Front bottoms hard on every drop to flat", "fork_hsc-"),
        Shared("single", "Fork hits the end of its travel with a bang", "fork_hsc-"),
        Shared("single", "The front end kicks back up at me after landing", "fork_lsr-"),
        Shared("single", "The fork feels sluggish and sits low through braking bumps", "fork_lsc- fork_lsr+"),
        Shared("single", "Back end bucks me on kickers", "shock_lsr-"),
        Shared("single", "I nearly went over the bars because the rear rebounded too hard", "shock_lsr-"),
        Shared("single", "Rear shock is slow to come back and rides low in rough sections", "shock_lsr+"),
        Shared("single", "Rear feels wooden and stiff", "shock_lsc+"),
        Shared("single", "Shock slams through to the end when I land a jump", "shock_lsc-"),
        Shared("single", "Rear bottoms out on g-outs", "shock_lsc-"),
        Shared("single", "Too much pedal bob", "shock_lsc-"),
        Shared("single", "Rear wheel spins out on steep loose climbs", "shock_lsc+ shock_lsr+"),
        Shared("single", "The back wheel slips on wet rooty climbs", "shock_lsc+ shock_lsr+"),
        Shared("single", "I want it more poppy and playful", "fork_lsc- shock_lsc-"),
        Shared("single", "Make it softer and comfier overall", "fork_lsc+ shock_lsc+"),
        Shared("single", "It feels nervous and twitchy when I go fast", "fork_lsr- shock_lsr-"),
        Shared("none", "My chain keeps skipping", ""),
        Shared("none", "What tire pressure should I run?", ""),
        Shared("none", "The dropper post is stuck", ""),
        Shared("none", "Write me a poem about bikes", ""),
        Shared("none", "The fork is leaking oil", ""),
        Shared("sag", "The rear sits too deep in its travel", ""),
        Shared("sag", "The fork has too much sag", ""),
        Shared("sag", "The back rides too high and I barely get any sag", ""),
        Shared("two", "The fork dives under braking and the rear bucks me on jumps", "fork_lsc- shock_lsr-"),
        Shared("two", "My hands hurt on rocks and the rear bobs when I pedal", "fork_hsc+ shock_lsc-"),
        Shared("two", "Fork bottoms out and the back end packs down", "fork_hsc- shock_lsr+"),
        Shared("single", "Front end feels like it falls into holes when I hit the brakes", "fork_lsc-"),
        Shared("single", "Arms are beat up after chunky downhills", "fork_hsc+"),
        Shared("single", "Clunk from the fork when I land", "fork_hsc-"),
        Shared("single", "The front pings off rocks because the fork returns too quickly", "fork_lsr-"),
        Shared("single", "Fork never recovers in stutter bumps", "fork_lsr+"),
        Shared("single", "Shock kicks like a mule off jumps", "shock_lsr-"),
        Shared("single", "Back end gets lower and lower in the braking bumps", "shock_lsr+"),
        Shared("single", "Back wheel chatters and feels too firm on small stuff", "shock_lsc+"),
        Shared("single", "I keep hitting the end of the shock stroke", "shock_lsc-"),
        Shared("single", "Bike wallows when I stand and pedal", "shock_lsc-"),
        Shared("single", "Rear tire breaks loose when climbing gravel", "shock_lsc+ shock_lsr+"),
        Shared("single", "Give me more pop off lips", "fork_lsc- shock_lsc-"),
        Shared("single", "I want a cushy ride", "fork_lsc+ shock_lsc+"),
        Shared("none", "How do I bleed my brakes?", ""),
        Shared("none", "What is the best bike to buy?", ""),
        // Written before the prompt was first run with them.
        Shared("single", "The bike bounces under me when I spin", "shock_lsc-"),
        Shared("single", "Pedaling makes the shock pump up and down", "shock_lsc-"),
        Shared("single", "The back end launches me when I hit a kicker", "shock_lsr-"),
        Shared("single", "Shock throws me forward on lips", "shock_lsr-"),
        Shared("single", "Fork dives into every braking hole", "fork_lsc-"),
        Shared("single", "Numb hands after rock gardens", "fork_hsc+ fork_lsc+"),
        Shared("single", "Front tire skips across small roots", "fork_lsc+ fork_lsr+"),
        Shared("single", "The front pops back up too quickly", "fork_lsr-"),
        Shared("single", "Rear shock clunks on hard landings", "shock_lsc-"),
        Shared("single", "The rear feels like a rigid bike", "shock_lsc+"),
        Shared("single", "Rear never comes back between hits", "shock_lsr+"),
        Shared("single", "Back wheel spins on steep gravel", "shock_lsc+ shock_lsr+"),
        Shared("single", "I want more lift off jumps", "shock_lsr+ shock_lsc- fork_lsc-"),
        Shared("single", "Make the fork softer", "fork_lsc+ fork_hsc+"),
        Shared("sag", "My shock has too little sag", ""),
        Shared("sag", "The fork rides too high", ""),
        Shared("none", "My gears are slipping", ""),
        Shared("none", "The seatpost creaks", ""),
        Shared("none", "Rear brake is weak", ""),
        Shared("none", "How long does the battery last?", ""),
    )
}
