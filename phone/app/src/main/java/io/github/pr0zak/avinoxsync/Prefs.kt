package io.github.pr0zak.avinoxsync

import android.content.Context

/** App settings, bike sync state and the last sync result. */
class Prefs(context: Context) {
    /** For reading app assets (the suspension catalog) where only Prefs is at hand. */
    val appContext: Context = context.applicationContext ?: context
    private val sp = context.getSharedPreferences("avinox_sync", Context.MODE_PRIVATE)

    /** Max heart rate for the zones, bpm; 0 = not set (the highest in the rides stands in). */
    var hrMax: Int
        get() = sp.getInt("hr_max", 0)
        set(v) = sp.edit().putInt("hr_max", v).apply()

    /** Settings → Diagnostics → Show debug data: the page is shown on the Bike tab. */
    var bikeData: Boolean
        get() = sp.getBoolean("bike_data", false)
        set(v) = sp.edit().putBoolean("bike_data", v).apply()

    /** The bike model the rider typed for the report. */
    var bikeDataModel: String
        get() = sp.getString("bike_data_model", "") ?: ""
        set(v) = sp.edit().putString("bike_data_model", v).apply()

    /** True once the app has asked for the notification permission (asked once only). */
    var askedNotifications: Boolean
        get() = sp.getBoolean("asked_notifications", false)
        set(v) = sp.edit().putBoolean("asked_notifications", v).apply()

    /** Health server address for ride pushes (the token is in SecretStore); empty = off. */
    var healthUrl: String
        // "myvitals_url" is the key before app 0.14.
        get() = sp.getString("health_url", null) ?: sp.getString("myvitals_url", "") ?: ""
        set(v) = sp.edit().putString("health_url", v.trim().trimEnd('/')).remove("myvitals_url").apply()


    /** "system", "light" or "dark". */
    var theme: String
        get() = sp.getString("theme", "system")?.takeIf { it in setOf("system", "light", "dark") } ?: "system"
        set(v) = sp.edit().putString("theme", v).apply()

    /** Metric units (km, km/h, m, °C) instead of US units. */
    var metric: Boolean
        get() = sp.getBoolean("metric", false)
        set(v) = sp.edit().putBoolean("metric", v).apply()

    /** The backup folder (a document-tree URI the user picked), "" = none. */
    var backupFolder: String
        get() = sp.getString("backup_folder", "") ?: ""
        set(v) = sp.edit().putString("backup_folder", v).apply()

    var lastBackupAt: Long
        get() = sp.getLong("last_backup_at", 0L)
        set(v) = sp.edit().putLong("last_backup_at", v).apply()

    var lastBackupResult: String
        get() = sp.getString("last_backup_result", "") ?: ""
        set(v) = sp.edit().putString("last_backup_result", v).apply()

    /** What the last backup held (rides and settings), to skip days with nothing new. */
    var backupFingerprint: String
        get() = sp.getString("backup_fingerprint", "") ?: ""
        set(v) = sp.edit().putString("backup_fingerprint", v).apply()

    /**
     * The bike's own live ride data setting (0 or 1) while the app has it switched on; null when
     * there is nothing to put back.
     */
    val liveDataOwnValue: Int?
        get() = if (sp.contains("live_data_own_value")) sp.getInt("live_data_own_value", 0) else null

    /** Written at once, not in the background: it has to be stored before the bike is changed. */
    fun storeLiveDataOwnValue(v: Int?): Boolean = sp.edit()
        .apply { if (v == null) remove("live_data_own_value") else putInt("live_data_own_value", v) }.commit()

    /** Download rides straight from the bike over Bluetooth during syncs (default on). */
    var bikeDownloads: Boolean
        get() = sp.getBoolean("bike_downloads", true)
        set(v) = sp.edit().putBoolean("bike_downloads", v).apply()

    /** Notify when the bike finishes charging (default on). */
    var notifyCharged: Boolean
        get() = sp.getBoolean("notify_charged", true)
        set(v) = sp.edit().putBoolean("notify_charged", v).apply()

    /** Charging detector state across process restarts (shared by the watcher and periodic sync). */
    var chargeDetectorState: ChargeDetector.State
        get() = ChargeDetector.State(
            wasCharging = sp.getBoolean("charge_was_charging", false),
            lastBatteryPct = sp.getInt("charge_last_battery", -1).takeIf { it >= 0 },
            notified = sp.getBoolean("charge_notified", false),
        )
        set(v) {
            sp.edit()
                .putBoolean("charge_was_charging", v.wasCharging)
                .putInt("charge_last_battery", v.lastBatteryPct ?: -1)
                .putBoolean("charge_notified", v.notified)
                .apply()
        }

