package io.github.pr0zak.avinoxsync

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Talks to the bike directly over Bluetooth LE, reusing the bond the phone
 * already has with it (bonds belong to the device, not to an app).
 *
 * The bike speaks DJI DUML frames over one write and one notify
 * characteristic of service FFF0 (docs/FINDINGS.md §1). It mostly reads. What it
 * changes on the bike: power, the max charge limit, and the live ride data
 * setting while [liveRide] runs.
 */
object BikeBle {
    private const val TAG = "AvinoxBle"
    private val sessionLock = Any()
    @Volatile
    private var activeSession: Session? = null
    private var sessionInUse: Session? = null
    // Set when the screen let go of the connection while a sync was using it:
    // the sync closes it when it is done.
    private var closeAfterUse = false
    // How many live watchers (the Bike and Home tabs) are running.
    private val watchers = java.util.concurrent.atomic.AtomicInteger(0)
    // One connection to the bike at a time: opening goes through this lock, so
    // the live watcher and a sync never each open their own. Two connections
    // at once slowed ride downloads to about a fifth (rider's log, 2026-12-19).
    private val openLock = kotlinx.coroutines.sync.Mutex()
    // The session the watcher is reading right now (one loop pass), so a sync
    // can wait for it to step off before it sends its own requests.
    private var watcherOn: Session? = null
    // Counts disconnect() calls: a watcher that finishes opening after one
    // closes its connection instead of keeping it.
    private var disconnectGen = 0L

    /** Like runCatching, but a cancelled coroutine stays cancelled. */
    private inline fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /**
     * Takes the shared connection for a sync or a command: shares the open one
     * or opens one and makes it the shared one, marked in use so the watcher
     * stays off it and disconnect() keeps it. Null when no connection could be
     * opened, or when another sync or command still holds it after [waitIfBusyMs].
     */
    private suspend fun takeSession(
        context: Context,
        bike: BluetoothDevice,
        waitIfBusyMs: Long = 0,
        onLinkLost: () -> Unit = {},
    ): Pair<Session, Boolean>? {
        // Another sync or command holds the connection: wait for it (a sync
        // waits for a power or charge-limit command), or give up.
        val deadline = System.currentTimeMillis() + waitIfBusyMs
        while (true) {
            openLock.lock()
            try {
                val busy = synchronized(sessionLock) { sessionInUse?.closed == false }
                if (!busy) return openOrShare(context, bike, onLinkLost)
            } finally {
                openLock.unlock()
            }
            if (System.currentTimeMillis() >= deadline) return null
            kotlinx.coroutines.delay(200)
        }
    }

    /** Under openLock, with nobody holding the connection: share the open one or open one. */
    private suspend fun openOrShare(context: Context, bike: BluetoothDevice, onLinkLost: () -> Unit): Pair<Session, Boolean>? {
        val existing = synchronized(sessionLock) {
            activeSession?.takeUnless { it.closed }?.also { sessionInUse = it; closeAfterUse = false }
        }
        if (existing != null) return existing to true
        // The session outlives this caller when the watcher keeps it, so it logs
        // to the app log only, not to the caller's own list.
        val fresh = Session(context, bike) { AppLog.i(TAG, it) }
        val opened = try {
            withTimeoutOrNull(25_000) { fresh.open(); true } ?: false
        } catch (e: kotlinx.coroutines.CancellationException) {
            fresh.close()
            throw e
        } catch (e: ConnectionLost) {
            onLinkLost()
            false
        } catch (e: Exception) {
            false
        }
        if (!opened) {
            fresh.close()
            return null
        }
        // The link can drop between open() and here: never share a dead session.
        val live = synchronized(sessionLock) {
            if (fresh.closed) false else { activeSession = fresh; sessionInUse = fresh; closeAfterUse = false; true }
        }
        if (!live) {
            onLinkLost()
            fresh.close()
            return null
        }
        return fresh to false
    }

    /** Waits (up to 10 s) until the watcher has finished its pass over [s]. */
    private suspend fun waitForWatcher(s: Session) {
        withTimeoutOrNull(10_000) {
            while (synchronized(sessionLock) { watcherOn === s }) kotlinx.coroutines.delay(50)
        }
    }

    /** Gives back a session from [takeSession]: kept for a running watcher, closed otherwise. */
    private fun releaseSession(s: Session) {
        val toClose = synchronized(sessionLock) {
            val mine = sessionInUse === s || activeSession === s
            if (sessionInUse === s) sessionInUse = null
            val keep = activeSession === s && !closeAfterUse && watchers.get() > 0 && !s.closed
            if (mine) closeAfterUse = false
            if (!keep && activeSession === s) activeSession = null
            if (keep) null else s
        }
        toClose?.close()
    }

    // A limit the bike just confirmed: the live loop takes it straight away
    // instead of reporting its cached value until the next 5-minute read.
    @Volatile private var confirmedLimit: Int? = null

    // Both change slowly: the last ones read are shown with the first status push of a
    // new connection, until they have been read again.
    /** The address of the bike that [knownLimit] and [knownOdometer] belong to. */
    @Volatile private var knownFor: String? = null
    @Volatile private var knownLimit: Int? = null
    @Volatile private var knownOdometer: Long? = null

    fun disconnect() {
        val toClose = synchronized(sessionLock) {
            disconnectGen++
            val s = activeSession
            if (s != null && s === sessionInUse) {
                // A sync is downloading over it: keep it (so nothing opens a
                // second connection meanwhile); the sync closes it when done.
                closeAfterUse = true
                null
            } else {
                activeSession = null
                s
            }
        }
        toClose?.close()
    }
    private val SERVICE = uuid16(0xFFF0)
    // Write FFF5 (handle 0x0010, write / write-no-response), notify FFF4
    // (0x0012) — as the Avinox Ride app uses them. FFF3 is another notify.
    private val CHAR_WRITE = uuid16(0xFFF5)
    private val CHAR_NOTIFY = uuid16(0xFFF4)
    private val CCCD = uuid16(0x2902)

    // DUML addresses as used by the Avinox Ride app: phone 0x02, drive unit 0x05.
    private const val ME = 0x02
    private const val BIKE = 0x05
    private const val REQUEST = 0x40   // cmd_type: request, reply wanted
    private const val MTU = 247

