package io.github.pr0zak.avinoxsync

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/**
 * The app's own log: each line goes to logcat and to files/logs/app.log
 * (about 1 MB, then the older half is dropped), so a user can share what
 * happened. Never log keys, tokens or the ride data itself; [report] also
 * removes the bike serial, positions and addresses before sharing.
 */
object AppLog {
    private const val MAX = 1_000_000L
    private var dir: File? = null
    private val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
    private val fileTime = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)

    fun init(context: Context) {
        dir = File(context.filesDir, "logs").apply { mkdirs() }
    }

    fun i(tag: String, msg: String) { Log.i(tag, msg); write("I", tag, msg, null) }
    fun w(tag: String, msg: String, e: Throwable? = null) { Log.w(tag, msg, e); write("W", tag, msg, e) }
    fun e(tag: String, msg: String, e: Throwable? = null) { Log.e(tag, msg, e); write("E", tag, msg, e) }

    @Synchronized
    private fun write(level: String, tag: String, msg: String, e: Throwable?) {
        val d = dir ?: return
        runCatching {
            val f = File(d, "app.log")
            if (f.length() > MAX) {
                // Keep the newer half.
                val keep = f.readText().takeLast((MAX / 2).toInt())
                f.writeText(keep.substringAfter('\n'))
            }
            val err = e?.let { " | ${it.javaClass.simpleName}: ${it.message.orEmpty().take(300)}" }.orEmpty()
            f.appendText("${time.format(Date())} $level $tag: $msg$err\n")
        }
    }

    /** An uncaught crash: the stack (up to 40 frames, with causes) written before the process dies. */
    fun crash(thread: String, e: Throwable) {
        val sb = StringBuilder("crash in $thread: ")
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 4) {
            if (depth > 0) sb.append("\n  caused by: ")
            sb.append(t.javaClass.name).append(": ").append(t.message.orEmpty().take(300))
            for (f in t.stackTrace.take(40)) sb.append("\n    at ").append(f)
            t = t.cause
            depth++
        }
        Log.e("AvinoxCrash", sb.toString())
        write("E", "AvinoxCrash", sb.toString(), null)
    }

    fun clear() = synchronized(this) { dir?.let { File(it, "app.log").delete() } }

    /** The log with a short header, cleaned for sharing: no dates, private details removed. */
    suspend fun report(context: Context): String {
        val prefs = Prefs(context)
        val secrets = SecretStore(context)
        val serials = runCatching { io.github.pr0zak.avinoxsync.store.LocalStore(context).db.rides().rides().map { it.serial }.toSet() }
            .getOrDefault(emptySet())
        val log = synchronized(this) { dir?.let { File(it, "app.log") }?.takeIf { it.exists() }?.readText().orEmpty() }
        val header = buildString {
            appendLine("ZevoSync ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Rides on the phone: ${runCatching { io.github.pr0zak.avinoxsync.store.LocalStore(context).count() }.getOrDefault(-1)}")
            appendLine("Health server set: ${if (prefs.healthUrl.isNotBlank()) "yes" else "no"}")
            appendLine("Home Assistant connected: ${if (io.github.pr0zak.avinoxsync.integrations.HomeAssistant.connected(context)) "yes" else "no"}")
            appendLine("MQTT server set: ${if (prefs.mqttUrl.isNotBlank()) "yes" else "no"}")
            appendLine("Last sync: ${prefs.lastResult.substringAfter(" — ")}")
            appendLine("Times count from the start of each session (h:mm:ss).")
            appendLine("----")
        }
        val urls = listOf(prefs.healthUrl, prefs.haUrl, prefs.mqttUrl).filter { it.isNotBlank() }
        val exact = serials + urls + urls.mapNotNull { hostOf(it) } + listOf(
            secrets.get(SecretStore.ANTHROPIC_KEY).orEmpty(),
            secrets.get(SecretStore.HEALTH_TOKEN).orEmpty(),
            secrets.get(SecretStore.HA_WEBHOOK).orEmpty(),
            secrets.get(SecretStore.MQTT_PASSWORD).orEmpty(),
            // A bike can have a name of its owner's choice.
            runCatching { BikeBle.bondedBike(context)?.name }.getOrNull().orEmpty(),
        )
        return redact(header + relativeTimes(log), exact)
    }

    private fun hostOf(url: String): String? = runCatching { java.net.URI(url).host }.getOrNull()?.takeIf { it.length >= 4 }

    /** A pause longer than this starts a new session in a shared log. */
    private const val SESSION_GAP_MS = 30 * 60_000L

    /**
     * "2026-12-10 16:18:36.192 I …" → "0:02:05 I …", counted from the start of the session. Neither
     * dates nor the time between sessions are kept: together with the time a public issue was opened
     * they would show when the owner rides.
     */
    internal fun relativeTimes(log: String): String = buildString {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
        var start = 0L
        var last: Long? = null
        for ((n, line) in log.lineSequence().withIndex()) {
            if (n > 0) append('\n')
            val at = if (line.length < 23) null else runCatching { fmt.parse(line.take(23))?.time }.getOrNull()
            if (at == null) { append(line); continue }
            val before = last
            if (before == null || at - before !in 0..SESSION_GAP_MS) {
                start = at
                append("-- new session --\n")
            }
            last = at
            val d = (at - start) / 1000
            append("%d:%02d:%02d".format(Locale.ROOT, d / 3600, d / 60 % 60, d % 60)).append(line, 23, line.length)
        }
    }

    /**
     * Removes: the given exact values (serials, server addresses and host
     * names, tokens, keys), anything shaped like a bike serial, Bluetooth
     * addresses and bike names, IP (v4 and v6), web and e-mail addresses,
     * local host names, any host named in a connection error, file and folder
     * addresses, dates, long numbers and hex data, positions, and values after
     * words like token, key, secret, password or cookie.
     */
    internal fun redact(text: String, exact: Collection<String>): String {
        var t = text
        for (s in exact.filter { it.length >= 4 }.toSet().sortedByDescending { it.length }) t = t.replace(s, "[removed]", ignoreCase = true)
        // Every kind of address: a content:// one can hold a cloud account or folder names.
        t = t.replace(Regex("""(?i)\b[a-z][a-z0-9+.-]*://[^\s"']+"""), "[address]")
        t = t.replace(Regex("""/(?:storage|sdcard|data|mnt)/[^"'\n:;,()]*"""), "[path]")
        t = t.replace(Regex("""cloud_ride_rec_[^\s"']+?_(\d+)\.proto"""), "cloud_ride_rec_[serial]_$1.proto")
        t = t.replace(Regex("""\b\d{4}-\d{2}-\d{2}(?:[T _-]\d{2}:?\d{2}(?::?\d{2})?(?:\.\d+)?)?"""), "[date]")
        t = t.replace(Regex("""[\w.+-]+@[\w-]+\.[\w.]+"""), "[email]")
        t = t.replace(Regex("""(?i)\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\b"""), "[bt-address]")
        t = t.replace(Regex("""(?i)\bAVINOX[\s_-]*(?=[0-9a-z_ -]*\d)[0-9a-z]+(?:[_ -][0-9a-z]+)*\b"""), "AVINOX [bike]")
        // Also between underscores, as in a ride file name (cloud_ride_rec_<serial>_<n>.proto).
        t = t.replace(Regex("""(?<![A-Za-z0-9])(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{10,20}(?![A-Za-z0-9])"""), "[serial]")
        t = t.replace(Regex("""sk-ant-[A-Za-z0-9_\-]+"""), "[key]")
        t = t.replace(Regex("""(?i)\b(gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})"""), "[key]")
        // Names may carry a prefix or suffix (api_key, access_token, client_secret); "Basic" and
        // "Bearer" schemes after authorization are kept and only the credential goes.
        t = t.replace(Regex("""(?i)([a-z0-9]*_?(?:bearer|token|key|secret|password|passwd|cookie|authorization)(?:_[a-z0-9]+)?)(["']?\s*[=:]?\s*["']?(?:(?:basic|bearer)\s+)?)[A-Za-z0-9._~+/=\-]{8,}"""), "$1$2[removed]")
        // IPv6: full (eight groups) or compressed ("::" anywhere), digits-only groups included.
        t = t.replace(Regex("""(?i)(?<![\w:])(?:(?:[0-9a-f]{1,4}:){7}[0-9a-f]{1,4}|(?:[0-9a-f]{1,4}:){0,6}[0-9a-f]{0,4}::(?:[0-9a-f]{1,4}:){0,6}[0-9a-f]{1,4})(?![\w:])"""), "[ip]")
        t = t.replace(Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b"""), "[ip]")
        t = t.replace(Regex("""(?i)\b[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:lan|local|home|internal|localdomain|home\.arpa)\b"""), "[host]")
        t = t.replace(Regex("""(?i)\b(host(?:name)?\s+["']?)[a-z0-9-]+(?:\.[a-z0-9-]+)+"""), "$1[host]")
        t = t.replace(Regex("""[\w.-]+/\[ip]"""), "[host]/[ip]")
        t = t.replace(Regex("""-?\d{1,3}(?:\.\d{3,}|,\d{4,})"""), "[pos]")
        // Raw data and serial numbers of another shape.
        t = t.replace(Regex("""(?i)\b[0-9a-f]{16,}\b"""), "[data]")
        t = t.replace(Regex("""(?i)\b[0-9a-f]{2}(?: [0-9a-f]{2}){7,}\b"""), "[data]")
        t = t.replace(Regex("""\b\d{10,}\b"""), "[number]")
        return t
    }

    /** Suggested name for a file saved at [nowMs] in [zone] (local time by default). */
    fun fileName(name: String = "zevosync-log", nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String =
        "$name-${fileTime.format(Instant.ofEpochMilli(nowMs).atZone(zone))}.txt"

    /**
     * [text] as it fits on the clipboard: Android refuses a clip near 1 MB, so a longer log keeps
     * its header and its newest lines.
     */
    internal fun forClipboard(text: String, max: Int = 200_000): String {
        if (text.length <= max) return text
        val header = text.substringBefore("----\n", "").let { if (it.isEmpty()) "" else "$it----\n" }
        return header + "(older lines left out)\n" + text.takeLast(max).substringAfter('\n')
    }

    /** Writes the cleaned log [text] to the user-chosen [uri]. */
    suspend fun saveTo(context: Context, uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val out = context.contentResolver.openOutputStream(uri) ?: return@withContext false
            out.bufferedWriter().use { it.write(text) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            w("ZevoSync", "could not save log", e)
            false
        }
    }

    /** Opens the phone's share sheet with [text] as a file; false when it could not be opened. */
    fun share(context: Context, title: String, name: String, text: String): Boolean =
        shareFile(context, title, "$name.txt", "text/plain", text.toByteArray())

    /** Opens the phone's share sheet with a file; false when it could not be opened. */
    fun shareFile(context: Context, title: String, name: String, type: String, data: ByteArray): Boolean =
        shareFiles(context, title, type, listOf(name to data))

    /** Opens the phone's share sheet with files (name, content); false when it could not be opened. */
    fun shareFiles(context: Context, title: String, type: String, files: List<Pair<String, ByteArray>>): Boolean = try {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        // A ride file holds a route, so earlier ones are removed; a recent one may still be being read by the other app.
        val hourAgo = System.currentTimeMillis() - 3_600_000
        dir.listFiles { old -> old.extension == "proto" && old.lastModified() < hourAgo }?.forEach { it.delete() }
        val uris = files.map { (name, data) ->
            FileProvider.getUriForFile(context, "${context.packageName}.files", File(dir, name).apply { writeBytes(data) })
        }
        val send = (if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)))
            .setType(type)
            .putExtra(Intent.EXTRA_SUBJECT, files[0].first)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        w("ZevoSync", "could not share", e)
        false
    }
}
