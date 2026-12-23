package io.github.pr0zak.avinoxsync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveRideTest {
    private fun motion(motor: Int, gear: Int = 7) = Motion(2, motor, 100, 30, 20, 25, 80, gear)

    @Test fun fields_are_read_from_their_offsets() {
        val p = ByteArray(35)
        p[9] = 2
        fun put(o: Int, v: Int) { p[o] = v.toByte(); p[o + 1] = (v shr 8).toByte() }
        // The four maximums (10, 12, 18, 20) and 26, 28 are not used.
        put(10, 9001); put(12, 9002); put(14, 301); put(16, 302)
        put(18, 9003); put(20, 9004); put(22, 303); put(24, 304)
        put(26, 9005); put(28, 9006); put(30, 40000); put(32, 306)
        p[34] = 7
        assertEquals(Motion(2, 301, 302, 303, 304, 40000, 306, 7), Motion.parse(p))
        assertNull(Motion.parse(ByteArray(34)))
    }

    @Test fun power_is_averaged_over_one_second_and_the_gear_is_not() {
        val s = MotionSmoother()
        assertEquals(100, s.add(0, motion(100)).motorPower)
        val second = s.add(500, motion(200, gear = 8))
        assertEquals(150, second.motorPower)
        assertEquals(8, second.gear)
        assertEquals(250, s.add(1_000, motion(300)).motorPower)   // the first one is out
        s.clear()
        assertEquals(0, s.add(1_100, motion(0)).motorPower)
    }

    /** A bike whose setting can be read and written, and that can stop answering. */
    private class Bike(var value: Int?) {
        var stored: Int? = null
        var answers = true
        var accepts = true
        var storageWorks = true
        val writes = mutableListOf<Int>()
        val switch = LiveDataSwitch(
            stored = { stored },
            store = { v -> if (storageWorks) stored = v; storageWorks },
            read = { check(answers) { "No reply" }; value },
            write = { v -> check(answers) { "No reply" }; writes += v; if (accepts) value = v; value == v },
        )
    }

    @Test fun setting_is_turned_on_and_put_back() = runBlocking {
        val b = Bike(0)
        assertEquals(LiveDataSwitch.On.YES, b.switch.turnOn())
        assertEquals(1, b.value); assertEquals(0, b.stored)
        assertTrue(b.switch.restore())
        assertEquals(0, b.value); assertNull(b.stored)
    }

    @Test fun setting_that_was_on_already_stays_on() = runBlocking {
        val b = Bike(1)
        assertEquals(LiveDataSwitch.On.YES, b.switch.turnOn())
        assertTrue(b.switch.restore())
        assertEquals(1, b.value); assertTrue(b.writes.isEmpty())
    }

    /** After a lost connection the bike reads 1; that is the app's doing and must not become the stored value. */
    @Test fun own_value_survives_a_lost_connection() = runBlocking {
        val b = Bike(0)
        b.switch.turnOn()
        b.answers = false
        assertThrows(IllegalStateException::class.java) { runBlocking { b.switch.restore() } }
        assertEquals(0, b.stored)
        b.answers = true
        assertEquals(LiveDataSwitch.On.YES, b.switch.turnOn())
        assertTrue(b.switch.restore())
        assertEquals(0, b.value); assertNull(b.stored)
    }

    @Test fun unreadable_setting_is_never_written() = runBlocking {
        val b = Bike(null)
        assertEquals(LiveDataSwitch.On.UNSUPPORTED, b.switch.turnOn())
        assertTrue(b.writes.isEmpty()); assertNull(b.stored)
    }

    @Test fun nothing_is_written_when_the_value_cannot_be_stored() {
        val b = Bike(0).apply { storageWorks = false }
        assertThrows(IllegalStateException::class.java) { runBlocking { b.switch.turnOn() } }
        assertTrue(b.writes.isEmpty())
    }

    @Test fun refused_restore_keeps_the_stored_value() = runBlocking {
        val b = Bike(0)
        b.switch.turnOn()
        b.accepts = false
        assertFalse(b.switch.restore())
        assertEquals(0, b.stored)
    }

    @Test fun refused_change_can_still_be_put_back() = runBlocking {
        val b = Bike(0).apply { accepts = false }
        assertEquals(LiveDataSwitch.On.REFUSED, b.switch.turnOn())
        assertEquals(0, b.stored)
        assertTrue(b.switch.restore())
        assertNull(b.stored)
    }

    @Test fun restore_without_a_stored_value_writes_nothing() = runBlocking {
        val b = Bike(1)
        assertTrue(b.switch.restore())
        assertTrue(b.writes.isEmpty())
    }

    @Test fun average_starts_again_after_a_gap_or_a_step_back_in_time() {
        val s = MotionSmoother()
        s.add(10_000, motion(100))
        assertEquals(300, s.add(12_000, motion(300)).motorPower)
        assertEquals(500, s.add(5_000, motion(500)).motorPower)
    }

    @Test fun trace_keeps_the_last_minute_and_equal_values() {
        var t = emptyList<PowerPoint>()
        for (at in 0L..70_000L step 200) t = t.plusPower(at, motion(0), 60_000)   // stopped: the same values each time
        assertEquals(10_000L, t.first().at); assertEquals(70_000L, t.last().at)
        assertEquals(301, t.size)
        t = t.plusPower(100_000, null, 60_000)                                    // no values: only drops
        assertEquals(40_000L, t.first().at); assertEquals(70_000L, t.last().at)
        assertTrue(t.plusPower(200_000, null, 60_000).isEmpty())
    }
}
