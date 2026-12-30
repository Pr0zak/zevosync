package io.github.pr0zak.avinoxsync

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Downloads rides straight from the bike over Bluetooth (BikeBle) and stores
 * the ones the phone does not have. Runs with every sync; does nothing when
 * it is switched off, Bluetooth is off, or the bike is off or out of range.
 * Rides already on the phone are not downloaded again.
 */
object BikeSync {
    private const val MAX_PER_RUN = 5          // background syncs
    private const val MAX_MANUAL = 100         // Sync now: everything new
    // A ride that fails this many runs in a row is left alone (e.g. one the
    // bike lists but no longer stores).
    internal const val GIVE_UP_AFTER = 3
    // Avinox Ride shares the Bluetooth link; stay away while it is in use.
    private const val AVINOX_QUIET_MS = 2 * 60_000L

    /** One line for the sync result, or null when the bike part did not run. */
    // One Bluetooth session at a time (worker, Sync now).
    private val lock = kotlinx.coroutines.sync.Mutex()

    /** The result of a run the user cancelled after [n] rides were saved. */
    fun canceled(context: Context, n: Int): SyncResult {
        val r = SyncResult(if (n == 0) "bike: canceled" else "bike: canceled, $n ${if (n == 1) "ride" else "rides"} downloaded", got = n)
        Prefs(context).run {
            lastBikeSyncAt = System.currentTimeMillis()
            lastBikeResult = r.message
        }
        return r
    }

    data class SyncResult(val message: String, val got: Int = 0, val failed: Int = 0)

    suspend fun run(context: Context, manual: Boolean = false, onStatus: ((String) -> Unit)? = null, onSaved: () -> Unit = {}): SyncResult? = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) return@withContext null
        try { runLocked(context, manual, onStatus, onSaved) } finally { lock.unlock() }
    }

    private suspend fun runLocked(context: Context, manual: Boolean, onStatus: ((String) -> Unit)?, onSaved: () -> Unit): SyncResult? {
        val prefs = Prefs(context)
        if (!prefs.bikeDownloads) return null
        if (!BikeBle.hasPermission(context)) {
            prefs.lastBikeSyncAt = System.currentTimeMillis()
            prefs.lastBikeResult = "Bluetooth permission needed"
            return SyncResult("bike: Bluetooth permission needed")
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            prefs.lastBikeSyncAt = System.currentTimeMillis()
            prefs.lastBikeResult = "Bluetooth is off"
            return SyncResult("bike: Bluetooth is off")
        }
        if (AvinoxActivity.hasUsageAccess(context) &&
            AvinoxActivity.lastSeenAfter(context, System.currentTimeMillis() - AVINOX_QUIET_MS) != null
        ) {
            prefs.lastBikeSyncAt = System.currentTimeMillis()
            prefs.lastBikeResult = "skipped, Avinox Ride in use"
            return SyncResult("bike: skipped, Avinox Ride in use")
        }
        // Rides already on the phone are not downloaded again.
        val store = io.github.pr0zak.avinoxsync.store.LocalStore(context)
        val have = store.rideIds()
        val skip = prefs.bikeGaveUp
        // Rides that could not be saved on the phone (storage full): not the
        // bike's fault, so they do not count towards giving up on a ride.
        val notSaved = HashSet<Long>()
        val r = BikeBle.fetchMissing(context, have, skip, if (manual) MAX_MANUAL else MAX_PER_RUN, onStatus) { d ->
            try {
                // A complete ride is saved and counted even when the sync is cancelled meanwhile.
                withContext(NonCancellable) {
                    store.ingest(d.data, "bike:${d.name}")
                    onSaved()
                }
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: io.github.pr0zak.avinoxsync.ride.RideParser.FormatException) {
                AppLog.w("ZevoSync", "bike ride ${d.ride} is not a ride file", e)
                false
            } catch (e: Exception) {
                AppLog.w("ZevoSync", "bike ride ${d.ride} not saved", e)
                notSaved += d.ride
                false
            }
        }
        // Feed live status seen during sync to the charging-complete detector.
        r.live?.let {
            it.modes?.let { m -> AssistModes.keep(Prefs(context), m) }
            ChargeNotice.onLive(context, it)
            io.github.pr0zak.avinoxsync.integrations.HomeAssistant.onLive(context, it)
        }
        // Gaps in the bike's ride range: never ask for them again.
        if (r.absent.isNotEmpty()) {
            prefs.bikeGaveUp = prefs.bikeGaveUp + r.absent
            prefs.clearBikeFailures(r.absent)
        }
        for (ride in r.failed) {
            if (ride in notSaved) continue
            if (prefs.bumpBikeFailure(ride) >= GIVE_UP_AFTER) prefs.bikeGaveUp = prefs.bikeGaveUp + ride
        }
        // Every outcome is shown (card + sync result), "bike is off" included.
        prefs.lastBikeSyncAt = System.currentTimeMillis()
        prefs.lastBikeResult = r.message
        return SyncResult(r.message, got = r.downloaded, failed = r.failed.size)
    }
}
