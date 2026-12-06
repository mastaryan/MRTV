package com.ipvio.stream

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** 2.0.15: Big Brother live-feed channels stay out of USA General, search, and Sports matching. */
class HiddenFeeds2015Test {
    @Before fun setup() { HiddenFeeds.resetForTest() }
    @After fun tearDown() { HiddenFeeds.resetForTest() }

    private fun ch(id: String, title: String, group: String = "|NA| USA GENERAL", kind: Kind = Kind.LIVE) =
        Item(id, kind, title, null, "http://t.invalid/$id.ts", null, group)

    @Test fun punctuationTolerantName() {
        assertTrue(HiddenFeeds.isBigBrother("Big Brother"))
        assertTrue(HiddenFeeds.isBigBrother("US: BIG BROTHER Live Feed 1"))
        assertTrue(HiddenFeeds.isBigBrother("Big-Brother"))
        assertTrue(HiddenFeeds.isBigBrother("BigBrother 24/7"))
        assertTrue(HiddenFeeds.isBigBrother("CBS Big Brother Live"))
        assertFalse(HiddenFeeds.isBigBrother("Big Town"))
        assertFalse(HiddenFeeds.isBigBrother("Brother"))
        assertFalse(HiddenFeeds.isBigBrother("CNN News"))
    }

    @Test fun indexIsOneTimeLookup_notAPerRowTitleScan() {
        val list = listOf(
            ch("1", "CBS"),
            ch("2", "US: Big Brother Live Feed 1"),
            ch("3", "NBC"),
            ch("4", "BIG-BROTHER 2"),
            ch("vod", "Big Brother Season 1", "|NA| USA MOVIES", Kind.MOVIE)
        )
        HiddenFeeds.index(list)
        assertTrue(HiddenFeeds.hidden("2"))
        assertTrue(HiddenFeeds.hidden("4"))
        assertFalse(HiddenFeeds.hidden("1"))
        assertFalse("movies are not hidden by this feed index", HiddenFeeds.hidden("vod"))
        val vis = HiddenFeeds.visible(list.filter { it.kind == Kind.LIVE })
        assertEquals(listOf("1", "3"), vis.map { it.id })
        assertEquals(listOf("CBS"), ChannelSearch.filter(list, "cbs").map { it.title })
        assertTrue(ChannelSearch.filter(list, "big brother").none { it.kind == Kind.LIVE })
        assertEquals(listOf("vod"), ChannelSearch.filter(list, "big brother").map { it.id })
    }

    @Test fun sportsMatchingSkipsIndexedFeeds() {
        val bb = ch("bb", "Big Brother Live", "|NA| USA NBA")
        val pistons = ch("det", "NBA DETROIT PISTONS", "|NA| USA NBA")
        val list = listOf(bb, pistons)
        HiddenFeeds.index(list)
        val g = SportData.Game(
            "g", "NBA", "", 0L, 0, "",
            SportData.Team("Detroit Pistons", "Pistons", "DET", null, null, false),
            SportData.Team("Boston Celtics", "Celtics", "BOS", null, null, false)
        )
        assertFalse(SportWatch.pickerOrder(g, list).any { it.id == "bb" })
        assertFalse(SportWatch.teamChannels(g, list).any { it.id == "bb" })
        assertTrue(SportWatch.teamChannels(g, list).any { it.id == "det" })
    }
}
