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
}
