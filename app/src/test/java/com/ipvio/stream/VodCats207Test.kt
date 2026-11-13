package com.ipvio.stream

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** MR TV 2 (2.0.7): clean Movies and Series categories (United States first, Turkish series under Turkey, Adults last). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class VodCats207Test {
    private val data = File("/workspace/mrtv2-data")
    private val rawTag = Regex("""\[[A-Z]{2,8}]|^(VOD|SRS)\s*-""")

    @Before fun load() { LiveCats.use(LiveCats.parse(File("src/main/assets/mrtv2-categories.json").readText())) }

    private fun groups(names: List<String>, kind: Kind): LinkedHashMap<String, List<Item>> {
        val g = LinkedHashMap<String, List<Item>>()
        names.forEachIndexed { i, n -> g[n] = listOf(Item("$kind$i", kind, "T $i", null, "http://t/$i", null, n)) }
        return g
    }

    @Test fun usBlock_movies_asInTheMockup() {
        val names = listOf("VOD - TURKEY [TR]", "VOD - ACTION [FR]", "VOD - NETFLIX [MULTISUB]", "VOD - NEW ADDED [EN]", "VOD - ADULT +18",
            "VOD - KIDS [EN]", "VOD - ENGLISH 4K", "VOD - TOP 500 IMDB", "VOD - ACTION [EN]", "VOD - DISNEY+ KIDS", "VOD - APPLE+ KIDS", "VOD - ALBANIA [AL]")
        val secs = VodCats.sections(groups(names, Kind.MOVIE))
        assertEquals("US", secs.first().country.id)
        assertEquals("ADULT", secs.last().country.id)
        assertEquals(listOf("New added", "Netflix", "Apple TV+ Kids", "Disney+ Kids", "Action", "Top 500 IMDb", "4K", "Kids"), secs.first().rows.map { it.label })
        assertEquals(listOf("United States", "Albania", "France", "Turkey", "Adults"), secs.map { it.country.name })
        val flat = VodCats.flatten(secs, VodCats.initialExpanded(secs, null))
        assertEquals("H:US", flat[0])
        assertEquals("L:US|new", flat[1])
        assertEquals("VOD - NEW ADDED [EN]", flat[2])
        assertEquals("L:US|streaming", flat[3])
        // one-category countries are a single row
        assertTrue("VOD - ALBANIA [AL]" in flat)
        assertEquals("Netflix", VodCats.title("VOD - NETFLIX [MULTISUB]"))
        assertEquals("France · Action", VodCats.title("VOD - ACTION [FR]"))
        assertEquals("netflix", VodCats.info("VOD - NETFLIX [MULTISUB]").mark)
    }

    @Test fun turkishSeries_onlyUnderTurkey_neverInTheUsBlock() {
        val names = listOf("SRS - TURKISH SERIES SUB [EN]", "SRS - NETFLIX [MULTISUB]", "SRS - KIDS [EN]", "SRS - TURKISH SERIES [GR]",
            "SRS - TURKISH ALBANIAN SUB [ALB]", "SRS -  SOMALIA TURKISH SERIES [SO]", "مسلسلات تركيه مترجم", "4k\u00a0مسلسلات\u00a0تركية", "SRS - GREECE [GR]")
        val secs = VodCats.sections(groups(names, Kind.SERIES))
        val us = secs.first { it.country.id == "US" }
        assertTrue(us.rows.none { it.key.contains("TURKISH") })
        val tr = secs.first { it.country.id == "TR" }
        assertEquals(6, tr.rows.size)
        assertEquals("Turkey · English subtitles", VodCats.title("SRS - TURKISH SERIES SUB [EN]"))
        // a Turkish list the table does not know yet still goes to Turkey
        assertEquals("TR", VodCats.fallback("SRS - TURKISH DRAMA [DE]").country)
        // the Movies/Series page rows: United States first, so the first rows are never Turkish
        val ordered = VodCats.ordered(groups(names, Kind.SERIES)).keys.toList()
        assertEquals(listOf("SRS - NETFLIX [MULTISUB]", "SRS - KIDS [EN]"), ordered.take(2))
    }

    @Test fun fallback_parsesNewCategories() {
        val a = VodCats.info("VOD - NETFLIX [SE]")
        assertEquals("SE", a.country); assertEquals("streaming", a.section); assertEquals("Netflix", a.label)
        assertEquals("FR", VodCats.info("SRS - COMEDY NEW [FR]").country)
        assertEquals("ADULT", VodCats.info("VOD - XXX HOT").country)
        assertEquals("ARAB", VodCats.info("مسلسلات جديدة غريبة").country)
        assertEquals("US", VodCats.info("VOD - HORROR [EN]").country)
        assertEquals("Horror", VodCats.info("VOD - HORROR [EN]").label)
        assertEquals("WORLD", VodCats.info("Something else").country)
    }

    @Test fun hideMovieOrSeriesCountry() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        IgnoredGroups.init(ctx); IgnoredGroups.clear(ctx)
        val trS = Item("s1", Kind.SERIES, "Show", null, "u", null, "SRS - TURKISH SERIES SUB [EN]")
        val usS = Item("s2", Kind.SERIES, "Show 2", null, "u", null, "SRS - NETFLIX [MULTISUB]")
        val trM = Item("m1", Kind.MOVIE, "Film", null, "u", null, "VOD - TURKEY [TR]")
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey(Kind.SERIES, "TR"), true)
        assertEquals(listOf(usS, trM), IgnoredGroups.filter(listOf(trS, usS, trM)))
        // a Live TV country switch does not touch movies or series
        IgnoredGroups.clear(ctx)
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey("TR"), true)
        assertEquals(listOf(trS, usS, trM), IgnoredGroups.filter(listOf(trS, usS, trM)))
        IgnoredGroups.clear(ctx)
    }

    private fun panel(file: String): List<String> {
        val f = File(data, file)
        assumeTrue("panel export not on this machine", f.exists())
        val a = JSONArray(f.readText())
        return (0 until a.length()).map { a.getJSONObject(it).getString("category_name") }
    }

    @Test fun realPanel_everyCategoryInTheTable_cleanNames() {
        for ((file, kind, n) in listOf(Triple("vodcats.json", Kind.MOVIE, 143), Triple("seriescats.json", Kind.SERIES, 97))) {
            val names = panel(file)
            assertEquals(n, names.size)
            assertEquals("every $file category is in the table", emptyList<String>(), names.filter { !VodCats.known(it) })
            for (c in names) assertFalse("tag shown for $c", rawTag.containsMatchIn(VodCats.title(c)))
            val secs = VodCats.sections(groups(names, kind))
            assertEquals("US", secs.first().country.id)
            val mid = secs.drop(1).filter { it.country.id != "ADULT" }.map { it.country.name.lowercase() }
            assertEquals(mid.sorted(), mid)
            if (kind == Kind.MOVIE) {
                assertEquals("ADULT", secs.last().country.id)
                assertEquals(18, secs.first().rows.size)
            } else {
                assertEquals(11, secs.first().rows.size)
                assertTrue(secs.first().rows.none { it.label.contains("Turkish", true) })
            }
            if (File("/tmp/vodcats-dump").exists()) for (s in secs) println(kind.name + " " + s.country.name + ": " + s.rows.joinToString(" | ") { it.section + ":" + it.label })
        }
    }
}
