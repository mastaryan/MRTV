package com.ipvio.stream

import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/**
 * MR TV 2 (2.0.9): live channels stay live (no more "|NA| USA MOVIES" → movies), the former International sports/4K
 * categories, adult titles out of search, the Adults switch PIN, bye weeks and the news card chips.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Release209Test {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val table = File("src/main/assets/mrtv2-categories.json")
    private val data = File("/workspace/mrtv2-data")
    private val acct = XtreamLogic.Acct("http://panel.invalid", "u", "p")

    @Before fun setUp() { LiveCats.use(LiveCats.parse(table.readText())) }

    private fun xtreamLive(id: Int, name: String, group: String): String =
        XtreamLogic.liveEntry(acct, mapOf("stream_id" to id.toString(), "name" to name, "category_id" to "c"), mapOf("c" to group))!!

    // ───── 1. live channels are never movies or series because of their category name ─────

    @Test fun xtreamLiveChannels_inMovieCategories_stayLive() {
        val groups = listOf("|NA| USA MOVIES", "|UK| MOVIES", "|IT| CINEMA", "|DE| SKY FILM UND SERIE", "|EU| FRANCE CINEMA",
            "|EU| LE MEILLEUR DES FILMS", "|ES| CINEMA", "|PL| FILMOWE", "|NL| FILMS EN SERIES", "|PT| FILMES E SÉRIES",
            "|ALB| MOVIES", "|AR| HOME CINEMA", "|AR| KTV MOVIES", "|AR| SHAHID. CINEMA", "|AR| STARZ MOVIES")
        val names = listOf("USA - HBO (EAST) HD", "USA - CINEMAX (WEST) HD", "USA - SHOWTIME 2 (EAST) HD", "USA - STARZ ENCORE (EAST) HD",
            "USA - EPIX HD", "USA - FX HD", "USA - TCM (EAST) HD", "Channel S01E02 Marathon")
        var id = 1
        val m3u = "#EXTM3U\n" + groups.flatMap { g -> names.map { xtreamLive(id++, it, g) } }.joinToString("\n")
        val items = M3uParser.parse(m3u)
        assertEquals(groups.size * names.size, items.size)
        assertTrue("every Xtream live channel stays live", items.all { it.kind == Kind.LIVE })
        val hbo = items.filter { it.group == "|NA| USA MOVIES" }
        assertEquals("USA - HBO (EAST) HD", hbo[0].title)               // live name kept (East/West not cut)
        assertEquals("US", LiveCats.info("|NA| USA MOVIES").country)
    }

    @Test fun realVodDetection_stillWorks() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="Filme",Matrix (1999)
            http://h/movie/u/p/2.mp4
            #EXTINF:-1 group-title="Anything",Heat (1995)
            http://h/x/heat.mkv
            #EXTINF:-1 group-title="Old",Alien (1979)
            http://h/x/alien.avi?token=1
            #EXTINF:-1 group-title="VOD | Action",Ronin (1998)
            http://h/vod/ronin
            #EXTINF:-1 group-title="Serien",Lost S01E02
            http://h/series/u/p/9.mp4
            #EXTINF:-1 group-title="USA MOVIES",HBO HD
            http://h/u/p/12345
            #EXTINF:-1 group-title="Cinema",Kino Live
            http://h/stream/kino.m3u8
            #EXTINF:-1 group-title="Movies 24/7",Bond 24/7
            http://h/stream/bond.ts?x=1
        """.trimIndent()
        val k = M3uParser.parse(m3u).associate { it.title.substringBefore(" (") to it.kind }
        assertEquals(Kind.MOVIE, k["Matrix"]); assertEquals(Kind.MOVIE, k["Heat"]); assertEquals(Kind.MOVIE, k["Alien"])
        assertEquals("category guess still works for addresses that are not live", Kind.MOVIE, k["Ronin"])
        assertTrue(k.entries.any { it.key.startsWith("Lost") && it.value == Kind.SERIES })
        assertEquals(Kind.LIVE, k["HBO HD"]); assertEquals(Kind.LIVE, k["Kino Live"]); assertEquals(Kind.LIVE, k["Bond 24/7"])
    }

    @Test fun isLiveUrl() {
        assertTrue(M3uParser.isLiveUrl("http://h:8080/live/u/p/1.ts"))
        assertTrue(M3uParser.isLiveUrl("http://h/u/p/123"))
        assertTrue(M3uParser.isLiveUrl("https://h/a/b.m3u8?t=1"))
        assertFalse(M3uParser.isLiveUrl("http://h/movie/u/p/1.ts"))
        assertFalse(M3uParser.isLiveUrl("http://h/series/u/p/1.ts"))
        assertFalse(M3uParser.isLiveUrl("http://h/live/x.mp4"))
        assertFalse(M3uParser.isLiveUrl("http://h/vod/ronin"))
    }

    /** The saved panel export (when it is on the machine): every live channel stays live, nothing is lost. */
    @Test fun snapshot_everyLiveChannelStaysLive_andCountsMatch() {
        val fc = File(data, "livecats.json"); val fs = File(data, "livestreams.json")
        if (!fc.exists() || !fs.exists()) return
        val ca = JSONArray(fc.readText())
        val cats = (0 until ca.length()).associate { ca.getJSONObject(it).let { o -> o.getString("category_id") to o.getString("category_name") } }
        val sa = JSONArray(fs.readText())
        val sb = StringBuilder("#EXTM3U\n")
        var expected = 0
        for (i in 0 until sa.length()) {
            val o = sa.getJSONObject(i)
            val f = mapOf("stream_id" to o.optString("stream_id"), "name" to o.optString("name"), "category_id" to o.optString("category_id"))
            val e = XtreamLogic.liveEntry(acct, f, cats) ?: continue
            val n = XtreamLogic.name(o.optString("name")).trim()
            if (n.startsWith("***") || n.startsWith("---") || n.startsWith("===") || n.startsWith("###") || n.startsWith("___")) continue
            expected++
            sb.append(e).append('\n')
        }
        val items = M3uParser.parse(sb.toString())
        val kinds = items.groupingBy { it.kind }.eachCount()
        assertEquals("no live channel became a movie", 0, kinds[Kind.MOVIE] ?: 0)
        assertEquals("no live channel became a series", 0, kinds[Kind.SERIES] ?: 0)
        assertEquals("every live channel is there", expected, kinds[Kind.LIVE] ?: 0)
        val usMovies = items.filter { it.group == "|NA| USA MOVIES" }
        assertTrue(usMovies.size >= 100)
        for (want in listOf("HBO", "CINEMAX", "SHOWTIME", "STARZ", "EPIX", "FX", "TCM"))
            assertTrue(want, usMovies.any { it.title.contains(want) && it.kind == Kind.LIVE })
        assertTrue(usMovies.all { LiveCats.info(it.group).country == "US" })
        // the former International groups are no longer hidden by the International switch
        for (g in listOf("4K UHD", "4K UHD RELAX", "FORMULA 1 + MOTO GP", "WORLD CRICKET"))
            assertTrue(g, items.any { it.group == g } && LiveCats.info(g).country != "WORLD")
    }

    // ───── 2. former International categories ─────

    @Test fun formerInternationalGroups_areUnitedStates_andTableVersionRaised() {
        for (g in listOf("4K UHD", "4K UHD RELAX", "FORMULA 1 + MOTO GP", "WORLD CRICKET")) assertEquals(g, "US", LiveCats.info(g).country)
        assertEquals("sports", LiveCats.info("FORMULA 1 + MOTO GP").topic)
        assertEquals("sports", LiveCats.info("WORLD CRICKET").topic)
        assertTrue(LiveCats.parse(table.readText()).version >= 2)
    }

    // ───── cache from an older parser is parsed again ─────

    @Test fun oldCache_isStale_newCacheIsNot() {
        val item = Item("1", Kind.LIVE, "A", null, "http://h/live/u/p/1.ts", null, "G")
        val out = ByteArrayOutputStream()
        PlaylistCacheIO.write(out, "http://a", listOf(item), emptyList(), emptyMap())
        val now = PlaylistCacheIO.readHeader(ByteArrayInputStream(out.toByteArray()), "http://a")!!
        assertFalse(now.stale)
        // the same file with version 5 (written by 2.0.8) is still read, but counts as stale
        val bytes = out.toByteArray().also { b -> val v = ByteArrayOutputStream(); DataOutputStream(v).writeInt(5); v.toByteArray().copyInto(b) }
        val old = PlaylistCacheIO.read(ByteArrayInputStream(bytes), "http://a", emptySet())!!
        assertTrue(old.stale)
        assertEquals(1, old.items.size)
    }

    // ───── 3. adult titles never in search ─────

    @Test fun adultTitles_neverInSearch_butStayInThePlaylist() {
        val l = listOf(
            Item("a1", Kind.LIVE, "Hot Channel", null, "http://h/live/u/p/1.ts", null, "FOR ADULTS"),
            Item("a2", Kind.MOVIE, "Hot Movie (2020)", null, "http://h/movie/u/p/2.mp4", null, "VOD - ADULT +18"),
            Item("a3", Kind.MOVIE, "XXX Night (2021)", null, "http://h/movie/u/p/3.mp4", null, "VOD - ACTION [EN]"),
            Item("n1", Kind.MOVIE, "Hot Shots (1991)", null, "http://h/movie/u/p/4.mp4", null, "VOD - ACTION [EN]"),
            Item("n2", Kind.LIVE, "USA - USA NETWORK HD", null, "http://h/live/u/p/5.ts", null, "|NA| USA GENERAL")
        )
        assertEquals(listOf("n1", "n2"), AdultContent.strip(l).map { it.id })
        val idx = SearchCache.build(l)
        assertSame("cached for the same list", idx, SearchCache.build(l))
        val (m, _, live) = idx.find("hot")
        assertEquals(listOf("n1"), m.map { it.id })
        assertTrue(live.none { it.id == "a1" })
        assertFalse(idx.byId.containsKey("a2"))
        assertEquals(5, l.size)
    }

    // ───── 4. the Adults switch needs the PIN when one is set ─────

    @Test fun adultsSwitch_needsPin_onlyWhenPinSet() {
        Parental.init(ctx); Parental.clearPin(ctx)
        assertFalse(Parental.adultSwitchNeedsPin("ADULT"))
        Parental.setPin(ctx, "4321")
        assertTrue(Parental.adultSwitchNeedsPin("ADULT"))
        assertFalse(Parental.adultSwitchNeedsPin("US"))
        assertFalse(Parental.verify(ctx, "0000"))
        assertTrue(Parental.verify(ctx, "4321"))
        Parental.clearPin(ctx)
        assertFalse(Parental.adultSwitchNeedsPin("ADULT"))
    }

    // ───── 5. small fixes ─────

    @Test fun fantasyByeWeek_showsDashes() {
        fun player(id: Long, proj: Double?, act: Double?) = JSONObject().put("player", JSONObject().put("id", id).put("defaultPositionId", 2).put("stats", JSONArray().apply {
            if (proj != null) put(JSONObject().put("seasonId", 2026).put("scoringPeriodId", 9).put("statSplitTypeId", 1).put("statSourceId", 1).put("appliedTotal", proj))
            if (act != null) put(JSONObject().put("seasonId", 2026).put("scoringPeriodId", 9).put("statSplitTypeId", 1).put("statSourceId", 0).put("appliedTotal", act))
        }))
        val o = JSONObject().put("players", JSONArray().put(player(1, 0.0, 0.0)).put(player(2, 0.0, null)).put(player(3, 12.5, 0.0)).put(player(4, 0.0, 3.2)))
        val t = SportFantasy.parseNfl(o, 2026, 9, 8)!!
        assertEquals("–", SportFantasy.fmt(t.byId["1"]!!.proj)); assertEquals("–", SportFantasy.fmt(t.byId["1"]!!.actual))
        assertEquals("–", SportFantasy.fmt(t.byId["2"]!!.proj))
        assertEquals("12.5", SportFantasy.fmt(t.byId["3"]!!.proj)); assertEquals("0.0", SportFantasy.fmt(t.byId["3"]!!.actual))
        assertEquals("3.2", SportFantasy.fmt(t.byId["4"]!!.actual))
    }

    @Test fun newsCardChips_neverMoreThanFour() {
        assertEquals(listOf("A", "B", "C"), NewsLogic.chipLabels(listOf("A", "B", "C")))
        assertEquals(listOf("A", "B", "C", "+2"), NewsLogic.chipLabels(listOf("A", "B", "C", "D", "E")))
    }
}