    private fun uuid16(v: Int): UUID = UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(v))

    data class Frame(val src: Int, val dst: Int, val seq: Int, val type: Int, val set: Int, val id: Int, val payload: ByteArray)

    data class Probe(val ok: Boolean, val log: List<String>)

    // ---------- DUML ----------
    private val T8 = table(0x8C)
    private val T16 = table(0x8408)

    private fun table(poly: Int) = IntArray(256) { i ->
        var c = i
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor poly else c ushr 1 }
        c
    }

    fun crc8(b: ByteArray, n: Int, init: Int = 0x77): Int {
        var c = init
        for (i in 0 until n) c = T8[(c xor b[i].toInt()) and 0xFF]
        return c
    }

    fun crc16(b: ByteArray, n: Int, init: Int = 0x3692): Int {
        var c = init
        for (i in 0 until n) c = (c ushr 8) xor T16[(c xor b[i].toInt()) and 0xFF]
        return c and 0xFFFF
    }

    fun encode(seq: Int, set: Int, id: Int, payload: ByteArray, dst: Int = BIKE, type: Int = REQUEST): ByteArray {
        val len = 13 + payload.size
        val f = ByteArray(len)
        f[0] = 0x55
        f[1] = (len and 0xFF).toByte()
        f[2] = ((len shr 8) or 0x04).toByte()
        f[3] = crc8(f, 3).toByte()
        f[4] = ME.toByte(); f[5] = dst.toByte()
        f[6] = (seq and 0xFF).toByte(); f[7] = (seq shr 8 and 0xFF).toByte()
        f[8] = type.toByte(); f[9] = set.toByte(); f[10] = id.toByte()
        payload.copyInto(f, 11)
        val c = crc16(f, len - 2)
        f[len - 2] = (c and 0xFF).toByte(); f[len - 1] = (c shr 8).toByte()
        return f
    }

    /** Splits a notification byte stream into CRC-valid frames; keeps the tail in [buf]. */
    fun decode(buf: java.io.ByteArrayOutputStream, chunk: ByteArray): List<Frame> {
        buf.write(chunk)
        val b = buf.toByteArray()
        val out = mutableListOf<Frame>()
        var i = 0
        while (i + 13 <= b.size) {
            if (b[i] != 0x55.toByte()) { i++; continue }
            val len = (b[i + 1].toInt() and 0xFF) or ((b[i + 2].toInt() and 0x03) shl 8)
            if (len < 13 || crc8(b.copyOfRange(i, i + 3), 3) != (b[i + 3].toInt() and 0xFF)) { i++; continue }
            if (i + len > b.size) break
            val f = b.copyOfRange(i, i + len)
            if (crc16(f, len - 2) == ((f[len - 2].toInt() and 0xFF) or ((f[len - 1].toInt() and 0xFF) shl 8))) {
                out += Frame(
                    f[4].toInt() and 0xFF, f[5].toInt() and 0xFF,
                    (f[6].toInt() and 0xFF) or ((f[7].toInt() and 0xFF) shl 8),
                    f[8].toInt() and 0xFF, f[9].toInt() and 0xFF, f[10].toInt() and 0xFF,
                    f.copyOfRange(11, len - 2),
                )
                i += len
            } else {
                i++
            }
        }
        buf.reset()
        buf.write(b, i, b.size - i)
        return out
    }

    private fun u32(p: ByteArray, o: Int): Long =
        (p[o].toLong() and 0xFF) or ((p[o + 1].toLong() and 0xFF) shl 8) or
            ((p[o + 2].toLong() and 0xFF) shl 16) or ((p[o + 3].toLong() and 0xFF) shl 24)

    private fun le32(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())

    fun hex(b: ByteArray, max: Int = 64) =
        b.take(max).joinToString("") { "%02x".format(it) } + if (b.size > max) "…" else ""

    // ---------- GATT session ----------
    @SuppressLint("MissingPermission")
    private class Session(private val context: Context, private val device: BluetoothDevice, private val say: (String) -> Unit) {
        private var gatt: BluetoothGatt? = null
        private var connected = CompletableDeferred<Boolean>()
        private var discovered = CompletableDeferred<Boolean>()
        private var mtuDone = CompletableDeferred<Int>()
        private var descDone = CompletableDeferred<Boolean>()
        private val frames = Channel<Frame>(Channel.UNLIMITED)
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        // isClosedForSend: true the moment the link drops, even while frames are still buffered.
        val closed get() = frames.isClosedForSend
        private val stream = java.io.ByteArrayOutputStream()
        private var writeChar: BluetoothGattCharacteristic? = null
        var seq = (System.currentTimeMillis() and 0x7FFF).toInt()
        var sawBike = false
        private val linked = java.util.concurrent.atomic.AtomicBoolean(false)
        @Volatile private var closing = false
        @Volatile var lastLive: Live? = null
        @Volatile var chargeW: Int? = null

        private val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) { linked.set(true); connected.complete(true) }
                else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    // Only a drop we did not ask for (no close()) is logged.
                    if (linked.getAndSet(false) && !closing) say("Connection lost (status $status).")
                    connected.complete(false); discovered.complete(false); mtuDone.complete(-1); descDone.complete(false)
                    frames.close()
                    synchronized(sessionLock) {
                        if (activeSession === this@Session) activeSession = null
                    }
                }
            }
            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { mtuDone.complete(mtu) }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { discovered.complete(status == BluetoothGatt.GATT_SUCCESS) }
            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
                descDone.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
            override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
                onValue(value)
            }
            @Deprecated("Android 12 and older")
            override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT < 33) @Suppress("DEPRECATION") onValue(ch.value ?: return)
            }
        }

        private fun onValue(v: ByteArray) {
            synchronized(stream) { decode(stream, v) }.forEach {
                if (it.src == BIKE) sawBike = true
                if (it.src == BIKE && it.set == 0x57 && it.id == 0x09) {
                    parseLive(it.payload)?.let { live ->
                        lastLive = live
                        val prefs = Prefs(context)
                        prefs.lastLiveBattery = live.batteryPct
                        prefs.lastLiveAt = live.at
                    }
                }
                if (it.src == BIKE && it.set == 0x57 && it.id == 0x0b) chargeW = parseChargeW(it.payload)
                Unknowns.onFrame(it)
                frames.trySend(it)
            }
        }

        suspend fun open() {
            say("Connecting to the bike…")
            gatt = device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
            if (withTimeoutOrNull(15_000) { connected.await() } != true) error("Bike not nearby.")
            say("Connected.")
            gatt!!.requestMtu(MTU)
            val mtu = withTimeoutOrNull(5_000) { mtuDone.await() }
            say("MTU ${mtu ?: "unchanged"}.")
            if (closed) throw ConnectionLost()
            if (!gatt!!.discoverServices() || withTimeoutOrNull(15_000) { discovered.await() } != true) {
                if (closed) throw ConnectionLost()
                error("Service discovery failed")
            }
            val svc = gatt!!.getService(SERVICE) ?: error("Bike service FFF0 not found. Services: " +
                gatt!!.services.joinToString { it.uuid.toString().substring(4, 8) })
            say("Service FFF0: " + svc.characteristics.joinToString {
                "${it.uuid.toString().substring(4, 8)}#${it.instanceId}(p=${it.properties})"
            })
            val notify = svc.getCharacteristic(CHAR_NOTIFY) ?: error("Characteristic FFF4 not found")
            writeChar = svc.getCharacteristic(CHAR_WRITE) ?: error("Characteristic FFF5 not found")
            gatt!!.setCharacteristicNotification(notify, true)
            val d = notify.getDescriptor(CCCD) ?: error("FFF4 has no CCCD")
            val enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) gatt!!.writeDescriptor(d, enable)
            else @Suppress("DEPRECATION") run { d.value = enable; gatt!!.writeDescriptor(d) }
            if (withTimeoutOrNull(4_000) { descDone.await() } != true) {
                if (closed) throw ConnectionLost()
                say("CCCD write unconfirmed; retrying…")
                descDone = CompletableDeferred()
                if (Build.VERSION.SDK_INT >= 33) gatt!!.writeDescriptor(d, enable)
                else @Suppress("DEPRECATION") run { d.value = enable; gatt!!.writeDescriptor(d) }
                val ok = withTimeoutOrNull(4_000) { descDone.await() } == true
                if (closed) throw ConnectionLost()
                say(if (ok) "Notifications on." else "Notifications on (not confirmed).")
            } else say("Notifications on.")
            if (closed) throw ConnectionLost()
        }

        /** Writes one frame without waiting for anything (acks during a download). */
        fun send(frame: ByteArray): Boolean {
            val ch = writeChar!!
            return if (Build.VERSION.SDK_INT >= 33) {
                gatt!!.writeCharacteristic(ch, frame, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothGatt.GATT_SUCCESS
            } else @Suppress("DEPRECATION") run {
                ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE; ch.value = frame; gatt!!.writeCharacteristic(ch)
            }
        }

        /** Next frame from the bike, or null after [ms] of silence. */
        suspend fun next(ms: Long): Frame? = withTimeoutOrNull(ms) { frames.receiveCatching().getOrNull() }

        /**
         * Like [next], for the short waits of a download: a frame that arrives just as the time
         * runs out stays in the queue, where [next] could drop it.
         */
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        suspend fun nextOrWait(ms: Long): Frame? = select {
            frames.onReceiveCatching { it.getOrNull() ?: throw ConnectionLost() }
            onTimeout(ms) { null }
        }

        /** Asks Android for the fast connection during a download, and for the usual one after it. */
        fun fast(on: Boolean) {
            runCatching {
                gatt?.requestConnectionPriority(
                    if (on) BluetoothGatt.CONNECTION_PRIORITY_HIGH else BluetoothGatt.CONNECTION_PRIORITY_BALANCED,
                )
            }
        }

        /** Sends one request and waits for the bike's reply to it. */
        suspend fun request(set: Int, id: Int, payload: ByteArray, timeoutMs: Long = 3_000, dst: Int = BIKE, attempts: Int = 3): Frame {
            repeat(attempts) { attempt ->
                if (closed) throw ConnectionLost()
                val s = (seq++) and 0xFFFF
                val f = encode(s, set, id, payload, dst = dst)
                Log.i(TAG, "→ %02x/%02x seq=%d %s".format(set, id, s, hex(payload)))
                val ch = writeChar!!
                val wrote = if (Build.VERSION.SDK_INT >= 33) {
                    gatt!!.writeCharacteristic(ch, f, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothGatt.GATT_SUCCESS
                } else @Suppress("DEPRECATION") run {
                    ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE; ch.value = f; gatt!!.writeCharacteristic(ch)
                }
                if (!wrote) {
                    if (closed) throw ConnectionLost()
                    say("Write failed (attempt ${attempt + 1} of $attempts).")
                }
                val reply = withTimeoutOrNull(timeoutMs) {
                    while (true) {
                        val r = frames.receiveCatching().getOrNull() ?: throw ConnectionLost()
                        if (r.src == dst && r.dst == ME && r.set == set && r.id == id && r.seq == s) return@withTimeoutOrNull r
                    }
                    @Suppress("UNREACHABLE_CODE") null
                }
                if (reply != null) {
                    Log.i(TAG, "← %02x/%02x seq=%d %s".format(set, id, s, hex(reply.payload)))
                    return reply
                }
            }
            error("No reply to %02x/%02x".format(set, id))
        }

        fun drain() {
            while (frames.tryReceive().isSuccess) {}
        }

        fun close() {
            closing = true
            val g = gatt ?: return
            gatt = null
            synchronized(sessionLock) {
                if (activeSession === this) activeSession = null
            }
            runCatching { g.disconnect() }
            runCatching { g.close() }
            frames.close()
        }
    }

    /** The bonded bike: the bonded device whose name starts with "AVINOX". */
    @SuppressLint("MissingPermission")
    /**
     * Bluetooth access: BLUETOOTH_CONNECT on Android 12 and later. Android 11 has no such
     * permission (checking it always says denied); there the install-time BLUETOOTH
     * permission in the manifest covers connecting to a bonded device.
     */
    fun hasPermission(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun bondedBike(context: Context): BluetoothDevice? {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        return adapter.bondedDevices.firstOrNull { (it.name ?: "").uppercase().startsWith("AVINOX") }
    }

    data class Download(val ride: Long, val name: String, val data: ByteArray, val md5Ok: Boolean, val ms: Long)

    // File transfer (DUML 00/2a), as the Avinox Ride app does it:
    //   57/14 [01 <u32 ride>]           select the ride        -> [00]
    //   00/2a [08 07 "/sdcard" 09 01 n] open the transfer      -> [00]
    //   bike 00/2a type 0x20 [01 <u32 size> <u8 len> <name> 01 01 01]  header,
    //        acked with type 0xC0 (same seq) [00 00 01 10 00 01 01]
    //   bike 00/2a type 0x20 [04 <u32 index> <256 bytes>]  chunks; the phone
    //        acks progress (see AckPacer): type 0xC0 seq 0 [00 <u32 index>]
    //   bike 00/2a type 0x20 [03 <16-byte MD5 of the file>], acked [00]
    private class WrongFile(msg: String) : Exception(msg)

    /** The Bluetooth link dropped: nothing more can be sent on this session. */
    private class ConnectionLost : Exception("Connection lost")

    /** Start/end (unix s) of a stored ride, or null when the bike has no such ride. */
    private suspend fun summary(s: Session, ride: Long): Pair<Long, Long>? {
        val p = s.request(0x57, 0x14, byteArrayOf(0x00) + le32(ride)).payload
        if (p.size < 9 || p[0].toInt() != 0) return null
        val start = u32(p, 1)
        val end = u32(p, 5)
        return if (start == 0L || end < start) null else start to end
    }

    // A whole ride: at the slowest seen, about 3.5 KB/s, a 660 KB ride takes over
    // 3 minutes. A stall is caught sooner by the quiet check in download().
    private const val DOWNLOAD_LIMIT_MS = 20 * 60_000L

    // Avinox Ride confirms about every 100 ms. More often is faster: the bike waits for it.
    private const val ACK_EVERY_MS = 30L
    // A download fails after this long without anything from the bike, or this long without a
    // block of the ride while its other messages still come in.
    private const val QUIET_MS = 6_000L
    private const val NO_BLOCK_MS = 15_000L

    private const val PUSH = 0x20
    private const val ACK = 0xC0
    private val SDCARD = byteArrayOf(0x08, 0x07) + "/sdcard".toByteArray() + byteArrayOf(0x09, 0x01)

    private suspend fun download(
        s: Session,
        ride: Long,
        say: (String) -> Unit,
        onProgress: ((Int) -> Unit)? = null,
    ): Download {
        val t0 = System.currentTimeMillis()
        val sel = s.request(0x57, 0x14, byteArrayOf(0x01) + le32(ride)).payload
        if (sel.isEmpty() || sel[0].toInt() != 0) error("Bike refused to select ride $ride: ${hex(sel, 1)}")
        val open = s.request(0x00, 0x2a, SDCARD + byteArrayOf((1 + (Math.random() * 250).toInt()).toByte())).payload
        if (open.isEmpty() || open[0].toInt() != 0) error("Bike refused to open ride $ride: ${hex(open, 1)}")

        val want = "ride_rec_$ride.proto"
        var size = -1
        var name = ""
        val chunks = HashMap<Long, ByteArray>()
        var contiguous = -1L          // highest index with every chunk up to it present
        var md5: ByteArray? = null
        val acks = AckPacer(ACK_EVERY_MS)
        var heardAt = SystemClock.elapsedRealtime()
        var fileAt = heardAt
        var lastProg = 0L
        var logged = 0
        fun ackIfDue() {
            val now = SystemClock.elapsedRealtime()
            if (!acks.due(now, contiguous)) return
            if (s.send(encode(0, 0x00, 0x2a, byteArrayOf(0) + le32(contiguous), type = ACK))) acks.sent(now, contiguous)
            else acks.notSent(now)
        }
        while (md5 == null) {
            val at = SystemClock.elapsedRealtime()
            val left = minOf(QUIET_MS - (at - heardAt), NO_BLOCK_MS - (at - fileAt))
            if (left <= 0) error("Bike went quiet during ride $ride (${chunks.size} chunks)")
            val f = s.nextOrWait(minOf(left, acks.waitMs(at, contiguous) ?: left))
            if (f == null) {
                ackIfDue()
                continue
            }
            heardAt = SystemClock.elapsedRealtime()
            if (f.src != BIKE || f.set != 0x00 || f.id != 0x2a || f.type != PUSH || f.payload.isEmpty()) continue
            fileAt = heardAt
            val p = f.payload
            when (p[0].toInt()) {
                0x01 -> {
                    if (p.size < 7) continue
                    val n = p[5].toInt() and 0xFF
                    if (p.size < 6 + n) continue
                    val got = String(p, 6, n, Charsets.US_ASCII)
                    if (got != want) throw WrongFile("The bike offered a different file than $want ($n characters)")
                    size = u32(p, 1).toInt()
                    name = got
                    s.send(encode(f.seq, 0x00, 0x2a, byteArrayOf(0, 0, 1, 0x10, 0, 1, 1), type = ACK))
                    say("Ride $ride: ${"%,d".format(size)} bytes…")
                }
                0x04 -> {
                    if (size < 0 || p.size < 5) continue
                    chunks[u32(p, 1)] = p.copyOfRange(5, p.size)
                    acks.onBlock()
                    while (chunks.containsKey(contiguous + 1)) contiguous++
                    // Log every quarter, so a failure shows how far it got and how fast.
                    val total = (size + 255) / 256
                    val quarter = if (total > 0) ((contiguous + 1) * 4 / total).toInt() else 0
                    if (quarter in 1..3 && quarter > logged) {
                        logged = quarter
                        say("ride $ride: ${contiguous + 1} of $total chunks in ${(System.currentTimeMillis() - t0) / 1000} s")
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastProg >= 300 && size > 0 && contiguous >= 0) {
                        val chunkSize = (p.size - 5).coerceAtLeast(1)
                        val pct = (((contiguous + 1) * chunkSize * 100L) / size).toInt().coerceIn(0, 99)
                        onProgress?.invoke(pct)
                        lastProg = now
                    }
                }
                0x03 -> {
                    if (p.size >= 17) md5 = p.copyOfRange(1, 17)
                    s.send(encode(f.seq, 0x00, 0x2a, byteArrayOf(0), type = ACK))
                }
            }
            if (md5 == null) ackIfDue()
        }
        if (size < 0) error("No file header for ride $ride")
        val out = java.io.ByteArrayOutputStream(size)
        var i = 0L
        while (out.size() < size) {
            val c = chunks[i++] ?: error("Ride $ride: chunk ${i - 1} missing")
            out.write(c)
        }
        val data = out.toByteArray().copyOf(size)
        val ok = java.security.MessageDigest.getInstance("MD5").digest(data).contentEquals(md5)
        val ms = System.currentTimeMillis() - t0
        say("ride $ride: ${"%,d".format(size)} bytes in ${ms / 1000} s (${"%.1f".format(size / ms.coerceAtLeast(1).toDouble())} KB/s)")
        return Download(ride, name, data, ok, ms)
    }

    data class FetchResult(
        val reached: Boolean,
        val downloaded: Int,
        val failed: List<Long>,
        val message: String,
        /** Rides inside the bike's range that it does not store (gaps). */
        val absent: List<Long> = emptyList(),
        /** Live status reading seen during the sync, when the bike was on. */
        val live: Live? = null,
    )

    /**
     * Stage 3: downloads up to [max] rides the bike has that are not in
     * [have] (newest first, skipping [skip]), handing each MD5-checked file
     * to [onRide], which returns whether it was stored. Fails fast when the
     * bike is off or out of range.
     */
    suspend fun fetchMissing(
        context: Context,
        have: Set<Long>,
        skip: Set<Long>,
        max: Int,
        onStatus: ((String) -> Unit)? = null,
        onRide: suspend (Download) -> Boolean,
    ): FetchResult {
        // The link sometimes drops a few seconds after connecting (rider's log,
        // 2026-12-20: 7 of about 35 syncs); a second connection usually works.
        val first = fetchOnce(context, have, skip, max, onStatus, onRide)
        if (first.message != LINK_LOST) return first
        AppLog.i(TAG, "Connecting again…")
        kotlinx.coroutines.delay(2_000)
        val again = fetchOnce(context, have, skip, max, onStatus, onRide)
        return if (again.message == LINK_LOST) again.copy(message = "bike: not nearby") else again
    }

    private const val LINK_LOST = "bike: connection lost"

    private suspend fun fetchOnce(
        context: Context,
        have: Set<Long>,
        skip: Set<Long>,
        max: Int,
        onStatus: ((String) -> Unit)?,
        onRide: suspend (Download) -> Boolean,
    ): FetchResult {
        val say = { m: String -> AppLog.i(TAG, m); Unit }
        val bike = bondedBike(context) ?: return FetchResult(false, 0, emptyList(), "bike: no paired bike")
        onStatus?.invoke("Connecting to bike…")
        var lostOnOpen = false
        val (s, shared) = takeSession(context, bike, waitIfBusyMs = 30_000) { lostOnOpen = true }
            ?: return FetchResult(
                false, 0, emptyList(),
                when {
                    lostOnOpen -> LINK_LOST
                    synchronized(sessionLock) { sessionInUse?.closed == false } -> "bike: busy"
                    else -> "bike: not nearby"
                },
            )
        var got = 0
        val failed = mutableListOf<Long>()
        return try {
            if (shared) {
                // Let the watcher finish its pass first, so it does not take
                // the bike's answers to the requests below.
                waitForWatcher(s)
                s.drain()
            }
            // With the bike switched off its Bluetooth part still accepts the
            // connection, but the drive unit (0x05) does not answer.
            onStatus?.invoke("Checking bike rides…")
            val p = try {
                s.request(0x57, 0x13, byteArrayOf(0x00), timeoutMs = 3_000).payload
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (s.closed) return FetchResult(false, 0, emptyList(), LINK_LOST)
                val awake = orNull {
                    s.send(encode((s.seq++) and 0xFFFF, 0x57, 0x0a, byteArrayOf(0x00), dst = 0x27))
                    waitOn(s, wantOn = true, ms = 6_000)
                } ?: false
                if (s.closed) return FetchResult(false, 0, emptyList(), LINK_LOST)
                if (awake) {
                    val res = orNull { s.request(0x57, 0x13, byteArrayOf(0x00), timeoutMs = 4_000).payload }
                    if (res != null) res
                    else return FetchResult(false, 0, emptyList(), if (s.closed) LINK_LOST else "bike: busy")
                } else if (s.sawBike) {
                    val retry = orNull { s.request(0x57, 0x13, byteArrayOf(0x00), timeoutMs = 5_000).payload }
                    if (retry != null) retry
                    else return FetchResult(false, 0, emptyList(), if (s.closed) LINK_LOST else "bike: busy")
                } else {
                    return FetchResult(false, 0, emptyList(), "bike: off")
                }
            }
            if (p.size < 9 || p[0].toInt() != 0) error("ride range reply ${hex(p, 1)}, ${p.size} bytes")
            val first = u32(p, 1)
            val last = u32(p, 5)
            // Before the download: the live ride messages share its connection.
            restoreLiveData(context, s)
            // The newest ride is always checked, even if an earlier sync gave
            // up on it: a sync during or right after a ride finds it not yet
            // stored, and skipping it for good would lose that ride.
            val wantRide = { id: Long -> id !in have && (id !in skip || id == last) }
            val todo = (last downTo first).filter(wantRide).take(max)
            say("bike rides $first..$last, fetching $todo")
            val absent = mutableListOf<Long>()
            if (todo.isNotEmpty()) s.fast(true)
            var pending = false
            var lost = false
            for ((idx, ride) in todo.withIndex()) {
                try {
                    val stepPrefix = if (todo.size > 1) " (${idx + 1}/${todo.size})" else ""
                    onStatus?.invoke("Checking ride $ride$stepPrefix…")
                    if (summary(s, ride) == null) {
                        if (ride == last) {
                            // Still recording or not saved yet; try next sync.
                            say("ride $ride: not saved on the bike yet")
                            pending = true
                        } else {
                            say("ride $ride: not stored on the bike")
                            absent += ride
                        }
                        continue
                    }
                    onStatus?.invoke("Downloading ride $ride$stepPrefix…")
                    // The official app retries once when the bike offers the
                    // wrong file after a select; so do we.
                    // withTimeoutOrNull: running out of time fails this ride; a
                    // cancelled sync (CancellationException) stops the whole sync.
                    val d = try {
                        withTimeoutOrNull(DOWNLOAD_LIMIT_MS) {
                            download(s, ride, say) { pct ->
                                onStatus?.invoke("Downloading ride $ride$stepPrefix ($pct%)…")
                            }
                        }
                    } catch (e: WrongFile) {
                        say("ride $ride: ${e.message}; retrying")
                        withTimeoutOrNull(DOWNLOAD_LIMIT_MS) {
                            download(s, ride, say) { pct ->
                                onStatus?.invoke("Downloading ride $ride$stepPrefix ($pct%)…")
                            }
                        }
                    } ?: error("Timed out after ${DOWNLOAD_LIMIT_MS / 60_000} minutes")
                    if (!d.md5Ok) error("MD5 mismatch")
                    onStatus?.invoke("Saving ride $ride$stepPrefix…")
                    if (onRide(d)) got++ else failed += ride
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    say("ride $ride: ${e.message}")
                    // Not a failure of the ride, nor of those after it: too many failures and a
                    // ride is never asked for again.
                    // The same when the bike was switched off: its Bluetooth part keeps the connection.
                    val gone = e is ConnectionLost || s.closed || try { !isOn(s) } catch (_: ConnectionLost) { true }
                    if (gone) { lost = true; break }
                    failed += ride
                }
            }
            val left = (last downTo first).count(wantRide) - todo.size
            val wanted = todo.size - absent.size - (if (pending) 1 else 0)
            if (lost && got == 0) return FetchResult(true, 0, failed, LINK_LOST, absent, s.lastLive)
            val live = if (lost) s.lastLive else readLive(s)
            FetchResult(true, got, failed, buildString {
                append(if (wanted == 0) "bike: nothing new" else "bike: $got of $wanted ${if (wanted == 1) "ride" else "rides"} downloaded")
                if (lost) append(", then the connection was lost")
                if (pending) append(" (newest ride not saved on the bike yet)")
                if (absent.isNotEmpty()) append(" (${absent.size} not stored on the bike)")
                if (left > 0) append(", $left more to check next time")
            }, absent, live)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Cancelled mid-download: the bike keeps sending until the connection closes, and
            // whoever used it next would get those blocks.
            s.close()
            throw e
        } catch (e: Exception) {
            FetchResult(true, got, failed, "bike: ${e.message}", live = s.lastLive)
        } finally {
            s.fast(false)
            releaseSession(s)
        }
    }

    /** True when the drive unit answers (the bike is switched on). */
    private suspend fun isOn(s: Session): Boolean = try {
        s.request(0x57, 0x13, byteArrayOf(0x00), timeoutMs = 1_500)
        true
    } catch (e: ConnectionLost) {
        throw e                                  // a dropped link says nothing about the bike
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private suspend fun waitOn(s: Session, wantOn: Boolean, ms: Long): Boolean {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            if (isOn(s) == wantOn) return true
            kotlinx.coroutines.delay(500)
        }
        return false
    }

    /**
     * Power the bike off: 57/80 [22 01 01] to the drive unit, as the Avinox
     * Ride app's power-off button sends (capture 2026-10-14 17:22:02).
     */
    suspend fun powerOff(context: Context): Probe = withBike(context) { s, say ->
        if (!isOn(s)) { say("The bike is already off."); return@withBike true }
        s.request(0x57, 0x80, byteArrayOf(0x22, 0x01, 0x01))
        say("Power off sent.")
        val off = waitOn(s, wantOn = false, ms = 15_000)
        say(if (off) "The bike is off." else "The bike still answers 15 s after the power-off command.")
        off
    }

    /**
     * Power the bike on, as the Avinox Ride app does (capture 2026-10-14
     * 17:21): with the bike off only its Bluetooth parts answer, so first
     * 57/0a [00] to 0x27 wakes the drive unit's communication (it answers ~5 s
     * later; verified 17:39), then 57/80 [22 01 00] to the drive unit switches
     * the bike on — the counterpart of power off's [22 01 01].
     */
    suspend fun powerOn(context: Context): Probe = withBike(context) { s, say ->
        if (!isOn(s)) {
            say("Waking the bike's drive unit…")
            s.send(encode((s.seq++) and 0xFFFF, 0x57, 0x0a, byteArrayOf(0x00), dst = 0x27))
            if (!waitOn(s, wantOn = true, ms = 12_000)) {
                say("The drive unit did not wake up.")
                return@withBike false
            }
            say("Drive unit awake.")
        }
        val r = s.request(0x57, 0x80, byteArrayOf(0x22, 0x01, 0x00)).payload
        say(if (r.isNotEmpty() && r[0].toInt() == 0) "Power-on command sent." else "Power on answered ${hex(r, 1)}.")
        r.isNotEmpty() && r[0].toInt() == 0
    }

    /** The max-charge values the Avinox Ride app offers. */
    val CHARGE_LIMITS = listOf(70, 80, 95, 100)

    /**
     * Sets the max charge limit like the Avinox Ride app does: 57/06
     * [26 01 <percent>] to 0x0b (answers [00 26]), then reads it back with
     * 57/07 [26] ([00 26 01 <percent>]) to confirm it took.
     */
    suspend fun setChargeLimit(context: Context, pct: Int): Probe = withBike(context) { s, say ->
        require(pct in CHARGE_LIMITS) { "unsupported charge limit $pct" }
        val r = s.request(0x57, 0x06, byteArrayOf(0x26, 0x01, pct.toByte()), dst = 0x0b).payload
        if (r.isEmpty() || r[0].toInt() != 0) { say("The bike refused: ${hex(r, 1)}"); return@withBike false }
        val back = s.request(0x57, 0x07, byteArrayOf(0x26), dst = 0x0b).payload
        val now = if (back.size >= 4 && back[0].toInt() == 0 && back[1].toInt() == 0x26) back[3].toInt() and 0xFF else null
        say(if (now == pct) "Max charge set to $pct%." else "Sent $pct%. The bike reports ${now ?: "—"}%.")
        if (now != null) confirmedLimit = now
        now == pct
    }

    private suspend fun withBike(context: Context, block: suspend (Session, (String) -> Unit) -> Boolean): Probe {
        val log = mutableListOf<String>()
        val say = { m: String -> log += m; AppLog.i(TAG, m); Unit }
        val bike = bondedBike(context) ?: run {
            say("No paired bike")
            return Probe(false, log)
        }
        if (synchronized(sessionLock) { sessionInUse?.closed == false }) {
            say("The bike is busy with a sync.")
            return Probe(false, log)
        }
        val (s, shared) = takeSession(context, bike) ?: run {
            say(if (synchronized(sessionLock) { sessionInUse?.closed == false }) "The bike is busy with a sync." else "Bike not nearby.")
            return Probe(false, log)
        }
        return try {
            if (shared) {
                waitForWatcher(s)
                s.drain()
            }
            Probe(block(s, say), log)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            say(e.message ?: "Bluetooth error with the bike.")
            Probe(false, log)
        } finally {
            releaseSession(s)
        }
    }

    /**
     * Live status the bike pushes about once a second while it is on
     * (DUML 57/09, 66 bytes; docs/FINDINGS.md §2).
     */
    data class Live(
        val batteryPct: Int,
        val charging: Boolean,
        val assist: String,
        val tempA: Float,
        val tempB: Float,
        val lat: Double?,
        val lon: Double?,
        val at: Long = System.currentTimeMillis(),
        /** Max charge limit %, the Avinox Ride app's setting (57/07 sub 26 from 0x0b). */
        val chargeLimit: Int? = null,
        /**
         * Seconds until the battery reaches the max charge (u16 at bytes 58-59), 0 when not
         * charging. The bike reports 60 as its lowest value while charging, also at the limit.
         */
        val chargeLeftS: Int = 0,
        /** Charging power (57/0b), probably W; null when not charging or not known. */
        val chargeW: Int? = null,
        /** Battery health, %; null when the bike does not send it. */
        val batteryHealth: Int? = null,
        val chargeCycles: Int? = null,
        /** A heart rate monitor is connected to the bike; null when the bike does not send it. No live message is known to contain the heart rate itself. */
        val heartRateMonitor: Boolean? = null,
        /** The bike's own range estimates, probably km; empty when it sends none. */
        val ranges: List<Range> = emptyList(),
        /** The drive unit's odometer (57/12), m; null when not read. */
        val odometerM: Long? = null,
        /** The bike's list of assist modes; null when not read. */
        val modes: Map<Int, AssistModes.Mode>? = null,
    )

    /** The bike's range estimate in one assist mode: with the charge it has now, and with a full battery. */
    data class Range(val mode: String, val nowKm: Int, val fullKm: Int)

    fun parseLive(p: ByteArray): Live? {
        if (p.size < 58) return null
        val bb = java.nio.ByteBuffer.wrap(p).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        // Longitude and latitude as doubles at bytes 2 and 10; -361 = none yet.
        val lon = bb.getDouble(2).takeIf { it in -180.0..180.0 && it != 0.0 }
        val lat = bb.getDouble(10).takeIf { it in -90.0..90.0 && it != 0.0 }
        fun u16(i: Int) = bb.getShort(i).toInt() and 0xFFFF
        val full = p.size >= 66
        val health = if (full) (p[55].toInt() and 0xFF).takeIf { it in 1..100 } else null
        val ranges = if (!full) emptyList() else listOf("Eco", "Trail", "Turbo", "Auto").mapIndexed { n, mode ->
            Range(mode, nowKm = u16(33 + n * 4), fullKm = u16(31 + n * 4))
        }
        return Live(
            batteryPct = p[0].toInt() and 0xFF,
            charging = p[1].toInt() != 0,
            assist = AssistModes.name(p[57].toInt() and 0xFF),
            tempA = bb.getFloat(47),
            tempB = bb.getFloat(51),
            lat = if (lat != null && lon != null) lat else null,
            lon = if (lat != null && lon != null) lon else null,
            // Byte 61 is the ride recording state, not the charger. No byte is known to show a
            // charger that is connected but not charging (docs/FINDINGS.md §2).
            chargeLeftS = if (p.size > 59) (p[58].toInt() and 0xFF) or ((p[59].toInt() and 0xFF) shl 8) else 0,
            batteryHealth = health,
            // Without a health value the count cannot be told apart from "not sent".
            chargeCycles = if (health != null) u16(64) else null,
            heartRateMonitor = if (full) (p[25].toInt() shr 4) and 1 == 1 else null,
            ranges = ranges.takeIf { l -> l.all { it.fullKm > 0 && it.nowKm <= it.fullKm } } ?: emptyList(),
        )
    }

    /** Charging power, W, from a charging message (57/0b); null when not charging. */
    fun parseChargeW(p: ByteArray): Int? {
        if (p.size < 7 || p[6].toInt() != 1) return null
        return ((p[1].toInt() and 0xFF) or ((p[2].toInt() and 0xFF) shl 8)).takeIf { it > 0 }
    }

    /** The odometer, m, from the answer to 57/12. */
    fun parseOdometerM(p: ByteArray): Long? = if (p.size >= 5 && p[0].toInt() == 0) u32(p, 1).takeIf { it > 0 } else null

    /** Reads the drive unit's odometer, m; null when it does not answer. */
    private suspend fun readOdometer(s: Session): Long? = try {
        parseOdometerM(s.request(0x57, 0x12, byteArrayOf(0x00), timeoutMs = 1_500, attempts = 1).payload)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Reads the bike's max charge limit % (57/07 sub 26 from 0x0b), or null on timeout/error. */
    private suspend fun readChargeLimit(s: Session, attempts: Int = 3): Int? = try {
        val p = s.request(0x57, 0x07, byteArrayOf(0x26), timeoutMs = 1_500, dst = 0x0b, attempts = attempts).payload
        if (p.size >= 4 && p[0].toInt() == 0 && p[1].toInt() == 0x26) p[3].toInt() and 0xFF else null
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Returns the latest live reading from [s], waiting briefly if none arrived yet, with the max charge limit. */
    private suspend fun readLive(s: Session): Live? {
        var live = s.lastLive
        if (live == null) {
            live = withTimeoutOrNull(6_000) {
                while (true) {
                    val f = s.next(6_000) ?: return@withTimeoutOrNull null
                    if (f.src == BIKE && f.set == 0x57 && f.id == 0x09) {
                        parseLive(f.payload)?.let { return@withTimeoutOrNull it }
                    }
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        }
        val l = live ?: return null
        // Read when not charging too: the bike stops at the limit, and that is how a finished charge is recognised.
        return l.copy(chargeLimit = readChargeLimit(s), chargeW = if (l.charging) s.chargeW else null, modes = readModes(s))
    }

    /** Reads the bike's list of assist modes (57/07 [30]); null when it does not answer. */
    private suspend fun readModes(s: Session): Map<Int, AssistModes.Mode>? = try {
        AssistModes.parse(s.request(0x57, 0x07, byteArrayOf(0x30), timeoutMs = 1_500, attempts = 1).payload)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    enum class Reach { ON, OFF, AWAY }
    data class State(
        val reach: Reach,
        val live: Live?,
        /** False for the first reading of a connection: its charge limit and odometer are from before, or missing. */
        val complete: Boolean = true,
    )

    /**
     * Whether the bike is on, off (its Bluetooth part answers, the drive unit
     * doesn't) or away (no connection), plus one live status push when on.
     */
    suspend fun state(context: Context): State {
        val bike = bondedBike(context) ?: return State(Reach.AWAY, null)
        val s = Session(context, bike) { AppLog.i(TAG, it) }
        return try {
            try { withTimeout(15_000) { s.open() } } catch (e: Exception) { return State(Reach.AWAY, null) }
            // The first status push can take ~4.5 s after connecting.
            val live = withTimeoutOrNull(7_000) {
                while (true) {
                    val f = s.next(7_000) ?: return@withTimeoutOrNull null
                    if (f.src == BIKE && f.set == 0x57 && f.id == 0x09) return@withTimeoutOrNull parseLive(f.payload)
                }
                @Suppress("UNREACHABLE_CODE") null
            }
            // Charge limit: 57/07 [26] to 0x0b answers [00 26 01 <percent>].
            val limit = if (live == null) null else readChargeLimit(s)
            when {
                live != null -> State(Reach.ON, live.copy(chargeLimit = limit))
                isOn(s) -> State(Reach.ON, null)
                else -> State(Reach.OFF, null)
            }
        } catch (e: Exception) {
            State(Reach.AWAY, null)
        } finally {
            s.close()
        }
    }

    /**
     * Stays connected and reports the bike's state on every live status push
     * (~1 s) until cancelled. When pushes stop for 8 s it checks whether the
     * drive unit still answers (on) or not (off); when the connection drops it
     * reports AWAY and reconnects after a pause.
     */
    suspend fun watch(context: Context, onState: (State) -> Unit) {
        val bike = bondedBike(context) ?: run { onState(State(Reach.AWAY, null)); return }
        watchers.incrementAndGet()
        try { watchLoop(context, bike, onState) } finally { watchers.decrementAndGet() }
    }

    private fun inUse(s: Session): Boolean = synchronized(sessionLock) { sessionInUse === s }

    @SuppressLint("MissingPermission")
    private suspend fun watchLoop(context: Context, bike: BluetoothDevice, onState: (State) -> Unit) {
        while (true) {
            // While a sync downloads over the connection, leave it alone: reading
            // its frames here would take chunks the download needs.
            val busy = synchronized(sessionLock) { sessionInUse?.takeUnless { it.closed } }
            if (busy != null) { kotlinx.coroutines.delay(1_000); continue }
            var stale = false
            val s: Session? = run {
                openLock.lock()
                try {
                    val gen = synchronized(sessionLock) {
                        activeSession?.takeUnless { it.closed }?.let { return@run it }
                        disconnectGen
                    }
                    val fresh = Session(context, bike) { AppLog.i(TAG, it) }
                    // withTimeoutOrNull: a connect that runs out of time is
                    // "away", not a cancelled watcher.
                    val opened = try {
                        withTimeoutOrNull(15_000) { fresh.open(); true } ?: false
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        fresh.close()
                        throw e
                    } catch (e: Exception) {
                        false
                    }
                    if (!opened) { fresh.close(); return@run null }
                    synchronized(sessionLock) {
                        // The screen let go while this was connecting: do not keep it.
                        if (disconnectGen != gen) stale = true else activeSession = fresh
                    }
                    if (stale) { fresh.close(); null } else fresh
                } finally {
                    openLock.unlock()
                }
            }
            if (stale) { kotlinx.coroutines.delay(500); continue }   // cancelled here if the screen really left
            if (s == null) {
                onState(State(Reach.AWAY, null))
                kotlinx.coroutines.delay(20_000)
                continue
            }
            try {
                if (knownFor != bike.address) { knownLimit = null; knownOdometer = null; knownFor = bike.address }
                var limit = knownLimit
                // An old limit is shown until the bike gives it again, but says nothing about a finished charge.
                var limitIsOld = limit != null
                var limitAt = 0L
                var odometer = knownOdometer
                var odometerAt = 0L
                // With the bike off its always-on part (0x27) still sends a
                // heartbeat every second, so go by the time since the last
                // status push, not by silence.
                // Check straight away rather than after the first quiet spell.
                var lastStatus = 0L
                var restoreAt = 0L
                while (true) {
                    // One pass: marked as reading, unless a sync took the connection.
                    val go = synchronized(sessionLock) { if (sessionInUse === s) false else { watcherOn = s; true } }
                    if (!go) break                      // a sync took it over; wait above
                    try {
                        val f = s.next(1_000)
                        if (f == null && s.closed) break
                        // Status pushes come about once a second: 3 s without one
                        // means the drive unit has stopped; one quick check confirms.
                        if (System.currentTimeMillis() - lastStatus > 3_000) {
                            val on = orNull { s.request(0x57, 0x13, byteArrayOf(0x00), timeoutMs = 1_200, attempts = 1) } != null
                            if (!on && s.closed) break
                            onState(State(if (on) Reach.ON else Reach.OFF, null))
                            lastStatus = System.currentTimeMillis()
                        }
                        if (f == null || f.src != BIKE || f.set != 0x57 || f.id != 0x09) continue
                        lastStatus = System.currentTimeMillis()
                        val live = parseLive(f.payload)
                        fun report(l: Live, complete: Boolean = true) = onState(State(Reach.ON, l.copy(
                            chargeLimit = limit, chargeW = if (l.charging) s.chargeW else null, odometerM = odometer,
                        ), complete))
                        // The first reading shows at once; the requests below can take seconds.
                        if (live != null && limitAt == 0L) report(live, complete = false)
                        // A live ride view that lost its connection left the bike's setting on.
                        if (System.currentTimeMillis() >= restoreAt) {
                            restoreAt = System.currentTimeMillis() + 15_000     // until it worked, but not on every push
                            restoreLiveData(context, s)
                        }
                        if (live == null) continue
                        // Debug builds: the status bytes after the GPS position, to map new fields.
                        if (BuildConfig.DEBUG) Log.d(TAG, "live18+ " + hex(f.payload.copyOfRange(18, f.payload.size), 64))
                        confirmedLimit?.let { limit = it; limitAt = System.currentTimeMillis(); confirmedLimit = null; knownLimit = it; limitIsOld = false }
                        // Charge limit changes rarely: re-read it every 5 minutes.
                        if (System.currentTimeMillis() - limitAt > 300_000) {
                            val read = readChargeLimit(s, attempts = 1)
                            if (read != null) { limit = read; limitIsOld = false }
                            knownLimit = limit
                            // An old one is asked for again after 30 seconds.
                            limitAt = System.currentTimeMillis() - if (limitIsOld) 270_000 else 0
                        }
                        if (System.currentTimeMillis() - odometerAt > 30_000) {
                            odometer = readOdometer(s) ?: odometer
                            knownOdometer = odometer
                            odometerAt = System.currentTimeMillis()
                        }
                        report(live, complete = !limitIsOld)
                    } finally {
                        synchronized(sessionLock) { if (watcherOn === s) watcherOn = null }
                    }
                }
                if (inUse(s)) continue
                onState(State(Reach.AWAY, null))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } finally {
                if (s.closed) {
                    s.close()
                }
            }
            kotlinx.coroutines.delay(5_000)
        }
    }

    /** The drive unit's setting that turns the live ride messages (57/84) on. */
    private const val LIVE_DATA_SETTING = 0x1c

    private fun liveDataSwitch(context: Context, s: Session): LiveDataSwitch {
        val prefs = Prefs(context)
        suspend fun read(): Int? {
            val p = s.request(0x57, 0x07, byteArrayOf(LIVE_DATA_SETTING.toByte()), timeoutMs = 1_500, attempts = 2).payload
            val ok = p.size == 4 && p[0].toInt() == 0 && p[1].toInt() == LIVE_DATA_SETTING && p[2].toInt() == 1
            return if (ok) (p[3].toInt() and 0xFF).takeIf { it <= 1 } else null
        }
        return LiveDataSwitch(
            stored = { prefs.liveDataOwnValue },
            store = { prefs.storeLiveDataOwnValue(it) },
            read = { read() },
            write = { v ->
                s.request(0x57, 0x06, byteArrayOf(LIVE_DATA_SETTING.toByte(), 0x01, v.toByte()), timeoutMs = 1_500, attempts = 2)
                (read() == v).also { AppLog.i(TAG, "Live ride data setting $v ${if (it) "confirmed" else "not confirmed"}.") }
            },
        )
    }

    /** Puts the live ride data setting back when a live ride view could not; does nothing otherwise. */
    private suspend fun restoreLiveData(context: Context, s: Session) {
        if (Prefs(context).liveDataOwnValue == null) return
        val back = withTimeoutOrNull(8_000) { orNull { liveDataSwitch(context, s).restore() } } == true
        AppLog.i(TAG, if (back) "Live ride data setting restored after a lost connection." else "Live ride data setting not restored yet.")
    }

    /** The paired bike; null without one, with Bluetooth off or without the permission. */
    private fun reachableBike(context: Context): BluetoothDevice? =
        if (hasPermission(context) && bluetoothOn(context)) orNull { bondedBike(context) } else null

    private fun bluetoothOn(context: Context): Boolean =
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    /**
     * Live ride values until cancelled: turns the bike's live ride data setting on, reports what
     * comes in, and puts the setting back at the end. Reconnects when the connection drops.
     */
    suspend fun liveRide(context: Context, report: (LiveRide.State) -> Unit) {
        // The diagnostics log gets each change of what the view shows, and whether values came in.
        var link: LiveRide.Link? = null
        var had = false
        val onState = { st: LiveRide.State ->
            if (st.link != link || (st.motion != null) != had) {
                AppLog.i(TAG, "Live ride: ${st.link}, ${st.motion ?: "no values"}")
                link = st.link; had = st.motion != null
            }
            report(st)
        }
        while (true) {
            val bike = reachableBike(context)
            if (bike == null) {
                // Bluetooth can come back on during a ride, so keep looking.
                val usable = hasPermission(context) && bluetoothOn(context)
                onState(LiveRide.State(if (usable) LiveRide.Link.AWAY else LiveRide.Link.NO_BLUETOOTH))
                kotlinx.coroutines.delay(3_000)
                continue
            }
            val session = takeSession(context, bike)
            if (session == null) {
                val busy = synchronized(sessionLock) { sessionInUse?.closed == false }
                onState(LiveRide.State(if (busy) LiveRide.Link.BUSY else LiveRide.Link.AWAY))
                kotlinx.coroutines.delay(if (busy) 1_000 else 3_000)
                continue
            }
            val (s, shared) = session
            val switch = liveDataSwitch(context, s)
            try {
                if (shared) { waitForWatcher(s); s.drain() }
                if (!liveRideOver(s, switch, onState)) return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is ConnectionLost) AppLog.w(TAG, "Live ride: ${e.javaClass.simpleName}")
                onState(LiveRide.State(LiveRide.Link.CONNECTING))
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    if (!s.closed) {
                        val back = withTimeoutOrNull(8_000) { orNull { switch.restore() } } == true
                        if (!back) AppLog.w(TAG, "Live ride data setting not restored; the next connection restores it.")
                    }
                    releaseSession(s)
                }
            }
            kotlinx.coroutines.delay(1_000)
        }
    }

    /** One connection's worth of [liveRide]. False when this bike has no live ride data. */
    private suspend fun liveRideOver(s: Session, switch: LiveDataSwitch, onState: (LiveRide.State) -> Unit): Boolean {
        val smooth = MotionSmoother()
        var st = LiveRide.State(LiveRide.Link.CONNECTING)
        var on = false
        var refused = 0
        var lastMotion = 0L
        var shown = 0L
        var messages = 0
        var statusSeen = false                             // since the setting was last turned on
        var silent = 0
        try { while (!s.closed) {
            if (!on) {
                val r = try {
                    switch.turnOn()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: ConnectionLost) {
                    throw e
                } catch (e: Exception) {
                    null                                   // the drive unit does not answer: it is off
                }
                when (r) {
                    LiveDataSwitch.On.YES -> { on = true; statusSeen = false; lastMotion = SystemClock.elapsedRealtime() }
                    LiveDataSwitch.On.UNSUPPORTED -> { onState(LiveRide.State(LiveRide.Link.UNSUPPORTED)); return false }
                    LiveDataSwitch.On.REFUSED -> if (++refused >= 3) { onState(LiveRide.State(LiveRide.Link.UNSUPPORTED)); return false }
                    null -> { st = LiveRide.State(LiveRide.Link.OFF); onState(st) }
                }
                if (!on) { kotlinx.coroutines.delay(2_000); continue }
            }
            val f = s.next(500)
            // Not the clock time: the phone's clock can be corrected during a ride.
            val now = SystemClock.elapsedRealtime()
            if (f != null && f.src == BIKE && f.set == 0x57) {
                if (f.id == 0x09) statusSeen = true
                if (f.id == 0x09) parseLive(f.payload)?.let { st = st.copy(batteryPct = it.batteryPct) }
                if (f.id == 0x84) Motion.parse(f.payload)?.let {
                    val m = smooth.add(now, it)
                    lastMotion = now
                    messages++
                    // Five redraws a second are enough to read; a shift shows at once.
                    val changed = m.gear != st.motion?.gear || m.mode != st.motion?.mode
                    if (changed || now - shown >= 200) {
                        st = st.copy(link = LiveRide.Link.ON, motion = m)
                        onState(st)
                        shown = now
                    }
                }
            }
            if (now - lastMotion > 3_000) {
                // The bike was switched off, or it dropped the setting: ask again.
                smooth.clear()
                st = st.copy(motion = null)
                onState(st)
                on = false
                // The bike is on and took the setting, yet never sent a message.
                if (messages == 0 && statusSeen && ++silent >= 3) {
                    onState(LiveRide.State(LiveRide.Link.UNSUPPORTED, batteryPct = st.batteryPct))
                    return false
                }
            }
        } } finally {
            AppLog.i(TAG, "Live ride: $messages messages, last ${st.motion ?: "no values"}")
        }
        onState(LiveRide.State(LiveRide.Link.CONNECTING))
        return true
    }

    /** Connects, waits for one live status push, and returns it (null when off). */
    suspend fun live(context: Context): Live? {
        val bike = bondedBike(context) ?: return null
        val s = Session(context, bike) { AppLog.i(TAG, it) }
        return try {
            withTimeout(20_000) { s.open() }
            withTimeoutOrNull(4_000) {
                while (true) {
                    val f = s.next(4_000) ?: return@withTimeoutOrNull null
                    if (f.src == BIKE && f.set == 0x57 && f.id == 0x09) {
                        return@withTimeoutOrNull parseLive(f.payload)
                    }
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        } catch (e: Exception) {
            null
        } finally {
            s.close()
        }
    }
}
