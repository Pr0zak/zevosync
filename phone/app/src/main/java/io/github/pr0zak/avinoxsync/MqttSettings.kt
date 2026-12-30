package io.github.pr0zak.avinoxsync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.pr0zak.avinoxsync.integrations.Mqtt
import io.github.pr0zak.avinoxsync.integrations.MqttClient
import kotlinx.coroutines.launch

/** Settings → Integrations → MQTT: the server, a sign-in when it has one, and the topic. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MqttSettings(prefs: Prefs) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val secrets = remember { SecretStore(context) }
    var on by remember { mutableStateOf(Mqtt.configured(context)) }
    var address by remember { mutableStateOf(prefs.mqttUrl) }
    var user by remember { mutableStateOf(prefs.mqttUser) }
    var password by remember { mutableStateOf("") }
    var hasPassword by remember { mutableStateOf(secrets.get(SecretStore.MQTT_PASSWORD) != null) }
    var topic by remember { mutableStateOf(prefs.mqttTopic) }
    var busy by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ConnectionTest.Outcome?>(null) }

    fun start(what: String, block: suspend () -> ConnectionTest.Outcome) {
        busy = what
        result = null
        scope.launch {
            try {
                result = block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("ZevoSync", "MQTT: ${e.javaClass.simpleName}")
                result = ConnectionTest.Outcome(false, "Failed (${e.javaClass.simpleName}).")
            } finally {
                busy = null
            }
        }
    }
    // The saved password belongs to the saved server and user, and goes nowhere else.
    fun savedApplies() = hasPassword && user.trim() == prefs.mqttUser && MqttClient.server(address)?.url == prefs.mqttUrl
    suspend fun send() = Mqtt.run(context).let { ConnectionTest.Outcome(it == null, it ?: "Sent.") }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Share, null, Modifier.size(20.dp), tint = Avx.c.accent)
        Spacer(Modifier.width(8.dp))
        Text("MQTT", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(if (on) "On" else "Off", style = MaterialTheme.typography.labelLarge, color = if (on) Avx.c.good else Avx.c.ink2)
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = address, onValueChange = { address = it; result = null },
        label = { Text("Server address") }, placeholder = { Text("192.168.1.10:1883") },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = user, onValueChange = { user = it; result = null },
        label = { Text("User name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = password, onValueChange = { password = it; result = null },
        label = { Text(if (savedApplies()) "Password (saved; type to replace)" else "Password (optional)") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = topic, onValueChange = { topic = it; result = null },
        label = { Text("Topic (${Mqtt.DEFAULT_TOPIC} if empty)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
    )
    Spacer(Modifier.height(10.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val idle = busy == null
        OutlinedButton(shape = AvxButtonShape, enabled = idle && address.isNotBlank(), onClick = {
            val server = MqttClient.server(address)
            val base = Mqtt.topic(topic)
            val name = user.trim()
            val keep = savedApplies() && password.isEmpty()
            when {
                server == null -> result = Mqtt.BAD_ADDRESS
                password.isNotEmpty() && name.isEmpty() -> result = Mqtt.NO_USER
                base == null -> result = ConnectionTest.Outcome(false, "The topic has characters that are not allowed.")
                else -> start("save") {
                    Mqtt.save(context, server.url, name, if (keep) null else password, base)
                    address = server.url; user = name; topic = base; password = ""
                    hasPassword = secrets.get(SecretStore.MQTT_PASSWORD) != null
                    on = true
                    send().let { if (it.ok) ConnectionTest.Outcome(true, "Saved and sent.") else ConnectionTest.Outcome(false, "Saved. ${it.message}") }
                }
            }
        }) { Text(if (busy == "save") "Sending…" else "Save and send") }
        TextButton(enabled = idle && address.isNotBlank(), onClick = {
            start("test") {
                val saved = if (password.isEmpty() && savedApplies()) secrets.get(SecretStore.MQTT_PASSWORD).orEmpty() else password
                Mqtt.test(address, user.trim(), saved)
            }
        }) { Text(if (busy == "test") "Testing…" else "Test") }
        if (on) TextButton(enabled = idle, onClick = {
            Mqtt.save(context, "", "", "", "")
            address = ""; user = ""; password = ""; topic = ""; hasPassword = false
            on = false
            result = ConnectionTest.Outcome(true, "Turned off. The MQTT server keeps the last values.")
        }) { Text("Turn off") }
    }
    result?.let { TestResult(it) }
        ?: prefs.mqttError.takeIf { on && it.isNotEmpty() }?.let { TestResult(ConnectionTest.Outcome(false, "Last sync: $it")) }
    Hint(
        if (on) "Sent after each sync, one topic per value." + (prefs.mqttSentAt.takeIf { it > 0 }?.let { " Last sent ${Units.dateTime(it)}." } ?: "")
        else "For FHEM, openHAB, Node-RED and others. An address with mqtts:// uses an encrypted connection.",
    )
}
