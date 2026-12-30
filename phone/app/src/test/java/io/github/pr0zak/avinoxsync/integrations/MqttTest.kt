package io.github.pr0zak.avinoxsync.integrations

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.ServerSocket
import kotlin.concurrent.thread

class MqttTest {
    @Test fun addresses() {
        fun s(a: String) = MqttClient.server(a)?.url
        assertEquals("mqtt://broker.lan:1883", s(" broker.lan "))
        assertEquals("mqtt://192.168.1.10:1884", s("192.168.1.10:1884"))
        assertEquals("mqtts://broker.lan:8883", s("mqtts://broker.lan/"))
        assertEquals("mqtt://[fe80::1]:1883", s("mqtt://[fe80::1]"))
        assertEquals(s("broker.lan"), s(s("broker.lan")!!))
        for (bad in listOf("", "http://broker.lan", "mqtt://user:pw@broker.lan", "a b", "broker.lan:99999", "mqtt://broker.lan/path", "mqtts://", "mqtt://", "ssl:///")) assertNull(bad, s(bad))
    }

    @Test fun topic_names() {
        assertEquals("zevosync", Mqtt.topic(" "))
        assertEquals("zevosync", Mqtt.topic("/  /"))
        assertEquals("bike/one", Mqtt.topic("/bike/one/"))
        for (bad in listOf("a/#", "a+b", "\$SYS/x", "a\nb")) assertNull(Mqtt.topic(bad))
    }

    @Test fun one_topic_per_value_without_the_serial() {
        val m = JSONObject("""{"format":1,"bike":{"serial":"SECRET"},"status":{"battery_pct":66,"charging":null,"odometer_km":1200.0},
            "last_ride":{"distance_km":21.08},"totals":{"rides":3}}""")
        val t = Mqtt.topics("bike", m).toMap()
        assertEquals(mapOf("bike/status/battery_pct" to "66", "bike/status/charging" to "unknown", "bike/status/odometer_km" to "1200",
            "bike/last_ride/distance_km" to "21.08", "bike/totals/rides" to "3"), t)
        assertFalse(t.toString().contains("SECRET"))
    }

    /** A server for one connection that answers the sign-in with [code]; returns what it was sent. */
    private fun serve(code: Int, user: String, password: String, messages: List<Pair<String, String>>): Triple<String?, List<String>, List<Pair<String, String>>> {
        val signIn = ArrayList<String>()
        val got = ArrayList<Pair<String, String>>()
        ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { ss ->
            val t = thread {
                runCatching { ss.accept().use { s ->
                    val i = DataInputStream(s.getInputStream()); val o = s.getOutputStream()
                    fun packet(): Pair<Int, DataInputStream> {
                        val type = i.readUnsignedByte()
                        var n = 0; var shift = 0
                        do { val b = i.readUnsignedByte(); n = n or ((b and 127) shl shift); shift += 7 } while (b and 128 != 0)
                        return type to DataInputStream(ByteArray(n).also { i.readFully(it) }.inputStream())
                    }
                    val (first, c) = packet()
                    assertEquals(0x10, first)
                    signIn += c.readUTF(); c.readByte()
                    val flags = c.readUnsignedByte(); c.readShort()
                    c.readUTF()
                    if (flags and 0x80 != 0) signIn += c.readUTF()
                    if (flags and 0x40 != 0) signIn += c.readUTF()
                    o.write(byteArrayOf(0x20, 2, 0, code.toByte()))
                    while (code == 0) {
                        val (type, p) = packet()
                        if (type == 0xE0) { signIn += "bye"; break }
                        assertEquals(0x33, type)
                        val topic = p.readUTF(); val id = p.readUnsignedShort()
                        got += topic to String(p.readBytes())
                        o.write(byteArrayOf(0x40, 2, (id shr 8).toByte(), id.toByte()))
                    }
                } }
            }
            val r = Mqtt.send(MqttClient.Server("127.0.0.1", ss.localPort, false), user, password, messages)
            t.join(5_000)
            return Triple(r, signIn, got)
        }
    }

    @Test fun signs_in_sends_and_signs_off() {
        // Long enough that the length takes two bytes.
        val messages = listOf("a/b" to "1", "a/c" to "x".repeat(300))
        val (error, signIn, got) = serve(0, "me", "secret", messages)
        assertNull(error)
        assertEquals(listOf("MQTT", "me", "secret", "bye"), signIn)
        assertEquals(messages, got)
        assertEquals(listOf("MQTT", "bye"), serve(0, "", "", emptyList()).second)
    }

    /** A sync waits for this, so a server that never confirms a value must not hold it. */
    @Test fun ends_when_the_server_never_confirms() {
        for (pause in listOf(5L, 150L)) ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { ss ->
            thread { runCatching { ss.accept().use { s ->
                s.getInputStream().read()
                val o = s.getOutputStream()
                o.write(byteArrayOf(0x20, 2, 0, 0))
                // Answers that are never the one waited for, quickly and one byte at a time.
                while (true) for (b in byteArrayOf(0x40, 2, 0x7F, 0x7F)) { o.write(b.toInt()); o.flush(); Thread.sleep(pause) }
            } } }
            val start = System.nanoTime()
            assertEquals("MQTT server unreachable.", Mqtt.send(MqttClient.Server("127.0.0.1", ss.localPort, false), "", "", listOf("a" to "1"), totalMs = 700))
            assertTrue((System.nanoTime() - start) / 1_000_000 < 5_000)
        }
    }

    @Test fun says_why_it_failed() {
        assertEquals("The MQTT server did not accept the user name or password.", serve(5, "me", "no", emptyList()).first)
        assertEquals("The MQTT server refused the connection (code 3).", serve(3, "", "", emptyList()).first)
        val port = ServerSocket(0).use { it.localPort }
        assertEquals("MQTT server unreachable.", Mqtt.send(MqttClient.Server("127.0.0.1", port, false), "", "", emptyList()))
        // Something else that answers, for example a web server.
        ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { ss ->
            thread { runCatching { ss.accept().use { it.getInputStream().read(); it.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()); it.getOutputStream().flush(); Thread.sleep(200) } } }
            assertTrue(Mqtt.send(MqttClient.Server("127.0.0.1", ss.localPort, false), "", "", emptyList())!!.startsWith("The answer is not"))
        }
    }
}
