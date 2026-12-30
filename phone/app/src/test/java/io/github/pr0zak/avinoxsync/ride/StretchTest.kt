package io.github.pr0zak.avinoxsync.ride

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StretchTest {
    private val modes = listOf(4, 4, 4, 23, 4, null, 4, 4)

    @Test fun ends_of_every_stretch() {
        assertEquals(listOf(0, 2, 4, 6, 7), RideStats.stretchEnds(modes, 4))
        assertEquals(listOf(3), RideStats.stretchEnds(modes, 23))
        assertEquals(emptyList<Int>(), RideStats.stretchEnds(modes, 1))
        assertEquals(emptyList<Int>(), RideStats.stretchEnds(emptyList(), 4))
        assertEquals(listOf(0, 2), RideStats.stretchEnds(listOf(4, 4, 4), 4))
        assertEquals(listOf(0), RideStats.stretchEnds(listOf(20, 4, 4), 20))
    }

    @Test fun each_tap_goes_on_and_starts_over_after_the_last() {
        val stops = RideStats.stretchEnds(modes, 4)
        assertEquals(0, RideStats.nextStop(stops, null))
        assertEquals(2, RideStats.nextStop(stops, 0))
        assertEquals(4, RideStats.nextStop(stops, 3)) // the cursor was moved by hand
        assertEquals(0, RideStats.nextStop(stops, 7))
        assertEquals(3, RideStats.nextStop(listOf(3), 3))
        assertNull(RideStats.nextStop(emptyList(), 3))
    }
}
