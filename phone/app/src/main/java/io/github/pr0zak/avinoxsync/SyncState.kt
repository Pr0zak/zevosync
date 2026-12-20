package io.github.pr0zak.avinoxsync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Live sync state shared between SyncWorker, Syncer and the UI screens. */
data class SyncStatus(
    val running: Boolean = false,
    val message: String? = null,
    val lastResultMessage: String? = null,
    val completedCount: Long = 0L,
)

/**
 * Pure state machine for tracking whether a sync is queued or running, its live
 * progress text, and completed runs. Supports nested worker + Syncer scopes and
 * concurrent workers without dropping active progress.
 */
class SyncTracker {
    private val lock = Any()
    private var enqueued = false
    private var activeRuns = 0
    private var pendingResult: String? = null
    private var lastResult: String? = null
    private var completed = 0L

    private val _state = MutableStateFlow(SyncStatus())
    val state: StateFlow<SyncStatus> = _state.asStateFlow()

    /**
     * Marks a manual sync as queued before WorkManager starts it.
     * Returns true if newly queued, false if a sync is already queued or running.
     */
    fun enqueue(initialMessage: String = STARTING): Boolean = synchronized(lock) {
        if (enqueued || activeRuns > 0) return false
        enqueued = true
        pendingResult = null
        _state.value = SyncStatus(
            running = true,
            message = initialMessage,
            lastResultMessage = lastResult,
            completedCount = completed,
        )
        true
    }

    /** Reverts [enqueue] if WorkManager failed to accept the work. */
    fun cancelEnqueue() = synchronized(lock) {
        if (!enqueued) return
        enqueued = false
        if (activeRuns == 0) {
            _state.value = SyncStatus(
                running = false,
                message = null,
                lastResultMessage = lastResult,
                completedCount = completed,
            )
        }
    }

    /**
     * Marks the start of an executing sync scope (SyncWorker.doWork or Syncer.run).
     * Pass [fromEnqueue] = true for the manual worker triggered by [enqueue].
     */
    fun start(fromEnqueue: Boolean = false, initialMessage: String = STARTING) = synchronized(lock) {
        if (fromEnqueue) enqueued = false
        if (activeRuns == 0 && !enqueued) pendingResult = null
        activeRuns++
        val msg = _state.value.message?.takeIf { _state.value.running } ?: initialMessage
        _state.value = SyncStatus(
            running = true,
            message = msg,
            lastResultMessage = lastResult,
            completedCount = completed,
        )
    }

    /** Publishes the current progress text while a sync is queued or running. */
    fun progress(message: String) = synchronized(lock) {
        if (activeRuns == 0 && !enqueued) return
        _state.value = _state.value.copy(running = true, message = message)
    }

    /**
     * Marks the end of a sync scope. When the last active scope finishes and nothing
     * is enqueued, publishes idle state and increments [SyncStatus.completedCount] if
     * a sync result was recorded.
     */
    fun finish(resultMessage: String? = null) = synchronized(lock) {
        if (resultMessage != null) pendingResult = resultMessage
        if (activeRuns > 0) activeRuns--
        if (activeRuns == 0 && !enqueued) {
            val finished = pendingResult
            pendingResult = null
            if (finished != null) {
                lastResult = finished
                completed++
            }
            _state.value = SyncStatus(
                running = false,
                message = null,
                lastResultMessage = lastResult,
                completedCount = completed,
            )
        }
    }

    companion object {
        const val STARTING = "Starting sync…"
    }
}

/** Process-wide sync state observed by Home/Bike and Settings. */
object SyncState {
    private val tracker = SyncTracker()
    const val STARTING = SyncTracker.STARTING

    val state: StateFlow<SyncStatus> get() = tracker.state

    fun enqueue(initialMessage: String = STARTING): Boolean = tracker.enqueue(initialMessage)
    fun cancelEnqueue() = tracker.cancelEnqueue()
    fun start(fromEnqueue: Boolean = false, initialMessage: String = STARTING) = tracker.start(fromEnqueue, initialMessage)
    fun progress(message: String) = tracker.progress(message)
    fun finish(resultMessage: String? = null) = tracker.finish(resultMessage)
}
