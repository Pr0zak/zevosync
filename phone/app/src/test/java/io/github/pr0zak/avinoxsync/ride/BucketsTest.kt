package io.github.pr0zak.avinoxsync.ride

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BucketsTest {
    @Test fun every_sample_belongs_to_a_group() {
        for (size in 301..5000) {
            assertEquals(0, Buckets.start(0, size, 300))
            assertEquals(size, Buckets.start(300, size, 300))
        }
    }

    /** With Float group sizes, 318 samples lost the last one and a gear known only there was gone. */
    @Test fun last_sample_is_kept() {
        val v = List<Float?>(317) { null } + 5f
        assertEquals(5f, Buckets.mostUsed(v, 300).last())
        assertEquals(5f, Buckets.average(v, 300).last())
    }

    @Test fun most_used_value_wins_and_unknown_is_skipped() {
        assertEquals(listOf(9f, null), Buckets.mostUsed(listOf(null, 9f, 9f, 10f, null, null, null, null), 2))
        assertEquals(listOf(9f, 10f), Buckets.average(listOf(null, 9f, 10f, 10f), 2))
    }

    @Test fun short_series_is_unchanged() {
        val v = listOf(3f, null, 9f)
        assertEquals(v, Buckets.mostUsed(v, 300))
        assertTrue(Buckets.average(emptyList(), 300).isEmpty())
    }
}
