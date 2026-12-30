package io.github.pr0zak.avinoxsync.integrations

import android.content.Context
import io.github.pr0zak.avinoxsync.Prefs
import io.github.pr0zak.avinoxsync.store.HealthPush

/**
 * Services a ride can be sent to after a sync. Each one gets the rides
 * stored on the phone; Syncer runs every configured one after the bike
 * download. The health server, Home Assistant and MQTT are built; the others are listed in Settings as
 * planned.
 */
object Integrations {
    data class Info(val id: String, val name: String, val about: String, val built: Boolean)

    val ALL = listOf(
        // A self-hosted health tracker that accepts POST /integrations/avinox/push.
        Info("health", "Health server", "Self-hosted health tracker; gets each ride with its track and heart rate.", built = true),
        Info("home_assistant", "Home Assistant", "Shows the bike and the last ride as sensors.", built = true),
        Info("mqtt", "MQTT", "Sends the bike's and the last ride's values to an MQTT server.", built = true),
        // TODO(integrations): Android Health Connect — write each ride as an ExerciseSession
        // with distance, heart rate and route (needs the Health Connect permissions).
        Info("health_connect", "Health Connect", "Android's shared health store, read by Google Fit and other apps.", built = false),
        // TODO(integrations): Strava — OAuth sign-in, upload each ride as a FIT or GPX file.
        Info("strava", "Strava", "Upload each ride as an activity.", built = false),
        // TODO(integrations): Intervals.icu — API key, upload each ride as a FIT file.
        Info("intervals", "Intervals.icu", "Upload each ride for training analysis.", built = false),
        // TODO(integrations): generic webhook — POST the health-server JSON to any address,
        // with an optional Bearer token; a Test button like the others.
        Info("webhook", "Webhook", "Send each ride as JSON to any address.", built = false),
    )

    /** Sends new rides to every configured integration; one line per problem, empty when all went well. */
    suspend fun runAll(context: Context): List<String> {
        val problems = mutableListOf<String>()
        if (HealthPush.configured(Prefs(context))) {
            HealthPush.run(context).error?.let { problems += "health server: $it" }
        }
        if (HomeAssistant.connected(context)) {
            HomeAssistant.run(context)?.let { problems += "Home Assistant: $it" }
        }
        if (Mqtt.configured(context)) {
            Mqtt.run(context)?.let { problems += "MQTT: $it" }
        }
        return problems
    }
}