    var lastBikeSyncAt: Long
        get() = sp.getLong("last_bike_sync_at", 0L)
        set(v) = sp.edit().putLong("last_bike_sync_at", v).apply()

    var lastBikeResult: String
        get() = sp.getString("last_bike_result", "") ?: ""
        set(v) = sp.edit().putString("last_bike_result", v).apply()

    /** Bike ride numbers that failed to download repeatedly; not retried. */
    var bikeGaveUp: Set<Long>
        get() = (sp.getStringSet("bike_gave_up", emptySet()) ?: emptySet()).mapNotNull { it.toLongOrNull() }.toSet()
        set(v) = sp.edit().putStringSet("bike_gave_up", v.map { it.toString() }.toSet()).apply()

    /** Counts a failed download of [ride]; returns the new count. */
    fun bumpBikeFailure(ride: Long): Int {
        val n = sp.getInt("$FAIL_KEY$ride", 0) + 1
        sp.edit().putInt("$FAIL_KEY$ride", n).apply()
        return n
    }

    /**
     * After an update that reads more kinds of ride file: rides given up on because their file
     * was refused are tried again. Rides the bike no longer stores stay given up.
     */
    fun retryRefusedRides(formats: Int) {
        if (sp.getInt("ride_formats", 1) >= formats) return
        val all = sp.all
        val again = refusedRides(all, BikeSync.GIVE_UP_AFTER)
        sp.edit().apply {
            if (again.isNotEmpty()) putStringSet("bike_gave_up", (bikeGaveUp - again).map { it.toString() }.toSet())
            all.keys.filter { it.startsWith(FAIL_KEY) }.forEach { remove(it) }
            putInt("ride_formats", formats)
        }.apply()
    }

    /** Forgets the failed downloads of [rides], which the bike no longer stores. */
    fun clearBikeFailures(rides: Collection<Long>) = sp.edit().apply { rides.forEach { remove("$FAIL_KEY$it") } }.apply()

    /** Last live battery reading from the bike over Bluetooth, and when (epoch ms, 0 = never). */
    var lastLiveBattery: Int
        get() = sp.getInt("last_live_battery", -1)
        set(v) = sp.edit().putInt("last_live_battery", v).apply()

    var lastLiveAt: Long
        get() = sp.getLong("last_live_at", 0L)
        set(v) = sp.edit().putLong("last_live_at", v).apply()

    /** The bike's last seen state (ON / OFF / AWAY), shown while checking. */
    var lastReach: String
        get() = sp.getString("last_reach", "") ?: ""
        set(v) = sp.edit().putString("last_reach", v).apply()

    var lastResult: String
        get() = sp.getString("last_result", "Not synced yet") ?: "Not synced yet"
        set(v) = sp.edit().putString("last_result", v).apply()

    /** The latest-state JSON (LocalApi.latest) from the last sync, for the widget. */
    var latestJson: String
        get() = sp.getString("latest_json", "") ?: ""
        set(v) = sp.edit().putString("latest_json", v).apply()

    /**
     * The suspension setup as last edited on this phone, in the JSON shape the
     * dashboard's /api/suspension serves.
     */
    var suspensionJson: String
        get() = sp.getString("suspension_json", "") ?: ""
        set(v) { sp.edit().putString("suspension_json", v).commit() } // commit: an edit must survive a kill

    /** The AI picked for Ask AI: an AskAi.Engine name, or empty for the default. */
    var aiEngine: String
        get() = sp.getString("ai_engine", "") ?: ""
        set(v) = sp.edit().putString("ai_engine", v).apply()

    /** Home Assistant's address; it is connected when SecretStore also has its webhook ID. */
    var haUrl: String
        get() = sp.getString("ha_url", "") ?: ""
        set(v) = sp.edit().putString("ha_url", v).apply()

    /** True when the values go to the Avinox plugin, false when through Mobile App. */
    var haPlugin: Boolean
        get() = sp.getBoolean("ha_plugin", false)
        set(v) = sp.edit().putBoolean("ha_plugin", v).apply()

