package io.github.pr0zak.avinoxsync

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

object Syncer {
    data class Result(
        val uploaded: Int,
        val skipped: Int,
        val failed: Int,
        val message: String,
        /** False when the sync could not run at all. */
        val ok: Boolean = true,
        /** True when skipped because another sync was already running. */
        val alreadyRunning: Boolean = false,
    )

    // One sync at a time: the worker and "Sync now" must not download from
    // the bike or store the same files at once.
    private val running = Mutex()

    /**
     * Downloads new rides from the bike over Bluetooth into the phone's
     * store, then sends them to the integrations that are set up. [manual] =
     * started by the user (Sync now).
     */
    suspend fun run(
        context: Context,
        manual: Boolean = false,
        onStatus: ((String) -> Unit)? = null,
    ): Result = withContext(Dispatchers.IO) {
        if (!running.tryLock()) return@withContext Result(0, 0, 0, "A sync is already running", alreadyRunning = true)
        // Held for the whole run, so two syncs never download or send the
        // same rides or overwrite each other's result.
        try { runLocked(context, manual, onStatus) } finally { running.unlock() }
    }

    private suspend fun runLocked(
        context: Context,
        manual: Boolean,
        onStatus: ((String) -> Unit)?,
    ): Result {
        val prefs = Prefs(context)
        prefs.syncing = true
        SyncState.start()
        SyncWidget.refresh(context)
        var resultMessage: String? = null
        try {
            val res = runSteps(context, prefs, manual) { status ->
                SyncState.progress(status)
                onStatus?.invoke(status)
            }
            resultMessage = res.message
            return res
        } finally {
            // Also when cancelled: the widget must not stay on "Syncing…".
            prefs.syncing = false
            SyncState.finish(resultMessage)
            SyncWidget.refresh(context)
        }
    }

    private suspend fun runSteps(
        context: Context,
        prefs: Prefs,
        manual: Boolean,
        onStatus: ((String) -> Unit)?,
    ): Result {
        // Rides summarized by an older parser are rebuilt from their files.
        try {
            io.github.pr0zak.avinoxsync.store.LocalStore(context).rebuildIfParserChanged()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("ZevoSync", "rebuild failed", e)
        }
        // Rides straight from the bike over Bluetooth, if it is on and in range.
        val bike = try {
            BikeSync.run(context, manual, onStatus)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("ZevoSync", "bike sync failed", e)
            null to (e.message ?: e.javaClass.simpleName)
        }
        val result = when {
            bike is BikeSync.SyncResult -> Result(bike.got, 0, bike.failed, bike.message)
            bike is Pair<*, *> -> Result(0, 0, 1, "bike: failed (${bike.second})", ok = false)
            !prefs.bikeDownloads -> Result(0, 0, 0, "bike: downloads off")
            else -> Result(0, 0, 0, "bike: not checked", ok = false)
        }
        // New rides to the integrations that are set up.
        try {
            io.github.pr0zak.avinoxsync.integrations.Integrations.runAll(context)
                .forEach { AppLog.w("ZevoSync", it) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("ZevoSync", "integrations failed: ${e.javaClass.simpleName}")
        }
        AppLog.i("ZevoSync", "sync result: ${result.message}")
        val time = Units.dateTime(System.currentTimeMillis())
        prefs.lastResult = "$time — ${result.message}"
        prefs.lastSyncAt = System.currentTimeMillis()
        // A new ride landed: say so, with its distance and battery, and open it on tap.
        if (result.uploaded > 0) runCatching { RideNotice.show(context, prefs, result.uploaded) }
        fetchLatest(context)?.let { prefs.latestJson = it }
        return result
    }

    /** Runs [block]; null on a storage or parse error, but a cancelled caller stays cancelled. */
    private suspend fun <T> local(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w("ZevoSync", "reading $what failed", e)
        null
    }

    /** The rides on this phone, newest first (at most [n]). Null on a storage error. */
    suspend fun fetchRides(context: Context, n: Int): List<org.json.JSONObject>? =
        local("rides") { io.github.pr0zak.avinoxsync.store.LocalApi(context).rides().take(n) }

    /** One ride with its samples and track. Null when missing or unreadable. */
    suspend fun fetchRide(context: Context, id: Int): org.json.JSONObject? =
        local("ride $id") { io.github.pr0zak.avinoxsync.store.LocalApi(context).ride(id.toLong()) }

    /** Heart-rate zone bounds (bpm where zones 2..5 start); empty if unknown. */
    suspend fun fetchHrBounds(context: Context): List<Int> =
        local("heart-rate zones") { io.github.pr0zak.avinoxsync.store.LocalApi(context).hrBounds(Prefs(context)) } ?: emptyList()

    /** Latest bike state, for display. Null when there are no rides. */
    suspend fun fetchLatest(context: Context): String? =
        local("latest") { io.github.pr0zak.avinoxsync.store.LocalApi(context).latest(Prefs(context))?.toString() }
}

/** The "ride synced" notification: the newest ride's distance and battery, tap opens it. */
object RideNotice {
    private const val CHANNEL = "rides"
    private const val ID = 3
    const val EXTRA_RIDE = "openRide"

    suspend fun show(context: android.content.Context, prefs: Prefs, count: Int) {
        val r = Syncer.fetchRides(context, 1)?.firstOrNull() ?: return
        val id = r.optInt("id", -1).takeIf { it > 0 } ?: return
        val miles = r.doubleOrNull("distance_km")?.let { Units.dist(it) }
        val b0 = r.optInt("battery_start", -1); val b1 = r.optInt("battery_end", -1)
        val title = if (count > 1) "$count rides synced" else "Ride synced"
        val text = buildString {
            if (miles != null) append("%.1f %s".format(miles, Units.distUnit))
            if (b0 >= 0 && b1 >= 0) append(if (miles != null) ", battery $b0% → $b1%" else "Battery $b0% → $b1%")
        }
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel(CHANNEL, "New rides", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = android.app.PendingIntent.getActivity(
            context, 5,
            android.content.Intent(context, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_RIDE, id),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val n = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo_a)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        androidx.core.app.NotificationManagerCompat.from(context).notify(ID, n)
    }
}
