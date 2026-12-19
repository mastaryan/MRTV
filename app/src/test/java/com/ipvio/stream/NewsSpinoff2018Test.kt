package com.ipvio.stream

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Kentucky basketball on CBS picked "CBS News" instead of the local CBS affiliate: news spin-offs never match. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class NewsSpinoff2018Test {
    private lateinit var ctx: android.content.Context

    @Before fun setup() {
        ctx = RuntimeEnvironment.getApplication()
        DeadLinks.init(ctx); DeadLinks.clear(ctx)
        SportWatch.setLocalHints(emptyList()); SportWatch.clearIndexes(); SportData.clearCaches(); SportFix.map.clear()
        SportChannelMap.use(SportChannelMap.parse(java.io.File("src/main/assets/mrtv2-sport-channels.json").readText()))
    }

    @After fun tearDown() {
        SportWatch.setLocalHints(emptyList()); SportWatch.clearIndexes(); SportData.clearCaches(); SportFix.map.clear()
        SportChannelMap.resetForTest()
    }

    private fun ch(id: String, title: String, group: String = "|NA| USA GENERAL") =
        Item(id, Kind.LIVE, title, null, "http://t.invalid/" + id + ".ts", id, group)
    private fun team(n: String) = SportData.Team(n, n, n.take(3).uppercase(), null, null, false, id = n)
    private fun game(tv: String) = SportData.Game("uk-" + tv, "College Basketball", "College Basketball", 1_766_160_000L, 1, "", team("Kentucky"), team("Louisville"), tv = tv)

    private val news = listOf(
        "CBS News", "CBS News 24/7", "USA - CBS NEWS", "CBS NEWS CHICAGO", "CBSN", "NBC News", "NBC News NOW", "NBC NEWS BOSTON",
        "MSNBC", "CNBC", "ABC News Live", "ABC NEWS", "FOX News", "FOX Business", "FOX Weather", "FOX Soul", "LiveNOW from FOX",
        "CNN", "CNN International", "Newsmax", "NewsNation", "HLN", "Bloomberg TV", "The Weather Channel", "AccuWeather"
    )

    @Test fun newsSpinoffsHaveNoNetworkKeys() {
        for (t in news) {
            val k = SportBroadcast.keysOf(t)
            assertTrue(t + " -> " + k, k.none { it in setOf("CBS", "NBC", "ABC", "FOX", "CW") })
        }
        assertTrue("CBS" in SportBroadcast.keysOf("USA - CBS 27 LEXINGTON (WKYT)"))
        assertTrue("CBS" in SportBroadcast.keysOf("USA - CBS HD"))
        assertTrue("CBSSN" in SportBroadcast.keysOf("CBS SPORTS NETWORK"))
        assertFalse("CBS" in SportBroadcast.keysOf("CBS SPORTS NETWORK"))
        assertTrue("FOX" in SportBroadcast.keysOf("USA - FOX 56 LEXINGTON"))
        assertTrue("NBC" in SportBroadcast.keysOf("NBC SPORTS"))
    }

    @Test fun newsSpinoffsNeverMatchNetworkGames() {
        val live = news.mapIndexed { i, t -> ch("news" + i, t) } + listOf(ch("cbs", "USA - CBS HD"), ch("nbc", "USA - NBC HD"), ch("abc", "USA - ABC HD"), ch("fox", "USA - FOX HD"))
        for (tv in listOf("CBS", "NBC", "ABC", "FOX")) {
            SportWatch.clearIndexes()
            SportWatch.prewarm(live)
            val ids = SportWatch.resolve(game(tv), live).map { it.ch.id }
            assertTrue(tv + " game matched news: " + ids, ids.none { it.startsWith("news") })
        }
    }

    @Test fun bogusGuideListingOnCbsNewsIsIgnoredAndLocalCbsWins() {
        SportWatch.setLocalHints(listOf("Lexington", "WKYT"))
        val st = 1_766_160_000L
        val live = listOf(
            ch("news", "USA - CBS NEWS"), ch("news247", "CBS News 24/7"), ch("cnn", "USA - CNN HD"),
            ch("wkyt", "USA - CBS 27 LEXINGTON (WKYT)"), ch("cbsny", "USA - CBS 2 NEW YORK (WCBS)")
        )
        // the provider's guide wrongly lists the Kentucky basketball game on the news channels
        val progs: (Item) -> List<EpgEntry> = { c ->
            if (c.id.startsWith("news") || c.id == "cnn") listOf(EpgEntry("College Basketball: Kentucky vs. Louisville", "", st - 600, st + 5400))
            else if (c.id == "wkyt") listOf(EpgEntry("CBS Evening News", "", st - 600, st + 5400))
            else emptyList()
        }
        SportWatch.clearIndexes()
        SportWatch.prewarm(live, progs, st)
        assertTrue("guide index built", SportEpgIndex.size() > 0)
        val hits = SportWatch.resolve(game("CBS"), live)
        val ids = hits.map { it.ch.id }
        assertEquals("got " + hits.map { it.ch.title }, "wkyt", ids.first())
        assertTrue("news channels listed: " + ids, ids.none { it.startsWith("news") || it == "cnn" })
    }

    @Test fun kentuckyOnCbsUsesLocalAffiliateNotCbsNews() {
        SportWatch.setLocalHints(listOf("Lexington", "WKYT"))
        val live = listOf(
            ch("news", "USA - CBS NEWS"), ch("news247", "CBS News 24/7"),
            ch("wkyt", "USA - CBS 27 LEXINGTON (WKYT)"), ch("cbsny", "USA - CBS 2 NEW YORK (WCBS)"), ch("cbs", "USA - CBS HD")
        )
        SportWatch.prewarm(live)
        val hits = SportWatch.resolve(game("CBS"), live)
        val ids = hits.map { it.ch.id }
        assertEquals("got " + hits.map { it.ch.title }, "wkyt", ids.first())
        assertFalse("news" in ids); assertFalse("news247" in ids)
    }
}
