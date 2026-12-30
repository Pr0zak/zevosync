package io.github.pr0zak.avinoxsync

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.Application

/** Starts the app log before anything else in the process runs, and records crashes in it. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Units.metric = Prefs(this).metric
        AssistModes.load(Prefs(this))
        ThemeMode.choice = Prefs(this).theme
        AppLog.init(this)
        SecretStore(this).dropGitHubSignIn()
        // One more than the formats: up to 0.26.0 a lost connection also counted as a failed ride.
        Prefs(this).retryRefusedRides(io.github.pr0zak.avinoxsync.ride.RideParser.FORMATS + 1)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { AppLog.crash(t.name, e) }
            previous?.uncaughtException(t, e)
        }
        runCatching { logPastExits() }
    }

    /** Crashes, freezes (ANR) and native crashes Android recorded since the last start. */
    private fun logPastExits() {
        val prefs = getSharedPreferences("avinox_sync", MODE_PRIVATE)
        val seen = prefs.getLong("exit_seen", 0L)
        val am = getSystemService(ActivityManager::class.java)
        val exits = am.getHistoricalProcessExitReasons(packageName, 0, 10).filter { it.timestamp > seen }
        for (x in exits.sortedBy { it.timestamp }) {
            val why = when (x.reason) {
                ApplicationExitInfo.REASON_CRASH -> "crash"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
                ApplicationExitInfo.REASON_ANR -> "not responding (ANR)"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
                else -> null
            } ?: continue
            AppLog.w("AvinoxExit", "earlier exit: $why, ${x.description.orEmpty().take(200)}")
        }
        exits.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("exit_seen", it).apply() }
    }
}
