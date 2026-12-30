package io.github.pr0zak.avinoxsync.web

import kotlinx.coroutines.sync.withLock
import android.content.Context
import io.github.pr0zak.avinoxsync.AppLog
import io.github.pr0zak.avinoxsync.AssistModes
import io.github.pr0zak.avinoxsync.BuildConfig
import io.github.pr0zak.avinoxsync.Prefs
import io.github.pr0zak.avinoxsync.SecretStore
import io.github.pr0zak.avinoxsync.ai.AskAi
import io.github.pr0zak.avinoxsync.ai.PhoneAi
import io.github.pr0zak.avinoxsync.store.LocalApi
import io.github.pr0zak.avinoxsync.store.LocalStore
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.parseUrlEncodedParameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.contentType
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * The web dashboard served from the phone, on the Wi-Fi address only.
 *
 * Access rules (see docs/PLAN-standalone.md, step 8):
 * - a 6-digit passcode opens a session; 5 wrong tries lock that address
 *   out for 15 minutes, 20 from any addresses lock sign-in for everyone,
 *   and every wrong try waits (at most 80 guesses an hour of a million);
 * - the session is a random 256-bit token kept in memory only (gone when
 *   the server stops or the passcode changes), in an HttpOnly,
 *   SameSite=Strict cookie;
 * - every page and file needs the session (else the login page), every
 *   /api/ call too (else 401);
 * - writes need JSON and, when the browser sends them, a same-origin Origin
 *   and Sec-Fetch-Site; no CORS headers are sent;
 * - the Anthropic key cannot be set or removed over HTTP (403).
 *
 * The API answers in the server's JSON shapes, from the phone's store.
 */
