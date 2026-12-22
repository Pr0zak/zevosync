package io.github.pr0zak.avinoxsync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Pure detector for when the bike reaches its charge limit (100% when no limit is known).
 *
 * Fires once per charge, either while the bike is still charging at the limit or on the
 * first reading after it stopped there. Charging that stops below the limit is not
 * reported: the bike does not say whether the charger was unplugged.
 */
object ChargeDetector {
    data class Reading(
        val batteryPct: Int,
        val charging: Boolean,
        val chargeLimit: Int? = null,
    )

    data class State(
        val wasCharging: Boolean = false,
        val lastBatteryPct: Int? = null,
        val notified: Boolean = false,
    )

    data class Outcome(
        val state: State,
        val notify: Boolean,
    )

    fun evaluate(prev: State, reading: Reading): Outcome {
        val target = reading.chargeLimit?.takeIf { it in 1..100 } ?: 100
        val atTarget = reading.batteryPct >= target
        // Charging below the limit is a new charge (or one continued to a raised limit).
        val alreadyNotified = prev.notified && !(reading.charging && !atTarget)
        val finished = !alreadyNotified && atTarget && (reading.charging || prev.wasCharging)
        return Outcome(
            state = State(
                wasCharging = reading.charging,
                lastBatteryPct = reading.batteryPct,
                notified = alreadyNotified || finished,
            ),
            notify = finished,
        )
    }
}

/** Posts "Bike charged" once per charge session when enabled in settings. */
object ChargeNotice {
    private const val CHANNEL = "charging"
    private const val ID = 6

    fun onLive(context: Context, live: BikeBle.Live) {
        val reading = ChargeDetector.Reading(
            batteryPct = live.batteryPct,
            charging = live.charging,
            chargeLimit = live.chargeLimit,
        )
        val shouldNotify = synchronized(this) {
            val prefs = Prefs(context)
            val outcome = ChargeDetector.evaluate(prefs.chargeDetectorState, reading)
            prefs.chargeDetectorState = outcome.state
            outcome.notify && prefs.notifyCharged
        }
        if (shouldNotify) {
            runCatching { show(context, live.batteryPct) }
                .onFailure { AppLog.w("ZevoSync", "charge notification failed", it) }
        }
    }

    private fun show(context: Context, batteryPct: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Charging", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 6,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo_a)
            .setContentTitle("Bike charged")
            .setContentText("Battery $batteryPct%")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(ID, n)
    }
}
