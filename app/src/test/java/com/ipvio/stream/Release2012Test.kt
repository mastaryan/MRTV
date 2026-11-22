package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * MR TV 2 (2.0.12): left-menu Adults entry — visibility (Hide / PIN), grouping of live and VOD,
 * and menu placement after Live TV. The Adults category itself stays last in the Live TV list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Release2012Test {

    @Before fun setUp() {
        val f = File("src/main/assets/mrtv2-categories.json")
        if (f.exists()) LiveCats.use(LiveCats.parse(f.readText()))
    }

    private fun live(title: String, group: String = "FOR ADULTS", id: String = title) =
        Item(id, Kind.LIVE, title, null, "http://h/live/u/p/$id.ts", null, group)
    private fun movie(title: String, group: String = "VOD - ADULT +18", id: String = title) =
        Item(id, Kind.MOVIE, title, null, "http://h/movie/u/p/$id.mp4", null, group)
    private fun series(title: String, group: String = "SERIES - ADULT", id: String = title) =
        Item(id, Kind.SERIES, title, null, "http://h/series/u/p/$id", null, group)

    @Test fun menu_adultsSitsUnderFavorites_alsoForSavedOrders() {
        assertEquals(13, MenuLogic.COUNT)
        assertEquals(MenuLogic.COUNT, MENU_LABELS.size)
        val d = MenuLogic.parseOrder(null)
        assertEquals(d.indexOf(MenuLogic.FAVS) + 1, d.indexOf(MenuLogic.ADULTS))
        val saved = MenuLogic.parseOrder("0,3,1,2,10,6,7,8,9,4,5")
        assertEquals(listOf(0, 3, 1, 2, 10, 11, 6, 7, 12, 8, 9, 4, 5), saved)
        assertEquals("Adults", Lang.tr(MENU_LABELS[MenuLogic.ADULTS]))
        assertFalse(MenuLogic.ADULTS in MenuLogic.parseHidden(MenuLogic.DEFAULT_HIDDEN))
    }

    @Test fun showEntry_hideAndPinRules() {
        // The Adults row and 18+ item stay visible whenever adult titles exist, even if Hide is on.
        assertTrue(AdultsLogic.showEntry(hideAdult = false, pinSet = false, hasAdults = true))
        assertTrue(AdultsLogic.showEntry(hideAdult = false, pinSet = true, hasAdults = true))
        assertTrue(AdultsLogic.showEntry(hideAdult = true, pinSet = false, hasAdults = true))
        assertTrue(AdultsLogic.showEntry(hideAdult = true, pinSet = true, hasAdults = true))
        assertFalse(AdultsLogic.showEntry(hideAdult = false, pinSet = false, hasAdults = false))
        assertFalse(AdultsLogic.showEntry(hideAdult = true, pinSet = true, hasAdults = false))
        assertTrue(AdultsLogic.showLiveRow(true))
        assertFalse(AdultsLogic.showLiveRow(false))
        assertTrue(AdultsLogic.needsUnlock(true))
        assertFalse(AdultsLogic.needsUnlock(false))
    }

    @Test fun defaultHide_offForNewInstall_keepsExisting() {
        assertTrue("new install starts hidden", AdultsLogic.defaultHideAdult(false, false, false))
        assertTrue("existing install without a PIN stays hidden", AdultsLogic.defaultHideAdult(false, false, true))
        assertTrue("saved Hide=Yes is kept when a PIN is set", AdultsLogic.defaultHideAdult(true, true, true, pinSet = true))
        assertTrue("saved Hide=No is forced on when no PIN is set", AdultsLogic.defaultHideAdult(true, false, false))
        assertFalse("saved Hide=No is kept when a PIN is set", AdultsLogic.defaultHideAdult(true, false, true, pinSet = true))
        assertTrue(AdultsLogic.revealNeedsPin(false))
        assertFalse(AdultsLogic.revealNeedsPin(true))
    }

    @Test fun railIds_alwaysPutsAdultsUnderFavorites() {
        val hidden = listOf(MenuLogic.SEARCH, MenuLogic.EPG, MenuLogic.ADULTS)
        val ids = MenuLogic.railIds(MenuLogic.DEFAULT_ORDER, hidden)
        assertTrue(MenuLogic.ADULTS in ids)
        assertEquals(MenuLogic.FAVS, ids[ids.indexOf(MenuLogic.ADULTS) - 1])
        val bare = MenuLogic.railIds(listOf(MenuLogic.HOME, MenuLogic.SETTINGS), emptyList())
        assertEquals(listOf(MenuLogic.HOME, MenuLogic.SETTINGS, MenuLogic.ADULTS), bare)
    }

    @Test fun sections_collectsLiveAndVod_skipsOtherChannels() {
        val items = listOf(
            live("USA - CNN HD", "|NA| USA NEWS", "cnn"),
            live("XX: Hot Channel", "FOR ADULTS", "xx1"),
            live("XX: Other Channel", "FOR ADULTS", "xx2"),
            movie("A Film", "VOD - ACTION", "m1"),
            movie("Adult Film", "VOD - ADULT +18", "m2"),
            series("Adult Show", "SERIES - ADULT", "s1")
        )
        val s = AdultsLogic.sections(items)
        assertEquals(listOf("XX: Hot Channel", "XX: Other Channel"), s.liveAll.map { it.title })
        assertEquals(setOf("FOR ADULTS"), s.live.keys)
        assertEquals(listOf("Adult Film"), s.movies["VOD - ADULT +18"]!!.map { it.title })
        assertEquals(listOf("Adult Show"), s.series["SERIES - ADULT"]!!.map { it.title })
        assertTrue(s.liveAll.all { AdultContent.isAdult(it) })
        // Live TV category list still puts Adults last (unchanged)
        val groups = items.filter { it.kind == Kind.LIVE }.groupBy { it.group }
        val secs = LiveCats.sections(groups, emptyMap())
        assertEquals("ADULT", secs.last().country.id)
        assertEquals("Adults", secs.last().country.name)
        assertEquals(2, secs.last().total)
    }

    @Test fun realProviderCategory_mapsToAdults() {
        val info = LiveCats.info("FOR ADULTS")
        assertEquals(LiveCats.ADULT, info.country)
        assertEquals("Adults", LiveCats.country(info.country).name)
        val data = File("/workspace/mrtv2-data/livecats.json")
        if (!data.exists()) return
        val text = data.readText()
        assertTrue("real list has FOR ADULTS", text.contains("\"FOR ADULTS\""))
        assertTrue(text.contains("\"category_id\":\"904\"") || text.contains("\"category_id\": \"904\""))
    }

    @Test fun homeAndSidebarWireTheNewTab() {
        val home = File("src/main/java/com/ipvio/stream/HomeScreen.kt").readText()
        assertTrue(home.contains("tab == MenuLogic.ADULTS -> AdultsScreen"))
        val side = File("src/main/java/com/ipvio/stream/Sidebar.kt").readText()
        assertTrue(side.contains("12 -> {"))
        assertTrue(side.contains("MenuLogic.railIds"))
        assertTrue(side.contains("nav-adults"))
    }

    @Test fun unlockWarning_namesTheHideSetting() {
        assertTrue(AdultGate.WARN_BODY.contains("Inhalte für Erwachsene ausblenden"))
        assertEquals("Hide adult content", Lang.tr("Inhalte für Erwachsene ausblenden"))
    }
}