class DashboardServer(
    private val context: Context,
    private val host: String,
    val port: Int,
    private val onVisit: (address: String) -> Unit = {},
    private val onActivity: () -> Unit,
) {
    private val sessions = ConcurrentHashMap.newKeySet<String>()
    private val loginLock = kotlinx.coroutines.sync.Mutex()
    private val failures = HashMap<String, Pair<Int, Long>>() // address -> (count, locked until); guarded by `this`
    private val recentFailures = ArrayDeque<Long>() // every wrong try, any address, last 15 minutes
    private var lockedUntilAll = 0L
    private val busy = kotlinx.coroutines.sync.Semaphore(3) // at most 3 requests read rides at once
    private val self = "http://$host:$port"
    private val rng = SecureRandom()
    private var server: EmbeddedServer<*, *>? = null

    fun start() {
        server = embeddedServer(CIO, port = port, host = host) {
            // Every request: only to this address (a page that rebinds its own name to the
            // phone's address is refused), and the same protective headers.
            intercept(io.ktor.server.application.ApplicationCallPipeline.Plugins) {
                call.response.header("X-Content-Type-Options", "nosniff")
                call.response.header("X-Frame-Options", "DENY")
                call.response.header(HttpHeaders.CacheControl, "no-store")
                // Every request that reaches the phone, even a refused one, so Settings can show
                // whether a browser got here at all.
                onVisit(call.request.local.remoteAddress)
                if (call.request.header(HttpHeaders.Host) != "$host:$port") {
                    call.respondText("Wrong address", status = HttpStatusCode(421, "Misdirected Request"))
                    finish()
                }
            }
            routing {
                get("/login") { call.respondText(loginPage(null), ContentType.Text.Html) }
                post("/login") { login(call) }
                post("/logout") {
                    if (!sameOrigin(call)) return@post call.respondText("Refused", status = HttpStatusCode.Forbidden)
                    call.request.cookies[COOKIE]?.let { sessions.remove(it) }
                    call.response.header(HttpHeaders.SetCookie, "$COOKIE=; Max-Age=0; Path=/; HttpOnly; SameSite=Strict")
                    call.respondRedirect("/login")
                }

                get("/api/rides") { api(call) { a -> val list = a.rides(); JSONObject().put("total", list.size).put("rides", JSONArray(list)).put("assist_modes", AssistModes.forDashboard()) } }
                get("/api/rides/{id}") {
                    val id = call.parameters["id"]?.toLongOrNull()
                    api(call) { a -> id?.let { a.ride(it) } }
                }
                get("/api/rides/{id}/insights") {
                    val id = call.parameters["id"]?.toLongOrNull()
                    val metric = call.request.queryParameters["units"] == "km"
                    api(call) { a -> id?.let { a.insights(it, metric) } }
                }
                get("/api/trends") {
                    val range = call.request.queryParameters["range"].takeIf { it in setOf("90", "year") } ?: "all"
                    val metric = call.request.queryParameters["units"] == "km"
                    api(call) { it.trends(range, metric) }
                }
                get("/api/latest") { api(call) { it.latest(Prefs(context)) } }
                get("/api/hr-zones") { api(call) { hrZones() } }
                get("/api/fields") { api(call) { fields() } }
                get("/api/server") {
                    api(call) {
                        JSONObject().put("version", BuildConfig.VERSION_NAME).put("host", "phone")
                            .put("updates_configured", false).put("app_latest", JSONObject.NULL).put("update", JSONObject.NULL)
                    }
                }
                get("/api/suspension") { api(call) { suspension() } }
                post("/api/suspension") { write(call) { body -> saveSuspension(JSONObject(body)) } }
                // Units and theme, shared with the app: a switch on either side changes both.
                get("/api/settings/display") { api(call) { display() } }
                put("/api/settings/display") {
                    write(call) { body ->
                        val o = JSONObject(body)
                        val prefs = Prefs(context)
                        if (o.has("units")) {
                            val u = o.getString("units")
                            require(u == "mi" || u == "km") { "Units must be mi or km." }
                            prefs.metric = u == "km"
                        }
                        if (o.has("theme")) {
                            val t = o.getString("theme")
                            require(t in setOf("system", "light", "dark")) { "Theme must be system, light or dark." }
                            prefs.theme = t
                        }
                        // The app's screens read Compose state; change it on the main thread.
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            io.github.pr0zak.avinoxsync.Units.metric = prefs.metric
                            io.github.pr0zak.avinoxsync.ThemeMode.choice = prefs.theme
                            io.github.pr0zak.avinoxsync.SyncWidget.refresh(context)
                        }
                        display()
                    }
                }
                put("/api/settings/hr-max") {
                    write(call) { body ->
                        val o = JSONObject(body)
                        val v = if (o.isNull("hr_max")) 0 else o.getInt("hr_max")
                        require(v == 0 || v in 100..230) { "Max HR must be 100-230." }
                        Prefs(context).hrMax = v
                        hrZones()
                    }
                }
                get("/api/suspension/ask") {
                    api(call) {
                        val st = AskAi.status(context)
                        JSONObject().put("enabled", st.engine != null && (st.engine != AskAi.Engine.PHONE || st.phone == PhoneAi.State.READY))
                            .put("engine", st.engine?.name?.lowercase() ?: JSONObject.NULL).put("key_source", if (st.enabled) "phone" else "none")
                            .put("key_hint", st.hint ?: JSONObject.NULL).put("model", if (st.engine == AskAi.Engine.PHONE) PhoneAi.NAME else AskAi.MODEL)
                            .put("used_today", st.usedToday).put("daily_limit", st.dailyLimit).put("key_read_only", true)
                    }
                }
                post("/api/suspension/ask") {
                    write(call) { body ->
                        val o = JSONObject(body)
                        val a = try {
                            AskAi.ask(context, o.optString("feel"), o.optJSONObject("setup") ?: suspension())
                        } catch (e: AskAi.Failure) {
                            throw HttpError(502, e.message ?: "Ask AI failed.")
                        }
                        JSONObject().put("summary", a.summary)
                            .put("notes", JSONArray(a.notes))
                            .put("changes", JSONArray(a.changes.map {
                                JSONObject().put("setting", it.setting).put("label", it.label).put("side", it.side).put("key", it.key).put("from", it.from ?: JSONObject.NULL)
                                    .put("to", it.to).put("unit", it.unit).put("why", it.why)
                            }))
                    }
                }
                // The key is set only in the app.
                put("/api/suspension/ai-key") { forbidden(call) }
                delete("/api/suspension/ai-key") { forbidden(call) }

                get("/") { page(call, "index.html") }
                get("/{path...}") {
                    val path = call.parameters.getAll("path")?.joinToString("/").orEmpty()
                    if (path.startsWith("api/")) call.respondText(err("Not found"), ContentType.Application.Json, HttpStatusCode.NotFound)
                    else page(call, path)
                }
            }
        }.start(wait = false)
        AppLog.i("AvinoxWeb", "dashboard on $host:$port")
    }

    fun stop() {
        server?.stop(500, 2_000)
        server = null
        sessions.clear()
        AppLog.i("AvinoxWeb", "dashboard stopped")
    }

    /** Signs everyone out (after a new passcode). */
    fun dropSessions() = sessions.clear()

    // ---- access ---------------------------------------------------------

    private fun signedIn(call: ApplicationCall): Boolean {
        val token = call.request.cookies[COOKIE] ?: return false
        return sessions.contains(token)
    }

    /** Writes, sign-in and sign-out must come from this dashboard's own pages. */
    private fun sameOrigin(call: ApplicationCall): Boolean {
        val site = call.request.header("Sec-Fetch-Site")
        return call.request.header(HttpHeaders.Origin) == self && (site == null || site == "same-origin")
    }

    /** The request body, or null when it has no length or is longer than [max] bytes. */
    private suspend fun body(call: ApplicationCall, max: Long): String? {
        // A chunked body can run past any Content-Length it also claims: refuse it.
        if (call.request.header(HttpHeaders.TransferEncoding) != null) return null
        val len = call.request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: return null
        if (len !in 0..max) return null
        return kotlinx.coroutines.withTimeoutOrNull(10_000) { call.receiveText() }
    }

    /** Lock time left for [who] (or for everyone after 20 wrong tries in 15 minutes), 0 = none. */
    private fun lockedFor(who: String, now: Long): Long = synchronized(this) {
        failures.entries.removeAll { (_, v) -> v.second in 1 until now } // expired locks start over
        while (recentFailures.isNotEmpty() && recentFailures.first() < now - LOCK_MS) recentFailures.removeFirst()
        maxOf(lockedUntilAll, failures[who]?.second ?: 0L) - now
    }

    private fun failed(who: String, now: Long): Int = synchronized(this) {
        val n = (failures[who]?.first ?: 0) + 1
        failures[who] = n to if (n >= MAX_TRIES) now + LOCK_MS else 0L
        if (failures.size > 200) failures.keys.take(failures.size - 200).forEach { failures.remove(it) }
        recentFailures.addLast(now)
        if (recentFailures.size >= MAX_TRIES_ALL) lockedUntilAll = now + LOCK_MS
        n
    }

    private suspend fun login(call: ApplicationCall) {
        val who = call.request.local.remoteAddress
        val now = System.currentTimeMillis()
        val left = lockedFor(who, now)
        if (left > 0) {
            call.respondText(loginPage("Too many wrong passcodes. Locked for ${left / 60_000 + 1} min."), ContentType.Text.Html, HttpStatusCode.TooManyRequests)
            return
        }
        if (!sameOrigin(call)) return call.respondText(loginPage("Refused: not from this page."), ContentType.Text.Html, HttpStatusCode.Forbidden)
        val raw = body(call, 1_000) ?: return call.respondText(loginPage("Refused."), ContentType.Text.Html, HttpStatusCode.PayloadTooLarge)
        val given = raw.parseUrlEncodedParameters()["passcode"].orEmpty().trim().uppercase()
        val code = passcode(context)
        // Check the lock, compare and count the failure as one step, so many attempts sent
        // at once cannot all pass the lock check before the first failure is counted.
        val verdict: Pair<Boolean, Int> = loginLock.withLock {
            val wait = lockedFor(who, System.currentTimeMillis())
            when {
                wait > 0 -> false to -1
                MessageDigest.isEqual(given.toByteArray(), code.toByteArray()) -> {
                    synchronized(this) { failures.remove(who) }
                    true to 0
                }
                else -> false to failed(who, System.currentTimeMillis())
            }
        }
        if (verdict.second == -1) {
            val wait = lockedFor(who, System.currentTimeMillis())
            call.respondText(loginPage("Too many wrong passcodes. Locked for ${wait / 60_000 + 1} min."), ContentType.Text.Html, HttpStatusCode.TooManyRequests)
            return
        }
        if (verdict.first) {
            onActivity()
            val token = ByteArray(32).also { rng.nextBytes(it) }.joinToString("") { "%02x".format(it) }
            sessions += token
            call.response.header(HttpHeaders.SetCookie, "$COOKIE=$token; Path=/; HttpOnly; SameSite=Strict")
            AppLog.i("AvinoxWeb", "signed in")
            call.respondRedirect("/")
        } else {
            val n = verdict.second
            AppLog.w("AvinoxWeb", "wrong passcode ($n)")
            delay(1_000L * n.coerceAtMost(5))
            call.respondText(loginPage("Wrong passcode."), ContentType.Text.Html, HttpStatusCode.Unauthorized)
        }
    }

    private class HttpError(val status: Int, message: String) : Exception(message)

    /** A read: needs a session; [build] returns the JSON (null = 404). */
    private suspend fun api(call: ApplicationCall, build: suspend (LocalApi) -> Any?) {
        if (!signedIn(call)) return call.respondText(err("Sign in first."), ContentType.Application.Json, HttpStatusCode.Unauthorized)
        // The page's own 5-minute refresh does not keep the server from its idle stop.
        if (call.request.header("X-Background") == null) onActivity()
        respond(call) { busy.withPermit { build(LocalApi(context)) } }
    }

    /** A write: needs a session, JSON, and a same-origin request. */
    private suspend fun write(call: ApplicationCall, run: suspend (String) -> Any?) {
        if (!signedIn(call)) return call.respondText(err("Sign in first."), ContentType.Application.Json, HttpStatusCode.Unauthorized)
        if (!sameOrigin(call) || !call.request.contentType().match(ContentType.Application.Json)) {
            return call.respondText(err("Refused: not from this dashboard."), ContentType.Application.Json, HttpStatusCode.Forbidden)
        }
        onActivity()
        val body = body(call, 200_000)
            ?: return call.respondText(err("Missing length or too large."), ContentType.Application.Json, HttpStatusCode.PayloadTooLarge)
        respond(call) { busy.withPermit { run(body) } }
    }

    private suspend fun respond(call: ApplicationCall, build: suspend () -> Any?) {
        val out = try {
            build()
        } catch (e: HttpError) {
            return call.respondText(err(e.message.orEmpty()), ContentType.Application.Json, HttpStatusCode.fromValue(e.status))
        } catch (e: IllegalArgumentException) {
            return call.respondText(err(e.message ?: "Bad request."), ContentType.Application.Json, HttpStatusCode.UnprocessableEntity)
        } catch (e: org.json.JSONException) {
            return call.respondText(err("Not valid JSON."), ContentType.Application.Json, HttpStatusCode.BadRequest)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("AvinoxWeb", "request failed", e)
            return call.respondText(err("Error (${e.javaClass.simpleName})."), ContentType.Application.Json, HttpStatusCode.InternalServerError)
        }
        if (out == null) return call.respondText(err("Not found."), ContentType.Application.Json, HttpStatusCode.NotFound)
        call.respondText(out.toString(), ContentType.Application.Json)
    }

    private suspend fun forbidden(call: ApplicationCall) {
        call.respondText(err("The Anthropic key is set in the app only."), ContentType.Application.Json, HttpStatusCode.Forbidden)
    }

    /** A dashboard file from the app's assets (web/), or the login page without a session. */
    private suspend fun page(call: ApplicationCall, path: String) {
        if (!signedIn(call)) return call.respondRedirect("/login")
        onActivity()
        val clean = path.trim('/').ifEmpty { "index.html" }
        if (clean.split('/').any { it.isEmpty() || it == "." || it == ".." } || !SAFE.matches(clean)) {
            return call.respondText("Not found", status = HttpStatusCode.NotFound)
        }
        val bytes = runCatching { context.assets.open("web/$clean").use { it.readBytes() } }.getOrNull()
            ?: return call.respondText("Not found", status = HttpStatusCode.NotFound)
        call.respondBytes(bytes, contentTypeOf(clean))
    }

    // ---- data ------------------------------------------------------------

    private suspend fun hrZones(): JSONObject {
        val prefs = Prefs(context)
        val rows = LocalApi(context).rows()
        val observed = LocalApi(context).observedMaxHr()
        val max = prefs.hrMax.takeIf { it > 0 } ?: observed
        val o = JSONObject().put("hr_max", max ?: JSONObject.NULL)
            .put("source", if (prefs.hrMax > 0) "set" else "observed").put("observed_max", observed ?: JSONObject.NULL)
        if (max == null) return o.put("bounds", JSONArray()).put("rides", JSONObject())
        val b = io.github.pr0zak.avinoxsync.ride.HrZones.bounds(max).map { it.toInt() }
        val rides = JSONObject()
        for (r in rows) {
            val counts = runCatching { JSONObject(r.hrCounts) }.getOrNull() ?: continue
            val z = IntArray(5)
            for (k in counts.keys()) {
                val bpm = k.toIntOrNull() ?: continue
                val n = counts.getInt(k)
                z[when { bpm < b[0] -> 0; bpm < b[1] -> 1; bpm < b[2] -> 2; bpm < b[3] -> 3; else -> 4 }] += n
            }
            if (z.sum() > 0) rides.put(r.id.toString(), JSONArray(z.toList()))
        }
        return o.put("bounds", JSONArray(b)).put("rides", rides)
    }

    private suspend fun fields(): JSONObject {
        val rows = LocalApi(context).rows()
        val total = rows.sumOf { it.storedCount.toLong() }
        val per = rows.map { runCatching { JSONObject(it.fieldCounts) }.getOrDefault(JSONObject()) }
        val out = JSONArray()
        for ((col, label, unit, note) in FIELD_INFO) {
            val n = per.sumOf { it.optLong(col, 0) }
            out.put(JSONObject().put("field", col).put("label", label).put("unit", unit).put("note", note)
                .put("coverage_pct", if (total > 0) io.github.pr0zak.avinoxsync.ride.Py.round(100.0 * n / total, 1) else JSONObject.NULL)
                .put("rides_with_data", per.count { it.optLong(col, 0) > 0 }))
        }
        return JSONObject().put("samples", total).put("rides", rows.size).put("fields", out)
    }

    private fun display(): JSONObject {
        val prefs = Prefs(context)
        return JSONObject().put("units", if (prefs.metric) "km" else "mi").put("theme", prefs.theme)
    }

    private fun suspension(): JSONObject {
        val saved = Prefs(context).suspensionJson.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
        val d = JSONObject(context.assets.open("default_suspension.json").use { it.readBytes().decodeToString() })
        val o = saved ?: d
        if (o.optJSONArray("profiles") == null) o.put("profiles", d.getJSONArray("profiles"))
        if (o.optString("active_profile").isBlank() && o.getJSONArray("profiles").length() > 0) {
            o.getJSONArray("profiles").optJSONObject(0)?.optString("name")?.let { o.put("active_profile", it) }
        }
        return o
    }

    private fun saveSuspension(payload: JSONObject): JSONObject {
        val existing = suspension()
        if (!payload.has("profiles") || payload.optJSONArray("profiles")?.length() == 0) payload.put("profiles", existing.optJSONArray("profiles"))
        if (!payload.has("sag") && existing.optJSONObject("sag") != null) payload.put("sag", existing.getJSONObject("sag"))
        // The dashboard does not pick the bike yet; keep the one chosen on the phone.
        if (!payload.has("bike") && existing.optString("bike").isNotBlank()) payload.put("bike", existing.getString("bike"))
        require(payload.optJSONObject("fork") != null && payload.optJSONObject("shock") != null) { "Missing fork or shock." }
        require(payload.optJSONArray("profiles") != null) { "Profiles must be a list." }
        require(io.github.pr0zak.avinoxsync.isValidSuspension(payload)) { "The setup is not valid." }
        val prefs = Prefs(context)
        prefs.suspensionJson = payload.toString()
        return payload
    }

    private fun err(message: String) = JSONObject().put("detail", message).toString()

    private fun loginPage(message: String?): String = """<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>ZevoSync</title><style>
body{font:16px system-ui,sans-serif;background:#111614;color:#e8efe9;display:grid;place-items:center;min-height:100vh;margin:0}
form{background:#1a201d;padding:28px;border-radius:16px;width:min(320px,86vw)}
h1{font-size:20px;margin:0 0 14px}input{width:100%;box-sizing:border-box;font:18px ui-monospace,monospace;padding:10px;border-radius:10px;border:1px solid #33403a;background:#111614;color:#e8efe9;letter-spacing:2px}
button{margin-top:12px;width:100%;padding:10px;border:0;border-radius:10px;background:#4fd39f;color:#0b1410;font-weight:600;font-size:16px}
p{color:#f2b04c;font-size:14px;margin:10px 0 0}small{color:#9aa8a1;display:block;margin-top:12px}
</style></head><body><form method="post" action="/login">
<h1>ZevoSync</h1><input name="passcode" inputmode="numeric" pattern="[0-9]*" maxlength="6" autocomplete="current-password" placeholder="Passcode" autofocus>
<button type="submit">Open</button>${message?.let { "<p>${it.replace("<", "&lt;")}</p>" } ?: ""}
<small>The passcode is in the app: Settings → Dashboard.</small></form></body></html>"""

    companion object {
        private const val COOKIE = "avx_session"
        private const val MAX_TRIES = 5
        private const val MAX_TRIES_ALL = 20
        private const val LOCK_MS = 15 * 60_000L
        private val SAFE = Regex("""^[A-Za-z0-9_./-]{1,200}$""")

        fun passcode(context: Context): String {
            val s = SecretStore(context)
            // Six digits; an older 10-letter passcode is replaced.
            s.get(SecretStore.DASHBOARD_PASSCODE)?.takeIf { it.matches(Regex("""\d{6}""")) }?.let { return it }
            return newPasscode(context)
        }

        fun newPasscode(context: Context): String {
            val r = SecureRandom()
            val code = String.format(java.util.Locale.ROOT, "%06d", r.nextInt(1_000_000))
            SecretStore(context).put(SecretStore.DASHBOARD_PASSCODE, code)
            return code
        }

        private fun contentTypeOf(path: String): ContentType = when (path.substringAfterLast('.').lowercase()) {
            "html" -> ContentType.Text.Html
            "js" -> ContentType.Application.JavaScript
            "css" -> ContentType.Text.CSS
            "svg" -> ContentType.Image.SVG
            "png" -> ContentType.Image.PNG
            "json" -> ContentType.Application.Json
            else -> ContentType.Application.OctetStream
        }

        /** The channels "What the bike records" lists, as in backend api/fields.py. */
        private val FIELD_INFO = listOf(
            listOf("speed_kmh", "Speed", "km/h", "Wheel speed. 0 = stopped."),
            listOf("distance_km", "Distance", "km", "Distance since the ride started."),
            listOf("assist", "Assist level", "0-5", "Motor assist level (0 Off, 1 Eco, 2 Trail, 3 Turbo, 4 Auto, 5 Boost)."),
            listOf("gear", "Gear", "", "Rear gear reported by the drive unit."),
            listOf("cadence", "Cadence", "rpm", "Pedaling cadence. 0 = not pedaling."),
            listOf("rider_power_w", "Rider power", "W", "Rider power at the cranks."),
            listOf("motor_power_w", "Motor power", "W", "Power added by the motor."),
            listOf("rider_torque_nm", "Rider torque", "Nm", "Rider torque at the cranks."),
            listOf("motor_torque_nm", "Motor torque", "Nm", "Torque added by the motor."),
            listOf("altitude_m", "Elevation", "m", "Barometric elevation."),
            listOf("gradient_pct", "Gradient", "%", "Slope under the bike. 0 = flat."),
            listOf("latitude", "GPS position", "°", "From the phone or display GPS. Missing = no fix."),
            listOf("heart_rate", "Heart rate", "bpm", "Only with a paired heart-rate strap."),
            listOf("battery_pct", "Battery", "%", "Battery state of charge."),
            listOf("odometer_km", "Odometer", "km", "Bike lifetime distance."),
            listOf("temperature_c", "Drive unit temperature", "°C",
                "Tracks the drive-unit temperature the bike reports live over Bluetooth. Battery temperature is only reported live."),
        ).map { (a, b, c, d) -> Quad(a, b, c, d) }

        private data class Quad(val a: String, val b: String, val c: String, val d: String)
    }
}
