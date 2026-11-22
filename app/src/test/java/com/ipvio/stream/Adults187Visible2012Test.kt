package com.ipvio.stream

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Regression for Ryan's Z Fold 7 report on the 2.0.12 dd66098 build:
 * Settings › Countries in Live TV counts 187 Adults (toggle On), Hide adult = No, PIN set,
 * but the Live TV category list (United States expanded, ending at WNBA) has no Adults row
 * and no 18+ item in the left rail. Global search "xxx" only lists 13 Live TV titles.
 *
 * The 13 is a search-query artifact: only those titles contain "xxx". The other 174 adult
 * channels live in an Adults country group. That group is still counted in Settings (which
 * uses the unfiltered list) but disappeared from the Live TV tree when HiddenCats or a
 * leftover country key from 2.0.9–2.0.11 hid it, and there was no first-class Adults row
 * that HiddenCats could not remove.
 *
 * This test builds that 13-of-187 fixture plus upgraded prefs and fails on the pre-fix
 * flatten/ignore path; the fix keeps all 187 in search, appends one top-level Adults row,
 * and keeps them out of Home / All / Recently Added.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Adults187Visible2012Test {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val table = File("src/main/assets/mrtv2-categories.json")

    private val adultGroup = "|XX| ADULTS"
    private val xxxTitles = listOf(
        "XX: ALBA XXX 2", "XX: EROX XXX", "XX: EROX XXX 2", "XX: VIVID XXX",
        "XX: VIVID XXX 2", "XX: PRIVATE XXX", "XX: BRAZZERS XXX", "XX: BANE XXX",
        "XX: PENTHOUSE XXX", "XX: REAL XXX", "XX: HUSTLER XXX", "XX: EVIL XXX",
        "XX: WICKED XXX"
    )

    private fun ch(id: String, title: String, group: String) =
        Item(id, Kind.LIVE, title, null, "http://t.invalid/$id.ts", null, group)

    /** 187 adult live + a United States pack that ends at WNBA when expanded. */
    private fun playlist(): List<Item> {
        val out = ArrayList<Item>(220)
        xxxTitles.forEachIndexed { i, t -> out.add(ch("xxx$i", t, adultGroup)) }
        for (i in 1..174) out.add(ch("ad$i", "XX: Adult Channel $i", adultGroup))
        val us = listOf(
            "|NA| USA GENERAL", "|NA| USA ABC", "|NA| USA CBS", "|NA| USA FOX",
            "|NA| USA MOVIES", "|NA| USA NBA", "|NA| USA UNIVISION", "|NA| USA WNBA"
        )
        us.forEachIndexed { g, group ->
            repeat(3) { i -> out.add(ch("us$g-$i", "${group.substringAfterLast(' ')} $i", group)) }
        }
        out.add(Item("vod1", Kind.MOVIE, "Adult Film XXX (2020)", null, "http://t.invalid/v.mp4", null, "VOD - ADULT +18"))
        return out
    }

    @Before fun setUp() {
        LiveCats.resetForTest()
        if (table.exists()) LiveCats.use(LiveCats.parse(table.readText()))
        Parental.init(ctx); Parental.clearPin(ctx); Parental.setHide(ctx, false)
        IgnoredGroups.init(ctx); IgnoredGroups.clear(ctx)
        HiddenCats.resetForTest(); HiddenCats.init(ctx)
        HiddenCats.list.clear()
    }

    @After fun tearDown() {
        IgnoredGroups.clear(ctx)
        HiddenCats.resetForTest()
        Parental.clearPin(ctx); Parental.setHide(ctx, false)
        LiveCats.resetForTest()
        if (table.exists()) LiveCats.use(LiveCats.parse(table.readText()))
    }

    private fun applyRyanPrefs(alsoIgnoreAdultCountry: Boolean = false) {
        Parental.setHide(ctx, false)
        Parental.setPin(ctx, "1234")
        // Leftover 2.0.9–2.0.11 country keys: International off, a stale "XX" country, Adults toggle stays On
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey("WORLD"), true)
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey("XX"), true)
        if (alsoIgnoreAdultCountry) IgnoredGroups.set(ctx, IgnoredGroups.countryKey(LiveCats.ADULT), true)
        // Hidden from the Live TV left list only (settings still counts the unfiltered 187)
        HiddenCats.hide(ctx, adultGroup)
    }

    /** Settings "Countries in Live TV" counts from the unfiltered list, as SettingsHub does. */
    private fun settingsAdultCount(unfiltered: List<Item>): Int =
        unfiltered.count { it.kind == Kind.LIVE && LiveCats.info(it.group).country == LiveCats.ADULT }

    /** Live TV left-list keys the way 2.0.12 dd66098 built them (no first-class Adults row). */
    private fun preFixNavNames(shown: List<Item>): List<String> {
        val groups = shown.filter { it.kind == Kind.LIVE }.groupBy { it.group }
            .filterKeys { it !in HiddenCats.list }
        val sections = LiveCats.sections(groups, emptyMap())
        val expanded = LiveCatsUi.initialExpanded(sections, null)
        return LiveCatsUi.flatten(sections, expanded).filter { it !in LiveNavKeys.RESERVED }
    }

    @Test fun settingsCounts187_butXxxSearchIs13_andPreFixNavHasNoAdults() {
        applyRyanPrefs()
        val items = playlist()
        assertEquals(187, items.count { it.kind == Kind.LIVE && AdultContent.isAdult(it) })
        assertEquals("settings uses the unfiltered list", 187, settingsAdultCount(items))

        val shown = PlaylistStore.shownOf(items)
        // Adults country toggle is On, so the 187 stay in the shown list; HiddenCats only drops the left-list row
        assertEquals(187, shown.count { it.kind == Kind.LIVE && AdultContent.isAdult(it) })

        val liveXxx = SearchIndex(shown).find("xxx").third
        assertEquals("only titles containing xxx match the query, not the other 174", 13, liveXxx.size)
        assertTrue(liveXxx.all { it.title.contains("XXX", ignoreCase = true) })

        val oldNames = preFixNavNames(shown)
        assertTrue("pre-fix: HiddenCats removed the Adults country from the Live TV list", oldNames.none { AdultsLogic.isAdultSectionKey(it) })
        assertFalse(AdultsLogic.KEY in oldNames)
        assertTrue("United States stays and ends at WNBA", oldNames.any { it.contains("WNBA", ignoreCase = true) })
        assertEquals("WNBA should be last of the visible (US-only) list", oldNames.last().uppercase(), oldNames.last())
        assertTrue(oldNames.last().contains("WNBA", ignoreCase = true))
    }

    @Test fun fix_topLevelAdultsRow_all187Searchable_notInHomeAllOrRecentlyAdded() {
        applyRyanPrefs()
        val items = playlist()
        val shown = PlaylistStore.shownOf(items)
        val adultLive = AdultsLogic.adultLive(shown)
        assertEquals(187, adultLive.size)

        assertTrue(AdultsLogic.showEntry(Parental.hideAdult, Parental.pinSet, AdultsLogic.hasAdultLive(items)))

        val names = AdultsLogic.liveNavNames(preFixNavNames(shown), showAdults = true)
        assertEquals("one top-level Adults row at the bottom, not a collapsed country", AdultsLogic.KEY, names.last())
        assertEquals(1, names.count { it == AdultsLogic.KEY })
        assertTrue("adult country header and provider groups are not listed separately", names.none { it != AdultsLogic.KEY && AdultsLogic.isAdultSectionKey(it) })
        assertTrue(names.any { it.contains("WNBA", ignoreCase = true) })
        assertTrue(AdultsLogic.KEY in LiveNavKeys.RESERVED)

        // Search corpus is the shown list: every adult is findable, "xxx" still returns only the 13 hits
        assertEquals(13, SearchIndex(shown).find("xxx").third.size)
        assertEquals(187, SearchIndex(shown).find("adult").third.size + SearchIndex(shown).find("xxx").third.size)
        // the 174 "Adult Channel N" plus 13 XXX titles are all in shown
        assertEquals(174, SearchIndex(shown).find("Adult Channel").third.size)

        val homeAll = AdultContent.strip(shown)
        assertTrue("Home / All never list adult titles", homeAll.none { AdultContent.isAdult(it) })
        assertEquals(24, homeAll.count { it.kind == Kind.LIVE }) // 8 US groups × 3
        assertTrue(AdultContent.recentlyAdded(items.filter { it.kind == Kind.MOVIE }).none { AdultContent.isAdult(it) })
    }

    @Test fun staleAdultsCountryOff_stillKeeps187WhenHideOffOrPinSet() {
        applyRyanPrefs(alsoIgnoreAdultCountry = true)
        val items = playlist()
        assertTrue(IgnoredGroups.has(IgnoredGroups.countryKey(LiveCats.ADULT)))
        val shown = PlaylistStore.shownOf(items)
        assertEquals("Hide off + PIN overrides a leftover c:LIVE|ADULT ignore key", 187, AdultsLogic.adultLive(shown).size)
        val names = AdultsLogic.liveNavNames(preFixNavNames(shown), AdultsLogic.showEntry(false, true, true))
        assertEquals(AdultsLogic.KEY, names.last())

        Parental.clearPin(ctx)
        Parental.setHide(ctx, true)
        val hidden = PlaylistStore.shownOf(items)
        assertEquals("Hide on and no PIN still removes adults from the shown list", 0, AdultsLogic.adultLive(hidden).size)
        assertTrue("the Adults row still shows when Hide is on and no PIN is set",
            AdultsLogic.showLiveRow(AdultsLogic.hasAdultLive(items)))
        assertEquals(187, AdultsLogic.adultLiveForNav(hidden, items).size)
    }
}
