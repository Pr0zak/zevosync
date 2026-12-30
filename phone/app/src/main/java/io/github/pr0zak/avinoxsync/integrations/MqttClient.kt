package io.github.pr0zak.avinoxsync.integrations

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * The part of MQTT 3.1.1 that sending values needs: sign in, publish, sign off. Every value is
 * sent with QoS 1, so the server has confirmed it, and is retained, so a program that connects
 * later gets it too. Plain Kotlin, so it runs in JVM unit tests.
 */
internal object MqttClient {
    /** Where the server is; [tls] for `mqtts://`. */
    data class Server(val host: String, val port: Int, val tls: Boolean) {
        val url get() = "${if (tls) "mqtts" else "mqtt"}://${if (':' in host) "[$host]" else host}:$port"
    }

    /** The server answered and refused; [message] is the sentence to show. */
    class Refused(message: String) : IOException(message)

    /** A typed address: a host with or without a port, `mqtt://` or `mqtts://`. Null when it is something else. */
    fun server(address: String): Server? {
        val a = address.trim()
        // The scheme first: cutting the slashes off "mqtts://" would leave a host called "mqtts:".
        val full = (if ("://" in a) a else "mqtt://$a").let { it.substringBefore("://") + "://" + it.substringAfter("://").trimEnd('/') }
        val u = runCatching { java.net.URI(full) }.getOrNull() ?: return null
        val tls = when (u.scheme?.lowercase()) { "mqtt", "tcp" -> false; "mqtts", "ssl" -> true; else -> return null }
        val host = u.host?.trim('[', ']')?.takeIf { it.isNotEmpty() } ?: return null
        if (u.userInfo != null || !u.path.isNullOrEmpty() || u.query != null || u.fragment != null) return null
        val port = if (u.port == -1) (if (tls) 8883 else 1883) else u.port
        return if (port in 1..65535) Server(host, port, tls) else null
    }

    /**
     * Signs in, sends [messages] (topic to value) and signs off. With no messages it only signs in.
     * It ends after [totalMs] whatever the server does: a sync waits for this, and a server that
     * answers slowly or with something else would otherwise hold up every later one.
     */
    fun publish(server: Server, clientId: String, user: String, password: String, messages: List<Pair<String, String>>, totalMs: Long) {
        val plain = Socket()
        val limit = java.util.Timer("mqtt-limit", true)
        // Closing the socket ends a read, a write or a handshake that is waiting.
        limit.schedule(object : java.util.TimerTask() { override fun run() { runCatching { plain.close() } } }, totalMs)
        try {
            exchange(connect(plain, server), clientId, user, password, messages)
        } finally {
            limit.cancel()
            runCatching { plain.close() }
        }
    }

    private fun exchange(socket: Socket, clientId: String, user: String, password: String, messages: List<Pair<String, String>>) {
        socket.use { s ->
            val out = s.getOutputStream()
            val input = BufferedInputStream(s.getInputStream())
            out.write(connectPacket(clientId, user, password))
            out.flush()
            val (type, body) = read(input, CONNACK)
            if (type != CONNACK || body.size != 2) throw Refused("The answer is not from an MQTT server.")
            when (val code = body[1].toInt() and 0xFF) {
                0 -> Unit
                4, 5 -> throw Refused("The MQTT server did not accept the user name or password.")
                else -> throw Refused("The MQTT server refused the connection (code $code).")
            }
            messages.forEachIndexed { i, (topic, value) ->
                out.write(publishPacket(i + 1, topic, value))
                out.flush()
                var got: Int
                do {
                    val (t, b) = read(input)
                    got = if (t == PUBACK && b.size >= 2) ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF) else -1
                } while (got != i + 1)
            }
            out.write(byteArrayOf(0xE0.toByte(), 0))
            out.flush()
        }
    }

    private fun connect(plain: Socket, server: Server): Socket {
        plain.connect(InetSocketAddress(server.host, server.port), CONNECT_MS)
        plain.soTimeout = READ_MS
        if (!server.tls) return plain
        val s = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, server.host, server.port, true) as SSLSocket
        try {
            // Checks that the certificate is for this host.
            s.sslParameters = s.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            s.startHandshake()
            return s
        } catch (e: Exception) {
            runCatching { s.close() }
            throw e
        }
    }

    private fun connectPacket(clientId: String, user: String, password: String): ByteArray {
        val b = ByteArrayOutputStream()
        text(b, "MQTT")
        b.write(4) // MQTT 3.1.1
        // A clean session. MQTT has no password without a user name.
        b.write(0x02 or (if (user.isNotEmpty()) 0x80 else 0) or (if (user.isNotEmpty() && password.isNotEmpty()) 0x40 else 0))
        b.write(0); b.write(KEEP_ALIVE_S)
        text(b, clientId)
        if (user.isNotEmpty()) {
            text(b, user)
            if (password.isNotEmpty()) text(b, password)
        }
        return packet(0x10, b.toByteArray())
    }

    private fun publishPacket(id: Int, topic: String, value: String): ByteArray {
        val b = ByteArrayOutputStream()
        text(b, topic)
        b.write(id shr 8); b.write(id and 0xFF)
        b.write(value.toByteArray())
        return packet(0x33, b.toByteArray()) // PUBLISH, QoS 1, retained
    }

    private fun text(out: ByteArrayOutputStream, s: String) {
        val b = s.toByteArray()
        require(b.size <= 0xFFFF)
        out.write(b.size shr 8); out.write(b.size and 0xFF); out.write(b)
    }

    private fun packet(first: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(first)
        var n = body.size
        do {
            out.write((n and 0x7F) or (if (n > 0x7F) 0x80 else 0))
            n = n ushr 7
        } while (n > 0)
        out.write(body)
        return out.toByteArray()
    }

    /**
     * The next packet's type and content. No answer this app waits for is long. With [only], any
     * other type is refused at once: its length would mean nothing when it is not MQTT.
     */
    private fun read(input: InputStream, only: Int? = null): Pair<Int, ByteArray> {
        fun byte() = input.read().also { if (it < 0) throw IOException("connection closed") }
        val type = byte() ushr 4
        if (only != null && type != only) throw Refused("The answer is not from an MQTT server.")
        var n = 0
        var shift = 0
        while (true) {
            val b = byte()
            n = n or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift > 21) throw Refused("The answer is not from an MQTT server.")
        }
        if (n > MAX_ANSWER) throw Refused("The answer is not from an MQTT server.")
        val body = ByteArray(n)
        for (i in 0 until n) body[i] = byte().toByte()
        return type to body
    }

    private const val CONNACK = 2
    private const val PUBACK = 4
    private const val CONNECT_MS = 8_000
    private const val READ_MS = 10_000
    private const val KEEP_ALIVE_S = 60
    private const val MAX_ANSWER = 1024
}
