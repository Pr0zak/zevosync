package io.github.pr0zak.avinoxsync

import io.github.pr0zak.avinoxsync.AssistModes.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssistModesTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val four = "00302c000400040031baff044175746f01003de39c0345636f0200fdac0005547261696c0300f36f0105547572626f"

    @Test fun the_standard_modes_as_the_bike_sends_them() {
        assertEquals(mapOf(4 to Mode("Auto", 0x31baff), 1 to Mode("Eco", 0x3de39c), 2 to Mode("Trail", 0xfdac00), 3 to Mode("Turbo", 0xf36f01)),
            AssistModes.parse(hex(four)))
    }

    @Test fun a_mode_with_another_number_and_a_name_in_utf_8() {
        val name = "Höhe".toByteArray().joinToString("") { "%02x".format(it) }
        val five = four.replaceRange(8, 12, "0500") + "1700" + "102030" + "05" + name
        assertEquals(Mode("Höhe", 0x102030), AssistModes.parse(hex(five))!![23])
    }

    @Test fun something_else_is_not_a_list() {
        assertNull(AssistModes.parse(hex("01000000")))
        assertNull(AssistModes.parse(hex(four).copyOf(40))) // cut short
        assertNull(AssistModes.parse(hex(four.replaceRange(8, 12, "0900"))))
    }

    @Test fun kept_as_json() {
        val m = mapOf(23 to Mode("My \"mode\"", 0xFFFFFF))
        assertEquals(m, AssistModes.of(AssistModes.json(m)))
        assertEquals(emptyMap<Int, Mode>(), AssistModes.of("junk"))
    }

    @Test fun colors_stay_readable() {
        assertEquals(0xffe100, AssistModes.shown(0xffe100, dark = true))
        assertEquals(0x998700, AssistModes.shown(0xffe100, dark = false))
        assertEquals(0x101080, AssistModes.shown(0x101080, dark = false))
        assertEquals(0x7b7bb9, AssistModes.shown(0x101080, dark = true))
    }

    @Test fun names() {
        assertEquals("Boost", AssistModes.name(5))
        assertEquals("Level 23", AssistModes.name(23))
    }
}
