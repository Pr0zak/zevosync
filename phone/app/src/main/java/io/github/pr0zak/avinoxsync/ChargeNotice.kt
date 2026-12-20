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
 * Pure detector for when a bike charge session finishes.
 *
 * Fires once per charge session when either:
 * - the bike was charging and is now not charging while still plugged in, or
 * - the battery reaches the charge limit (or 100% when no limit is set).
 *
 * Resets when the bike is unplugged or starts charging again below the target.
 */
object ChargeDetector {
    data class Reading(
        val batteryPct: Int,
        val charging: Boolean,
        val plugged: Boolean,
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

        // Unplugged (and not actively charging): session is over, reset for the next one.
        if (!reading.plugged && !reading.charging) {
            return Outcome(
                state = State(wasCharging = false, lastBatteryPct = reading.batteryPct, notified = false),
                notify = false,
            )
        }

        // Already notified for this charge session: stay quiet unless charging starts again
        // below the target (e.g. battery dropped or the user raised the charge limit).
        if (prev.notified) {
            val restarted = reading.charging && !atTarget &&
                (!prev.wasCharging || reading.batteryPct <= target - 5)
            return if (restarted) {
                Outcome(
                    state = State(wasCharging = true, lastBatteryPct = reading.batteryPct, notified = false),
                    notify = false,
                )
            } else {
                Outcome(
                    state = State(wasCharging = reading.charging, lastBatteryPct = reading.batteryPct, notified = true),
                    notify = false,
                )
            }
        }

        // 1. Was charging and stopped while still plugged in.
        val stoppedCharging = prev.wasCharging && !reading.charging && reading.plugged
        // 2. Reached the charge limit (or 100% when no limit is known): either while
        //    charging, or plugged in after previously being below the target.
        val reachedTarget = atTarget && (
            reading.charging ||
                (reading.plugged && prev.lastBatteryPct != null && prev.lastBatteryPct < target)
            )

        val finished = stoppedCharging || reachedTarget
        return Outcome(
            state = State(
                wasCharging = reading.charging,
                lastBatteryPct = reading.batteryPct,
                notified = finished,
            ),
            notify = finished,
        )
    }
}

/** Posts "Bike charged" (or "Charging stopped" below the limit) once per charge session when enabled in settings. */
object ChargeNotice {
    private const val CHANNEL = "charging"
    private const val ID = 6

    fun onLive(context: Context, live: BikeBle.Live) {
        val reading = ChargeDetector.Reading(
            batteryPct = live.batteryPct,
            charging = live.charging,
            plugged = live.plugged,
            chargeLimit = live.chargeLimit,
        )
        val shouldNotify = synchronized(this) {
            val prefs = Prefs(context)
            val outcome = ChargeDetector.evaluate(prefs.chargeDetectorState, reading)
            prefs.chargeDetectorState = outcome.state
            outcome.notify && prefs.notifyCharged
        }
        if (shouldNotify) {
            // Below the limit the bike stopped on its own (or lost power): do not call that charged.
            val target = live.chargeLimit?.takeIf { it in 1..100 } ?: 100
            val full = live.batteryPct >= target
            runCatching { show(context, live.batteryPct, full) }
                .onFailure { AppLog.w("ZevoSync", "charge notification failed", it) }
        }
    }

    private fun show(context: Context, batteryPct: Int, full: Boolean) {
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
            .setContentTitle(if (full) "Bike charged" else "Charging stopped")
            .setContentText("Battery $batteryPct%")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(ID, n)
    }
}
