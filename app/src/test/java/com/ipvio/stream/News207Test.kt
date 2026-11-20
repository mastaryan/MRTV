package com.ipvio.stream

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** MR TV 2 (2.0.7), phase 3 item 1: News tab (name rules, headlines, cache, menu, UI). No network: the fetcher is faked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class News207Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val realFetcher = NewsFeeds.fetcher
    private var fetches = 0

    @Before fun setUp() {
        HiddenChannels.resetForTest()
        HiddenChannels.init(ApplicationProvider.getApplicationContext())
        NewsFeeds.clearForTest()
        NewsFeeds.cacheDir = null
        NewsData0.last = null
        NewsFocus.openFam = null; NewsFocus.played = null; NewsFocus.famRow = 0
        fetches = 0
        NewsFeeds.fetcher = { url -> fetches++; if (url.contains("foxnews")) FOX_XML else if (url.contains("google")) CNN_XML else null }
    }
    @After fun tearDown() { NewsFeeds.fetcher = realFetcher; NewsFeeds.clearForTest(); NewsData0.last = null }

    private var n = 0
    private fun ch(title: String, group: String = "USA | NEWS") = Item("n${n++}", Kind.LIVE, title, null, "http://t.invalid/$n", null, group)

    private val panel by lazy { listOf(
        ch("USA - FOX NEWS CHANNEL HD"), ch("USA - FOX NEWS CHANNEL 4K"), ch("USA - FOX BUSINESS HD"), ch("USA - FOX WEATHER"),
        ch("USA - MSNBC HD"), ch("USA - NBC NEWS NOW"), ch("USA - CNBC HD"), ch("USA - CNBC WORLD HD"),
        ch("USA - CNN HD"), ch("CAR-AMP| CNN HEADLINE NEWS (HLN)", "CARIBBEAN"), ch("AR - CNN NEWS", "ARABIC"), ch("UK: CNN INTERNATIONAL", "UK NEWS"),
        ch("USA - THE WEATHER CHANNEL"), ch("USA - NEWSMAX"), ch("USA - BLOOMBERG TV"), ch("USA - ESPN HD", "USA | SPORTS"),
    ) }

    // ── names ──
    @Test fun splitStripsTagsAndQuality() {
        assertEquals("USA" to "fox news channel", NewsLogic.split("USA - FOX NEWS CHANNEL HD"))
        assertEquals("CAR", NewsLogic.split("CAR-AMP| CNN HEADLINE NEWS (HLN)").first)
        assertEquals("cnn headline news", NewsLogic.split("CAR-AMP| CNN HEADLINE NEWS (HLN)").second)
        assertEquals("msnbc", NewsLogic.split("|US| MSNBC ᴴᴰ").second)
        assertEquals(null to "fox news", NewsLogic.split("Fox News"))
    }

    @Test fun familiesFollowTheNameRules() {
        val fams = NewsLogic.families(panel, null)
        assertEquals(listOf("nbc", "cnn", "fox"), fams.map { it.family.key })
        val nbc = fams[0].channels.associate { it.member.key to it.ch.title }
        assertEquals("USA - NBC NEWS NOW", nbc["nbcnow"]); assertEquals("USA - MSNBC HD", nbc["msnow"]); assertEquals("USA - CNBC HD", nbc["cnbc"])
        val cnn = fams[1].channels.associate { it.member.key to it.ch.title }
        assertEquals("USA - CNN HD", cnn["cnn"])
        assertEquals("CAR-AMP| CNN HEADLINE NEWS (HLN)", cnn["hln"])       // English neighbour counts when no US feed
        assertEquals("UK: CNN INTERNATIONAL", cnn["cnni"])
        assertFalse(fams.flatMap { it.channels }.any { it.ch.title.startsWith("AR -") })   // foreign feeds never
        val fox = fams[2].channels.associate { it.member.key to it.ch.title }
        assertEquals("USA - FOX NEWS CHANNEL HD", fox["foxnews"])         // HD before 4K
        assertEquals(setOf("foxnews", "foxbiz", "foxweather"), fox.keys)
        val other = NewsLogic.resolve(NewsLogic.OTHER, panel).map { it.member.key }
        assertEquals(listOf("newsmax", "bloomberg", "weather"), other)
        assertFalse(NewsLogic.isNews(panel.first { it.title.contains("ESPN") }))
        val cand = NewsLogic.candidates(panel)
        assertFalse(cand.any { it.title.contains("ESPN") })
        assertEquals(NewsLogic.families(panel, null).flatMap { f -> f.channels.map { it.ch.id } }, NewsLogic.families(cand, null).flatMap { f -> f.channels.map { it.ch.id } })
        assertEquals(NewsLogic.resolve(NewsLogic.OTHER, panel).map { it.ch.id }, NewsLogic.resolve(NewsLogic.OTHER, cand).map { it.ch.id })
        // every member's own label passes the pre-filter (no rule can be lost by it)
        (NewsLogic.FAMILIES.flatMap { it.members } + NewsLogic.OTHER).forEach { m -> assertEquals(m.label, 1, NewsLogic.candidates(listOf(ch("USA - " + m.label))).size) }
    }

    @Test fun localNbcJoinsTheNbcFamilyAndLowMemoryAvoids4K() {
        val local = ch("USA - WLEX NBC 18 LEXINGTON HD", "USA LOCALS")
        val fams = NewsLogic.families(panel, local)
        assertEquals("nbclocal", fams[0].channels.last().member.key)
        val only4k = listOf(ch("USA - FOX NEWS 4K"), ch("USA - FOX NEWS SD"))
        assertEquals("USA - FOX NEWS SD", NewsLogic.best(only4k, lowMem = true)!!.title)
        assertEquals("USA - FOX NEWS 4K", NewsLogic.best(only4k, lowMem = false)!!.title)
        assertNull(NewsLogic.families(listOf(ch("USA - ESPN")), null).firstOrNull())
    }

    @Test fun continueWatchingAndAffinityUseHistory() {
        val hist = listOf(panel[8].id, panel[15].id, panel[0].id, panel[1].id, panel[0].id)
        val cont = NewsLogic.continueWatching(hist, panel)
        assertEquals(listOf("USA - CNN HD", "USA - FOX NEWS CHANNEL HD"), cont.map { it.title })   // ESPN out, Fox once
        val aff = NewsLogic.affinity(hist, panel)
        assertTrue(aff["fox"]!! > aff["cnn"]!!)
    }

    // ── headlines ──
    @Test fun rssParsingCdataSuffixAndDates() {
        val fox = NewsFeeds.parse(FOX_XML, NewsFeeds.SOURCES.first { it.net == "fox" }, 5)
        assertEquals("Senate passes the budget & heads home", fox[0].title)
        assertTrue(fox[0].pubSec > fox[1].pubSec)
        assertFalse(fox.any { it.title == "Ad" })
        val cnn = NewsFeeds.parse(CNN_XML, NewsFeeds.SOURCES.first { it.net == "cnn" }, 5)
        assertEquals("Storm heads toward the Gulf Coast", cnn[0].title)    // " - CNN" removed
        assertEquals(0L, NewsFeeds.pubDate("not a date"))
    }

    @Test fun orderMixAgoTicker() {
        val have = setOf("fox", "cnn", "nbc", "cnbc")
        val o = NewsFeeds.order(mapOf("cnn" to 500), have, lowMem = false)
        assertEquals("cnn", o.first().net)
        assertTrue(o.size <= 6)
        assertEquals(3, NewsFeeds.order(emptyMap(), have, lowMem = true).size)
        val a = NewsFeeds.Story("fox", "Fox News", "A1 headline", 300); val a2 = NewsFeeds.Story("fox", "Fox News", "A2 headline", 200)
        val b = NewsFeeds.Story("cnn", "CNN", "B1 headline", 100)
        val src = NewsFeeds.SOURCES.filter { it.net == "fox" || it.net == "cnn" }
        assertEquals(listOf("A1 headline", "B1 headline", "A2 headline"), NewsFeeds.mix(mapOf("fox" to listOf(a, a2), "cnn" to listOf(b)), src, 10).map { it.title })
        assertEquals("vor 12 Min.", NewsFeeds.ago(1000, 1000 + 12 * 60))
        assertEquals("gerade eben", NewsFeeds.ago(1000, 1010))
        assertEquals("", NewsFeeds.ago(0, 1000))
        assertEquals("12 min ago", Lang.tr("vor 12 Min."))
        assertEquals("3 hr ago", Lang.tr("vor 3 Std."))
        val now = 10_000L
        val t = NewsFeeds.ticker(listOf(NewsFeeds.Story("x", "X", "old one", now - 7200), NewsFeeds.Story("x", "X", "new one", now - 60)), now)
        assertEquals(listOf("new one"), t.map { it.title })
    }

    @Test fun cacheMemoryFileAndRetryWithoutNetwork() {
        val dir = createTempDir("news"); NewsFeeds.cacheDir = dir
        val fox = NewsFeeds.SOURCES.first { it.net == "fox" }
        val now = System.currentTimeMillis()
        assertEquals(2, NewsFeeds.stories(fox, 3, now).size); assertEquals(1, fetches)
        NewsFeeds.stories(fox, 3, now + 60_000); assertEquals(1, fetches)                    // memory
        NewsFeeds.clearForTest()
        assertEquals(2, NewsFeeds.stories(fox, 3, now + 120_000).size); assertEquals(1, fetches)  // file
        NewsFeeds.clearForTest()
        NewsFeeds.stories(fox, 3, now - 3_600_000); assertEquals(2, fetches)                 // clock went back: not fresh
        NewsFeeds.stories(fox, 3, now + NewsFeeds.CACHE_MS + 1); assertEquals(3, fetches)    // stale → refetch
        val bbc = NewsFeeds.SOURCES.first { it.net == "bbc" }
        assertTrue(NewsFeeds.stories(bbc, 3, now).isEmpty()); assertEquals(4, fetches)
        assertTrue(NewsFeeds.stories(bbc, 3, now + 60_000).isEmpty()); assertEquals(4, fetches)   // failed: no retry for a while
        NewsFeeds.stories(bbc, 3, now + NewsFeeds.RETRY_MS + 1); assertEquals(5, fetches)
        dir.deleteRecursively()
    }

    // ── menu ──
    @Test fun newsSitsUnderSportsAlsoForSavedOrders() {
        val d = MenuLogic.parseOrder(null)
        assertEquals(d.indexOf(MenuLogic.SPORT) + 1, d.indexOf(MenuLogic.NEWS))
        val saved = MenuLogic.parseOrder("0,3,1,2,10,6,7,8,9,4,5")
        assertEquals(listOf(0, 3, 12, 1, 2, 10, 11, 6, 7, 8, 9, 4, 5), saved)
        assertEquals("News", Lang.tr(MENU_LABELS[MenuLogic.NEWS]))
        assertFalse(MenuLogic.NEWS in MenuLogic.parseHidden(MenuLogic.DEFAULT_HIDDEN))
    }

    /** Smoke test found it: the home screen kept a fixed list of 11 scroll states, so returning to the News tab (11) crashed. */
    @Test fun everyMenuAreaHasAScrollState() {
        val src = java.io.File("src/main/java/com/ipvio/stream/MainActivity.kt").readText()
        assertTrue(src.contains("List(MenuLogic.COUNT) { rememberLazyListState() }"))
        val home = java.io.File("src/main/java/com/ipvio/stream/HomeScreen.kt").readText()
        assertFalse(Regex("""states\[tab\]""").containsMatchIn(home))
    }

    @Test fun tickerSettingDefaultsOffAndIsSaved() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        General.init(ctx)
        assertFalse(General.newsTicker)
        General.setNewsTicker(ctx, true); General.newsTicker = false; General.init(ctx)
        assertTrue(General.newsTicker)
        General.setNewsTicker(ctx, false)
    }

    // ── UI ──
    @Test fun newsTabShowsRowsAndOpensAFamily() {
        var played: Item? = null
        rule.setContent { NewsScreen(panel) { c, _ -> played = c } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("news-fam-fox").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("news-tab").assertExists()
        rule.onNodeWithText("Network families".uppercase()).assertExists()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("news-story").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("news-fam-fox").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("news-family").assertExists()
        rule.onNodeWithText("3 channels in this family").assertExists()
        rule.onAllNodesWithTag("news-fam-row")[0].performClick()
        assertEquals("USA - FOX NEWS CHANNEL HD", played?.title)
        // The player replaces the home screen; coming back reopens the same family page
        assertEquals("fox", NewsFocus.openFam)
    }

    @Test fun familyPageComesBackAfterThePlayerAndBackLeavesIt() {
        NewsFocus.openFam = "fox"; NewsFocus.famRow = 1
        rule.setContent { NewsScreen(panel) { _, _ -> } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("news-family").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("News").performClick()      // the back pill
        rule.waitForIdle()
        rule.onNodeWithTag("news-fam-fox").assertExists()
        assertNull(NewsFocus.openFam)
    }

    @Test fun tickerShownOnlyWhenSwitchedOn() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        General.init(ctx)
        General.newsTicker = true
        try {
            rule.setContent { NewsScreen(panel) { _, _ -> } }
            rule.waitUntil(5_000) { rule.onAllNodesWithTag("news-ticker").fetchSemanticsNodes().isNotEmpty() }
        } finally { General.newsTicker = false }
    }

    companion object {
        val FOX_XML = """<?xml version="1.0"?><rss><channel><title>Fox</title>
            <item><title><![CDATA[Senate passes the budget &amp; heads home]]></title><pubDate>Fri, 13 Nov 2026 22:10:00 +0000</pubDate></item>
            <item><title>Ad</title></item>
            <item><title>Markets close higher on Friday</title><pubDate>Fri, 13 Nov 2026 20:00:00 GMT</pubDate></item>
            </channel></rss>"""
        val CNN_XML = """<rss><channel><item><title>Storm heads toward the Gulf Coast - CNN</title><pubDate>Fri, 13 Nov 2026 21:00:00 GMT</pubDate></item></channel></rss>"""
    }

    @Test fun headlinesDecodeNumericAndDoubleEscapedEntities() {
        assertEquals("Mamta's Family", NewsFeeds.unescape("Mamta&amp;#039;s Family"))
        assertEquals("It's “big” — A&B", NewsFeeds.unescape("It&#39;s &#8220;big&#8221; &#x2014; A&amp;B"))
        assertEquals("Tom & Jerry", NewsFeeds.unescape("Tom &amp; Jerry"))
        assertEquals("bad &#99999999; stays", NewsFeeds.unescape("bad &#99999999; stays"))
    }

    @Test fun localStationChipShowsTheStationNotTheTag() {
        assertEquals("NBC 5 Chicago (WMAQ)", NewsLogic.shortName("US: NBC 5 Chicago (WMAQ) HD"))
        assertEquals("NBC 5 Chicago WMAQ", NewsLogic.shortName("US: NBC 5 Chicago WMAQ"))
        assertEquals("CHICAGO CBS 2", NewsLogic.shortName("CHICAGO CBS 2 HD"))
        assertEquals("HD", NewsLogic.shortName("HD"))
    }
}
