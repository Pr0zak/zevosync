package io.github.pr0zak.avinoxsync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo(SyncState.state.value.message ?: SyncState.STARTING)

    override suspend fun doWork(): Result {
        val manual = tags.contains(TAG_NOW)
        // The live ride view holds the bike's connection; the next scheduled sync gets the rides.
        if (!manual && LiveRide.active) return Result.success()
        SyncState.start(fromEnqueue = manual)
        try {
            var foregroundActive = false
            if (manual) {
                foregroundActive = try {
                    setForeground(foregroundInfo(SyncState.state.value.message ?: SyncState.STARTING))
                    true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Android 14+ refuses connectedDevice without BLUETOOTH_CONNECT, or when
                    // started from a restricted background state; sync still runs and reports why.
                    AppLog.w("ZevoSync", "sync foreground skipped: ${e.javaClass.simpleName}")
                    false
                }
            }
            var lastNotified = SyncState.state.value.message
            val res = Syncer.run(applicationContext, manual = manual) { status ->
                if (foregroundActive && status != lastNotified) {
                    lastNotified = status
                    runCatching {
                        applicationContext.getSystemService(NotificationManager::class.java)
                            .notify(NOTIFICATION_ID, notification(status))
                    }
                }
            }
            if (!res.alreadyRunning) {
                try {
                    Updater.dailyCheck(applicationContext)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                }
                try {
                    io.github.pr0zak.avinoxsync.store.Backup.daily(applicationContext)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w("ZevoSync", "backup failed", e)
                }
            }
            // Always succeed: a missed run (bike away, Bluetooth off) is
            // retried by the next periodic run anyway.
            return Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            // WorkManager cancelled the run: log why, so a stopped sync shows in the log.
            if (isStopped) AppLog.w("ZevoSync", "sync stopped by Android (stop reason ${stopReason})")
            throw e
        } finally {
            SyncState.finish()
        }
    }

    private fun foregroundInfo(text: String): ForegroundInfo =
        ForegroundInfo(NOTIFICATION_ID, notification(text), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)

    private fun notification(text: String): Notification {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Syncing", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            applicationContext,
            OPEN_REQUEST_CODE,
            Intent(applicationContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo_a)
            .setContentTitle("Syncing")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val NAME = "zevosync"
        private const val NOW = "zevosync-now"
        private const val TAG_NOW = "sync-now"
        private const val CHANNEL = "sync"
        private const val NOTIFICATION_ID = 10
        private const val OPEN_REQUEST_CODE = 10

        /** One manual sync right away (in-app Sync now and the widgets). Returns false if already running. */
        fun syncNow(context: Context): Boolean {
            if (!SyncState.enqueue()) return false
            // No network needed: rides come over Bluetooth; the health-server push skips itself offline.
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .addTag(TAG_NOW)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            try {
                WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
            } catch (e: Exception) {
                SyncState.cancelEnqueue()
                throw e
            }
            return true
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
