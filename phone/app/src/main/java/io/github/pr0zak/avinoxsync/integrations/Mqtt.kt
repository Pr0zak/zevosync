package io.github.pr0zak.avinoxsync.integrations

import android.content.Context
import io.github.pr0zak.avinoxsync.ConnectionTest.Outcome
import io.github.pr0zak.avinoxsync.Prefs
import io.github.pr0zak.avinoxsync.SecretStore
import io.github.pr0zak.avinoxsync.store.LocalApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException

/**
 * Sends the bike's and the last ride's values to an MQTT server after each sync, for FHEM,
 * openHAB, Node-RED and the like. They are the values the Avinox plugin for Home Assistant gets
 * ([HomeAssistant.message], always metric), one topic each: `zevosync/status/battery_pct`.
 */
object Mqtt {
    const val DEFAULT_TOPIC = "zevosync"

    /** What a value is when the bike or the ride does not have it; an empty one would delete the topic. */
    internal const val UNKNOWN = "unknown"

    /** Topic to value for everything in [message]. The bike's serial number is not sent. */
    internal fun topics(base: String, message: JSONObject): List<Pair<String, String>> =
        listOf("status", "last_ride", "totals").flatMap { group ->
            val o = message.optJSONObject(group) ?: return@flatMap emptyList()
            o.keys().asSequence().filter { o.opt(it) !is JSONObject && o.opt(it) !is org.json.JSONArray }
                .map { "$base/$group/$it" to if (o.isNull(it)) UNKNOWN else number(o.get(it)) }.toList()
        }

    /** 21.0 as 21, so whole numbers look the same however they were stored. */
    private fun number(v: Any): String {
        val d = (v as? Number)?.toDouble() ?: return v.toString()
        return if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else v.toString()
    }

    /** A topic to send under: no wildcards, no empty first or last level. Null when it is not usable. */
    fun topic(typed: String): String? {
        val t = typed.trim { it == '/' || it.isWhitespace() }.ifEmpty { DEFAULT_TOPIC }
        return t.takeIf { it.length <= 200 && it.none { c -> c == '#' || c == '+' || c.isISOControl() } && !it.startsWith("$") }
    }

    // One run at a time: a sync and "Send now".
    private val lock = Mutex()

    /** Where to send and as whom. Read and changed as one, so a password only goes to its own server. */
    private class Setup(val url: String, val user: String, val password: String, val topic: String)

    private fun setup(context: Context): Setup = synchronized(this) {
        val prefs = Prefs(context)
        Setup(prefs.mqttUrl, prefs.mqttUser, SecretStore(context).get(SecretStore.MQTT_PASSWORD).orEmpty(), prefs.mqttTopic)
    }

    /** Saves where to send; [password] null keeps the saved one. */
    fun save(context: Context, url: String, user: String, password: String?, topic: String) = synchronized(this) {
        val prefs = Prefs(context)
        if (password != null) SecretStore(context).put(SecretStore.MQTT_PASSWORD, password.ifEmpty { null })
        prefs.mqttUrl = url; prefs.mqttUser = user; prefs.mqttTopic = topic
        prefs.mqttSentAt = 0; prefs.mqttError = ""
    }

    fun configured(context: Context) = Prefs(context).mqttUrl.isNotEmpty()

    /** Sends the values. Null when that worked, else what happened. */
    suspend fun run(context: Context): String? = withContext(Dispatchers.IO) {
        lock.withLock {
            val prefs = Prefs(context)
            val setup = setup(context)
            val server = MqttClient.server(setup.url) ?: return@withLock "Not set up."
            val message = HomeAssistant.message(
                LocalApi(context).latest(prefs), HomeAssistant.Reading.of(prefs.haReading),
                prefs.lastLiveBattery, prefs.lastLiveAt, LocalApi(context).totals(),
            )
            val error = send(server, setup.user, setup.password, topics(topic(setup.topic) ?: DEFAULT_TOPIC, message))
            // Not when it was turned off or changed meanwhile.
            synchronized(Mqtt) {
                if (prefs.mqttUrl == setup.url) {
                    if (error == null) prefs.mqttSentAt = System.currentTimeMillis()
                    prefs.mqttError = error.orEmpty()
                }
            }
            error
        }
    }

    /** Signs in with what is typed and sends nothing. */
    suspend fun test(address: String, user: String, password: String): Outcome = withContext(Dispatchers.IO) {
        val server = MqttClient.server(address) ?: return@withContext BAD_ADDRESS
        if (password.isNotEmpty() && user.isEmpty()) return@withContext NO_USER
        val error = send(server, user, password, emptyList())
        Outcome(error == null, error ?: "The MQTT server accepts the connection.")
    }

    internal val BAD_ADDRESS = Outcome(false, "This is not an MQTT server address.")
    internal val NO_USER = Outcome(false, "A password needs a user name.")

    internal fun send(server: MqttClient.Server, user: String, password: String, messages: List<Pair<String, String>>, totalMs: Long = 30_000): String? = try {
        // A new ID each time: a server drops the older of two connections with the same one.
        MqttClient.publish(server, "zevosync-" + java.util.UUID.randomUUID().toString().take(8), user, password, messages, totalMs)
        null
    } catch (e: MqttClient.Refused) {
        e.message
    } catch (e: javax.net.ssl.SSLException) {
        "No secure connection to the MQTT server."
    } catch (e: IOException) {
        "MQTT server unreachable."
    } catch (e: IllegalArgumentException) {
        BAD_ADDRESS.message
    }
}