    /** The sensors Home Assistant has from this phone (JSON: ID to definition). */
    var haSensors: String
        get() = sp.getString("ha_sensors", "{}") ?: "{}"
        set(v) = sp.edit().putString("ha_sensors", v).apply()

    /** The bike's last reading for Home Assistant (HomeAssistant.Reading as JSON). */
    var haReading: String
        get() = sp.getString("ha_reading", "") ?: ""
        set(v) = sp.edit().putString("ha_reading", v).apply()

    /** When values last reached Home Assistant (epoch ms), 0 = never. */
    var haSentAt: Long
        get() = sp.getLong("ha_sent_at", 0L)
        set(v) = sp.edit().putLong("ha_sent_at", v).apply()

    /** Why the last send to Home Assistant failed, or empty. */
    var haError: String
        get() = sp.getString("ha_error", "") ?: ""
        set(v) = sp.edit().putString("ha_error", v).apply()

    /** A random ID for this phone in Home Assistant, so connecting again does not add a second device. */
    val haDeviceId: String
        get() = sp.getString("ha_device_id", null)
            ?: java.util.UUID.randomUUID().toString().also { sp.edit().putString("ha_device_id", it).commit() }

    /** Names and colors of assist modes made in the Avinox app (AssistModes as JSON). */
    var assistModes: String
        get() = sp.getString("assist_modes", "{}") ?: "{}"
        set(v) = sp.edit().putString("assist_modes", v).apply()

    /** The MQTT server (`mqtt://host:port` or `mqtts://`), or empty when values are not sent to one. */
    var mqttUrl: String
        get() = sp.getString("mqtt_url", "") ?: ""
        set(v) = sp.edit().putString("mqtt_url", v).apply()

    var mqttUser: String
        get() = sp.getString("mqtt_user", "") ?: ""
        set(v) = sp.edit().putString("mqtt_user", v).apply()

    /** The first part of every topic; empty for the default. */
    var mqttTopic: String
        get() = sp.getString("mqtt_topic", "") ?: ""
        set(v) = sp.edit().putString("mqtt_topic", v).apply()

    /** When values last reached the MQTT server (epoch ms), 0 = never. */
    var mqttSentAt: Long
        get() = sp.getLong("mqtt_sent_at", 0L)
        set(v) = sp.edit().putLong("mqtt_sent_at", v).apply()

    /** Why the last send to the MQTT server failed, or empty. */
    var mqttError: String
        get() = sp.getString("mqtt_error", "") ?: ""
        set(v) = sp.edit().putString("mqtt_error", v).apply()

    /** When the last sync finished (epoch ms), 0 = never. */
    var lastSyncAt: Long
        get() = sp.getLong("last_sync_at", 0L)
        set(v) = sp.edit().putLong("last_sync_at", v).apply()

    /** True while a sync runs, so the widget can show it. */
    var syncing: Boolean
        get() = sp.getBoolean("syncing", false)
        set(v) = sp.edit().putBoolean("syncing", v).apply()

    /** Version being installed by the in-app updater; cleared once it runs. */
    var pendingUpdate: String
        get() = sp.getString("pending_update", "") ?: ""
        set(v) = sp.edit().putString("pending_update", v).apply()

    /** The last answer from GitHub's release list (or its error), and when, for the updater's cache. */
    var githubReleaseJson: String
        get() = sp.getString("github_release_json", "") ?: ""
        set(v) = sp.edit().putString("github_release_json", v).apply()

    var githubCheckedAt: Long
        get() = sp.getLong("github_checked_at", 0L)
        set(v) = sp.edit().putLong("github_checked_at", v).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("last_update_check", 0L)
        set(v) = sp.edit().putLong("last_update_check", v).apply()

    companion object {
        private const val FAIL_KEY = "bike_fail_"

        /** Rides whose download failed [giveUpAfter] times or more, from the stored settings [all]. */
        internal fun refusedRides(all: Map<String, *>, giveUpAfter: Int): Set<Long> =
            all.filter { (k, v) -> k.startsWith(FAIL_KEY) && (v as? Int ?: 0) >= giveUpAfter }
                .keys.mapNotNull { it.removePrefix(FAIL_KEY).toLongOrNull() }.toSet()

        /** Random ports come from here: above the well-known ones, below Linux's outgoing range (32768 up). */
        val RANDOM_PORTS = 10000..32767
    }
}
