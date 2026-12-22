package io.github.pr0zak.avinoxsync.suspension

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CatalogTest {

    private val text = File("../../web/suspension-catalog.json").readText()
    private val cat = Catalog.parse(text)

    /** The PL Carbon Pro entry holds exactly what the app had built in before the catalog. */
    @Test
    fun pl_carbon_pro_matches_the_old_built_in_values() {
        val bike = cat.defaultBike
        assertEquals("pl-carbon-pro", bike.id)
        val fork = cat.fork(bike.fork)!!
        val shock = cat.shock(bike.shock)!!
        assertEquals(listOf("hsc" to 8, "lsc" to 16, "hsr" to 8, "lsr" to 16), fork.adjusters.map { it.id to it.max })
        assertEquals(listOf("lsc" to 10, "lsr" to 14), shock.adjusters.map { it.id to it.max })
        assertEquals("lsc", fork.adjuster("hsc")!!.partner)
        assertEquals(5, fork.adjuster("hsc")!!.start); assertEquals(10, fork.adjuster("lsc")!!.start)
        assertEquals(5, shock.adjuster("lsc")!!.start)
        assertEquals(Sag(17.5, 160.0, 1, 50, 130, 1.0, fork.sag.what, fork.sag.how), fork.sag)
        assertEquals(Sag(28.5, 55.0, 5, 100, 320, 0.5, shock.sag.what, shock.sag.how), shock.sag)
        assertEquals(listOf("OPEN", "FIRM"), shock.lever!!.positions)

        // The old WEIGHT_TABLE, split into the fork's and the shock's charts.
        val old = listOf(
            listOf(120, 130, 71, 9, 8, 135, 9), listOf(130, 140, 76, 8, 7, 145, 8), listOf(140, 150, 81, 7, 7, 155, 8),
            listOf(150, 160, 85, 7, 6, 165, 7), listOf(160, 170, 90, 7, 6, 175, 7), listOf(170, 180, 95, 7, 5, 185, 7),
            listOf(180, 190, 99, 6, 4, 195, 6), listOf(190, 200, 104, 5, 4, 205, 6), listOf(200, 210, 109, 4, 3, 215, 5),
            listOf(210, 220, 113, 3, 2, 225, 4), listOf(220, 230, 115, 3, 1, 235, 4), listOf(230, 240, 117, 2, 0, 245, 3),
            listOf(240, 260, 120, 1, 0, 260, 2),
        )
        assertEquals(old.map { ChartRow(it[0], it[1], it[2], mapOf("lsr" to it[3], "hsr" to it[4])) }, fork.chart)
        assertEquals(old.map { ChartRow(it[0], it[1], it[5], mapOf("lsr" to it[6])) }, shock.chart)
    }

    @Test
    fun chart_rows_outside_the_range_use_the_nearest_end() {
        val fork = cat.fork(cat.defaultBike.fork)!!
        assertEquals(71, fork.chartRow(100)!!.psi)
        assertEquals(99, fork.chartRow(180)!!.psi)
        assertEquals(120, fork.chartRow(300)!!.psi)
    }

    @Test
    fun every_bike_names_parts_that_exist() {
        for (b in cat.bikes) { assertNotNull(cat.fork(b.fork)); assertNotNull(cat.shock(b.shock)) }
    }

    @Test
    fun a_bike_with_an_unknown_part_is_refused() {
        val bad = text.replace("\"fork\": \"fox36-factory-gripx2\"", "\"fork\": \"nope\"")
        assertThrows(IllegalArgumentException::class.java) { Catalog.parse(bad) }
    }

    @Test
    fun the_picker_lists_the_bikes_own_part_first_and_only_parts_in_its_sizes() {
        for (b in cat.bikes) {
            val forks = cat.forksFor(b); val shocks = cat.shocksFor(b)
            assertEquals(b.fork, forks.first().id); assertEquals(b.shock, shocks.first().id)
            assertEquals(forks.size, forks.map { it.id }.toSet().size)
            for (f in forks.drop(1)) { assertTrue(f.id, f.startTravel!! in Catalog.FORK_TRAVEL); assertTrue(f.id, f.drawing == Drawing.Fork) }
            assertEquals(55.0, b.strokeMm!!, 0.0)
            assertEquals(20, shocks.size)
            for (id in b.fitNotes.keys) assertNotNull(id, cat.shock(id))
        }
        val ids = cat.forksFor(cat.defaultBike).map { it.id }
        assertTrue("rs-zeb-rc2-2027" in ids && "rs-lyrik-rc2-2026" in ids && "mz-z1-rail" in ids)
        assertTrue(ids.none { it.startsWith("fox40") || it.startsWith("rs-pike") || it.startsWith("fox34sl") })
    }

    /** The screens draw a pair as one dial only when one is inside the other. */
    @Test
    fun a_dial_and_its_partner_name_each_other() {
        for (p in cat.forks + cat.shocks) for (a in p.adjusters) a.partner?.let { assertEquals(p.id, a.id, p.adjuster(it)!!.partner) }
        for (p in cat.forks + cat.shocks) assertTrue(p.name, p.name.substringBefore(' ') in setOf("FOX", "Marzocchi", "RockShox"))
    }
}
