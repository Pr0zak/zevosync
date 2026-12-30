package io.github.pr0zak.avinoxsync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * The names and colors of assist modes made in the Avinox app. The bike has a list of its modes
 * (docs/FINDINGS.md §2); its own five and Off have fixed numbers and are named here.
 */
object AssistModes {
    /** [rgb] is the color the mode has on the bike's display, 0xRRGGBB. */
    data class Mode(val name: String, val rgb: Int)

    private val STANDARD = listOf("Off", "Eco", "Trail", "Turbo", "Auto", "Boost")

    /** Modes with a number the app does not know, by number. Kept when deleted on the bike: older rides have them. */
    var custom: Map<Int, Mode> by mutableStateOf(emptyMap())
        private set

    fun name(level: Int): String = STANDARD.getOrNull(level) ?: custom[level]?.name ?: "Level $level"

    /** [rgb] darker on a light background when it is a light color, and lighter on a dark one when it is dark. */
    fun shown(rgb: Int, dark: Boolean): Int {
        val p = listOf(rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF)
        val light = (p[0] * 299 + p[1] * 587 + p[2] * 114) / 1000
        val q = when {
            dark && light < 90 -> p.map { it + (255 - it) * 45 / 100 }
            !dark && light > 150 -> p.map { it * 60 / 100 }
            else -> p
        }
        return (q[0] shl 16) or (q[1] shl 8) or q[2]
    }

    fun load(prefs: Prefs) { custom = of(prefs.assistModes) }

    /** Keeps the modes in [list] that are not standard ones. */
    fun keep(prefs: Prefs, list: Map<Int, Mode>) {
        val all = custom + list.filterKeys { it !in STANDARD.indices }
        if (all == custom) return
        custom = all
        prefs.assistModes = json(all)
    }

    /**
     * The answer to `57/07 [30]`: after the length and the number of modes, each mode's number
     * (u16), color (three bytes) and name with its length in front. Null when it is not that.
     */
    fun parse(p: ByteArray): Map<Int, Mode>? {
        fun u8(i: Int) = p[i].toInt() and 0xFF
        fun u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
        if (p.size < 7 || u8(0) != 0 || u8(1) != 0x30) return null
        val out = LinkedHashMap<Int, Mode>()
        var i = 6
        repeat(u16(4)) {
            if (i + 6 > p.size) return null
            val end = i + 6 + u8(i + 5)
            if (end > p.size) return null
            val name = String(p, i + 6, end - i - 6, Charsets.UTF_8).filter { !it.isISOControl() }.trim()
            if (name.isNotEmpty()) out[u16(i)] = Mode(name, (u8(i + 2) shl 16) or (u8(i + 3) shl 8) or u8(i + 4))
            i = end
        }
        return out
    }

    /** Name and color of each custom mode by number, the color for a dark and a light page. */
    fun forDashboard(): JSONObject = JSONObject().apply {
        custom.forEach { (n, m) ->
            put("$n", JSONObject().put("name", m.name).put("dark", "#%06x".format(shown(m.rgb, true))).put("light", "#%06x".format(shown(m.rgb, false))))
        }
    }

    internal fun json(modes: Map<Int, Mode>): String =
        JSONObject().apply { modes.forEach { (n, m) -> put("$n", JSONObject().put("name", m.name).put("rgb", m.rgb)) } }.toString()

    internal fun of(json: String): Map<Int, Mode> = runCatching {
        val o = JSONObject(json)
        o.keys().asSequence().associate { k -> k.toInt() to o.getJSONObject(k).let { Mode(it.getString("name"), it.getInt("rgb")) } }
    }.getOrDefault(emptyMap())
}
