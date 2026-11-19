package com.ipvio.stream

import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * MR TV 2 (2.0.10): adult titles only out of "Recently added" and watch history; search and the Adults country switch as
 * before 2.0.9; adult categories survive the language filter; with a PIN, Hide locks adult titles instead of removing them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Release2010Test {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val table = File("src/main/assets/mrtv2-categories.json")
    private val data = File("/workspace/mrtv2-data")
    private val acct = XtreamLogic.Acct("http://panel.invalid", "u", "p")

    private val list = listOf(
        Item("n0", Kind.MOVIE, "Old Movie (1990)", null, "http://h/movie/u/p/10.mp4", null, "VOD - ACTION [EN]"),
        Item("a1", Kind.LIVE, "XX: Hot Channel", null, "http://h/live/u/p/1.ts", null, "FOR ADULTS"),
        Item("a2", Kind.MOVIE, "Hot Movie (2020)", null, "http://h/movie/u/p/2.mp4", null, "VOD - ADULT +18"),
        Item("a3", Kind.MOVIE, "XXX Night (2021)", null, "http://h/movie/u/p/3.mp4", null, "VOD - ACTION [EN]"),
        Item("n1", Kind.MOVIE, "Hot Shots (1991)", null, "http://h/movie/u/p/4.mp4", null, "VOD - ACTION [EN]"),
        Item("n2", Kind.LIVE, "USA - USA NETWORK HD", null, "http://h/live/u/p/5.ts", null, "|NA| USA GENERAL")
    )

    @Before fun setUp() {
        LiveCats.use(LiveCats.parse(table.readText()))
        Parental.init(ctx); Parental.clearPin(ctx); Parental.setHide(ctx, false)
    }

    @After fun tearDown() { Parental.clearPin(ctx); Parental.setHide(ctx, false) }

    // ───── 1. Recently added and watch history never show adult titles (the rows stay) ─────

    @Test fun recentlyAdded_excludesAdults_rowStays() {
        val movies = list.filter { it.kind == Kind.MOVIE }
        assertEquals(listOf("n1", "n0"), AdultContent.recentlyAdded(movies).map { it.id })
        assertEquals(listOf("n1"), AdultContent.recentlyAdded(movies, 1).map { it.id })
        // also with Hide off / no PIN and with Hide on + PIN
        Parental.setHide(ctx, true); Parental.setPin(ctx, "4321")
        assertEquals(listOf("n1", "n0"), AdultContent.recentlyAdded(movies).map { it.id })
    }

    @Test fun history_excludesAdults() {
        val byId = list.associateBy { it.id }
        val ids = listOf("a2", "n1", "a1", "n2", "gone", "a3")
        assertEquals(listOf("n1", "n2"), AdultContent.history(ids, byId).map { it.id })
        assertEquals(listOf("n2"), AdultContent.history(ids, byId, setOf("n1")).map { it.id })
        Parental.setHide(ctx, true); Parental.setPin(ctx, "4321"); Parental.unlockSession(ctx, "4321")
        assertEquals("not even after the PIN", listOf("n1", "n2"), AdultContent.history(ids, byId).map { it.id })
    }

    // ───── 2. search as before 2.0.9 ─────

    @Test fun search_includesAdults_whenNotHidden() {
        val all = AdultContent.unlessLocked(list)
        assertSame(list, all)
        val idx = SearchCache.build(all)
        assertSame(idx, SearchCache.build(all))
        val (m, _, live) = idx.find("hot")
        assertTrue(m.any { it.id == "a2" }); assertTrue(m.any { it.id == "n1" })
        assertTrue(live.any { it.id == "a1" })
        assertTrue(idx.byId.containsKey("a2"))
    }

    @Test fun search_leavesOutPinLockedAdults_untilUnlocked() {
        Parental.setHide(ctx, true); Parental.setPin(ctx, "4321")
        val locked = AdultContent.unlessLocked(list)
        assertEquals(listOf("n0", "n1", "n2"), locked.map { it.id })
        assertSame("same list object (search keeps its index)", locked, AdultContent.unlessLocked(list))
        assertTrue(Parental.unlockSession(ctx, "4321"))
        assertSame(list, AdultContent.unlessLocked(list))
    }

    @Test fun adultsCountrySwitch_needsNoPinAnymore() {
        val src = File("src/main/java/com/ipvio/stream/SettingsHub.kt").readText()
        assertFalse(src.contains("AdultSwitchPin")); assertFalse(src.contains("adultSwitchNeedsPin"))
        IgnoredGroups.init(ctx); IgnoredGroups.clear(ctx)
        assertFalse("nothing hidden by default", IgnoredGroups.isIgnored(list[1]))
        assertFalse(IgnoredGroups.isIgnored(list[2]))
    }

    // ───── 3. the language filter never drops adult categories ─────

    private fun m3u(): String = "#EXTM3U\n" + listOf(
        XtreamLogic.liveEntry(acct, mapOf("stream_id" to "1", "name" to "XX: Hot One", "category_id" to "a"), mapOf("a" to "FOR ADULTS"))!!,
        XtreamLogic.liveEntry(acct, mapOf("stream_id" to "2", "name" to "XX: Hot Two", "category_id" to "a"), mapOf("a" to "FOR ADULTS"))!!,
        XtreamLogic.liveEntry(acct, mapOf("stream_id" to "3", "name" to "TR: Kanal D", "category_id" to "t"), mapOf("t" to "|TR| ULUSAL"))!!,
        XtreamLogic.liveEntry(acct, mapOf("stream_id" to "4", "name" to "USA - HBO (EAST) HD", "category_id" to "u"), mapOf("u" to "|NA| USA MOVIES"))!!,
        "#EXTINF:-1 group-title=\"VOD - ADULT +18\",Hot Movie (2020)\nhttp://h/movie/u/p/9.mp4"
    ).joinToString("\n")

    @Test fun languageFilter_keepsAdults() {
        val full = M3uParser.parseLines(m3u().lineSequence())
        assertEquals(5, full.items.size)
        val en = full.items.first { it.title.contains("HBO") }.lang
        val hidden = full.counts.keys - en
        assertTrue("the adult channels are of a hidden language", full.items.first { it.group == "FOR ADULTS" }.lang in hidden)
        val p = M3uParser.parseLines(m3u().lineSequence(), hidden)
        val ids = p.items.map { it.title }
        assertTrue(ids.toString(), p.items.count { it.group == "FOR ADULTS" } == 2)
        assertTrue(ids.toString(), p.items.any { it.group == "VOD - ADULT +18" })
        assertTrue("other hidden languages still dropped", p.items.none { it.group == "|TR| ULUSAL" } || en == full.items.first { it.group == "|TR| ULUSAL" }.lang)
        // the cache written with that selection reads them back
        val out = ByteArrayOutputStream()
        PlaylistCacheIO.write(out, "http://a", p.items, emptyList(), emptyMap(), p.counts, p.bytes, hidden)
        val back = PlaylistCacheIO.read(ByteArrayInputStream(out.toByteArray()), "http://a", hidden)!!
        assertEquals(p.items.map { it.id }.toSet(), back.items.map { it.id }.toSet())
        assertFalse(back.stale)
        assertEquals(7, PlaylistCacheIO.VERSION)
    }

    @Test fun languageFilter_wholeCacheKeepsAdults() {
        // a cache with the whole list read with a language selection: adult entries stay, other hidden ones go
        val full = M3uParser.parseLines(m3u().lineSequence())
        val en = full.items.first { it.title.contains("HBO") }.lang
        val out = ByteArrayOutputStream()
        PlaylistCacheIO.write(out, "http://a", full.items, emptyList(), emptyMap())
        val back = PlaylistCacheIO.read(ByteArrayInputStream(out.toByteArray()), "http://a", full.counts.keys - en)!!
        assertEquals(2, back.items.count { it.group == "FOR ADULTS" })
        assertTrue(back.items.any { it.group == "VOD - ADULT +18" })
        assertTrue(back.items.any { it.title.contains("HBO") })
    }

    /** The saved panel export (when it is on the machine): with only English picked, all 187 FOR ADULTS channels load. */
    @Test fun snapshot_englishOnly_keepsAllAdultChannels() {
        val fc = File(data, "livecats.json"); val fs = File(data, "livestreams.json")
        if (!fc.exists() || !fs.exists()) return
        val ca = JSONArray(fc.readText())
        val cats = (0 until ca.length()).associate { ca.getJSONObject(it).let { o -> o.getString("category_id") to o.getString("category_name") } }
        val sa = JSONArray(fs.readText())
        val sb = StringBuilder("#EXTM3U\n")
        for (i in 0 until sa.length()) {
            val o = sa.getJSONObject(i)
            val f = mapOf("stream_id" to o.optString("stream_id"), "name" to o.optString("name"), "category_id" to o.optString("category_id"))
            XtreamLogic.liveEntry(acct, f, cats)?.let { sb.append(it).append('\n') }
        }
        val full = M3uParser.parseLines(sb.lineSequence())
        val adultsAll = full.items.count { it.group == "FOR ADULTS" }
        if (adultsAll == 0) return
        val pre = LoadLogic.systemPreselect(full.counts, "en")
        assertTrue("adult channels carry no English tag", full.items.filter { it.group == "FOR ADULTS" }.all { it.lang !in pre })
        assertEquals(187, adultsAll)
        val p = M3uParser.parseLines(sb.lineSequence(), full.counts.keys - pre)
        assertEquals(adultsAll, p.items.count { it.group == "FOR ADULTS" })
        assertTrue(p.items.size < full.items.size)
    }

    // ───── 4. PIN: lock instead of hide ─────

    @Test fun hideWithoutPin_removesAdults_asBefore() {
        Parental.setHide(ctx, true)
        val shown = PlaylistStore.shownOf(list)
        assertTrue(shown.none { it.id == "a1" || it.id == "a2" })
        assertTrue(shown.any { it.id == "n2" })
        assertFalse(Parental.adultLocked)
    }

    @Test fun pinLockedAdults_inAdultsCategory_unlockAfterPin() {
        Parental.setHide(ctx, true); Parental.setPin(ctx, "4321")
        val shown = PlaylistStore.shownOf(list)
        assertEquals("adult titles stay in the list (their Adults category), locked", list.map { it.id }, shown.map { it.id })
        assertTrue(Parental.adultLocked)
        assertEquals(LiveCats.ADULT, LiveCats.info("FOR ADULTS").country)
        assertEquals(VodCats.ADULT, VodCats.info("VOD - ADULT +18").country)
        assertFalse(Parental.unlockSession(ctx, "0000"))
        assertTrue(Parental.adultLocked)
        assertTrue(Parental.unlockSession(ctx, "4321"))
        assertFalse(Parental.adultLocked)
        assertEquals(list.map { it.id }, PlaylistStore.shownOf(list).map { it.id })
        // a new app start / profile switch locks again
        Parental.init(ctx)
        assertTrue(Parental.adultLocked)
    }

    @Test fun noPin_hideOff_adultsShowNormally() {
        assertEquals(list.map { it.id }, PlaylistStore.shownOf(list).map { it.id })
        assertFalse(Parental.adultLocked)
        assertSame(list, AdultContent.unlessLocked(list))
    }

    // ───── 5. (Ryan, Nov 18) only Recently added and history drop adult titles; the other home rows use the shown list ─────

    @Test fun home_otherRowsKeepAdults_onlyRecentlyAddedDropsThem() {
        val h = buildHome(list, false, emptySet())
        assertTrue("movies (top rated, big picture, categories) keep adults", h.movies.any { it.id == "a2" } && h.movies.any { it.id == "a3" })
        assertTrue("Live TV row keeps adults", h.live.any { it.id == "a1" })
        assertTrue("Adults category on home stays", h.movieG.values.any { l -> l.any { it.id == "a2" } })
        assertTrue(h.byId.containsKey("a2"))
        assertTrue(h.moviesNew.none { AdultContent.isAdult(it) })
        assertEquals(listOf("n1", "n0"), AdultContent.recentlyAdded(h.moviesNew).map { it.id })
        val src = File("src/main/java/com/ipvio/stream/HomeScreen.kt").readText()
        for (gone in listOf("favLiveC", "liveC", "cleanG", "adultIds", "moviesC", "seriesC"))
            assertFalse("no unconditional adult strip ($gone)", Regex("\\b$gone\\b").containsMatchIn(src))
    }

    @Test fun home_withHideNoPin_rowsGetNoAdults_viaShownList() {
        Parental.setHide(ctx, true)
        val h = buildHome(PlaylistStore.shownOf(list), false, emptySet())
        assertTrue(h.movies.none { it.id == "a2" }); assertTrue(h.live.none { it.id == "a1" })
    }
}
