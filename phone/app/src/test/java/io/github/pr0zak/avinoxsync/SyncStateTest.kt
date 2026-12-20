package io.github.pr0zak.avinoxsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** State transitions for shared sync progress and post-sync actions. */
class SyncStateTest {
    @Test fun enqueue_rejects_second_sync_until_finished() {
        val tracker = SyncTracker()
        assertFalse(tracker.state.value.running)

        assertTrue(tracker.enqueue())
        assertTrue(tracker.state.value.running)
        assertEquals("Starting sync…", tracker.state.value.message)

        // Pressing Sync now again while queued or running must not start a second one.
        assertFalse(tracker.enqueue())

        tracker.start(fromEnqueue = true)
        tracker.progress("Connecting to bike…")
        assertFalse(tracker.enqueue())
        assertEquals("Connecting to bike…", tracker.state.value.message)

        tracker.finish("bike: nothing new")
        assertFalse(tracker.state.value.running)
        assertNull(tracker.state.value.message)
        assertEquals("bike: nothing new", tracker.state.value.lastResultMessage)
        assertEquals(1L, tracker.state.value.completedCount)

        // Once finished, another sync can be queued.
        assertTrue(tracker.enqueue())
        assertTrue(tracker.state.value.running)
    }

    @Test fun nested_worker_and_syncer_publish_once_when_both_end() {
        val tracker = SyncTracker()
        assertTrue(tracker.enqueue())
        tracker.start(fromEnqueue = true) // SyncWorker.doWork
        tracker.start()                   // Syncer.runLocked

        tracker.progress("Downloading ride 12 (45%)…")
        assertEquals("Downloading ride 12 (45%)…", tracker.state.value.message)

        // Inner Syncer finishes; worker is still finishing backup/cleanup.
        tracker.finish("bike: 1 of 1 ride downloaded")
        assertTrue(tracker.state.value.running)
        assertEquals(0L, tracker.state.value.completedCount)

        // Outer worker finishes; now UI transitions to idle with the result.
        tracker.finish()
        assertFalse(tracker.state.value.running)
        assertNull(tracker.state.value.message)
        assertEquals("bike: 1 of 1 ride downloaded", tracker.state.value.lastResultMessage)
        assertEquals(1L, tracker.state.value.completedCount)
    }

    @Test fun concurrent_duplicate_worker_does_not_clear_active_sync() {
        val tracker = SyncTracker()
        // Periodic sync starts.
        tracker.start(fromEnqueue = false)
        tracker.start()
        tracker.progress("Downloading ride 4 (20%)…")

        // A second worker enters and exits immediately because Syncer saw alreadyRunning.
        tracker.start(fromEnqueue = true)
        tracker.finish()

        assertTrue(tracker.state.value.running)
        assertEquals("Downloading ride 4 (20%)…", tracker.state.value.message)
        assertEquals(0L, tracker.state.value.completedCount)

        // Periodic sync finishes.
        tracker.finish("bike: 1 of 1 ride downloaded")
        tracker.finish()
        assertFalse(tracker.state.value.running)
        assertEquals(1L, tracker.state.value.completedCount)
    }

    @Test fun cancelled_run_returns_to_idle_without_incrementing_completed_count() {
        val tracker = SyncTracker()
        // First sync completes with "bike: off".
        tracker.enqueue()
        tracker.start(fromEnqueue = true)
        tracker.finish("bike: off")
        assertEquals(1L, tracker.state.value.completedCount)

        // Second sync is cancelled before returning a result.
        tracker.enqueue()
        tracker.start(fromEnqueue = true)
        tracker.progress("Connecting to bike…")
        tracker.finish(resultMessage = null)

        assertFalse(tracker.state.value.running)
        assertNull(tracker.state.value.message)
        assertEquals(1L, tracker.state.value.completedCount)
    }

    @Test fun cancel_enqueue_reverts_when_idle_only() {
        val tracker = SyncTracker()
        assertTrue(tracker.enqueue())
        tracker.cancelEnqueue()
        assertFalse(tracker.state.value.running)
        assertNull(tracker.state.value.message)
        assertEquals(0L, tracker.state.value.completedCount)
    }

    @Test fun consecutive_identical_results_increment_completed_count() {
        val tracker = SyncTracker()
        repeat(2) {
            tracker.enqueue()
            tracker.start(fromEnqueue = true)
            tracker.finish("bike: off")
        }
        assertEquals(2L, tracker.state.value.completedCount)
        assertEquals("bike: off", tracker.state.value.lastResultMessage)
    }

    @Test fun progress_while_idle_is_ignored() {
        val tracker = SyncTracker()
        tracker.progress("Connecting to bike…")
        assertFalse(tracker.state.value.running)
        assertNull(tracker.state.value.message)
    }

    @Test fun offer_power_on_when_bike_off_and_not_live_on() {
        assertTrue(shouldOfferPowerOn("bike: off", bikeOn = false))
        assertFalse(shouldOfferPowerOn("bike: off", bikeOn = true))
        assertFalse(shouldOfferPowerOn("bike: nothing new", bikeOn = false))
    }
}
