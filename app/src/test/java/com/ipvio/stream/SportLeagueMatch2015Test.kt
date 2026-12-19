package com.ipvio.stream

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 2.0.15 fix: Watch Live must not rank an NHL listing above an NBA game just because
 * both say Detroit / Boston / DET / BOS. Built from the exact titles Ryan saw on Dec 5.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SportLeagueMatch2015Test {
    private lateinit var ctx: android.content.Context
    /** Saturday Dec 5, 2026, 7:30 PM America/New_York — the Pistons vs Celtics tip-off Ryan watched. */
    private val start: Long = LocalDateTime.of(2026, 12, 5, 19, 30)
        .atZone(ZoneId.of("America/New_York")).toEpochSecond()

    @Before fun setup() {
        ctx = RuntimeEnvironment.getApplication()
        DeadLinks.init(ctx)
        DeadLinks.clear(ctx)
        SportWatch.setSlots(emptyList())
        SportWatch.setLocalHints(emptyList())
        SportWatch.clearIndexes()
        SportData.clearCaches()
        SportFix.map.clear()
    }

    @After fun tearDown() {
        DeadLinks.clear(ctx)
        SportWatch.setLocalHints(emptyList())
        SportWatch.clearIndexes()
        SportData.clearCaches()
        SportFix.map.clear()
    }

    private fun ch(id: String, title: String, group: String) =
        Item(id, Kind.LIVE, title, null, "http://t.invalid/$id.ts", null, group)

    private fun team(name: String, short: String, abbr: String) =
        SportData.Team(name, short, abbr, null, null, false, id = abbr)

    private fun pistonsCeltics() = SportData.Game(
        "nba-det-bos", "NBA", "Basketball", start, 1, "",
        team("Detroit Pistons", "Pistons", "DET"),
        team("Boston Celtics", "Celtics", "BOS"),
        tv = "Prime Video"
    )

    private fun live(): List<Item> = listOf(
        ch("e54", "US (ESPN+ 054) | Detroit Red Wings vs. Boston Bruins Dec 05 12…", "|NA| USA NHL"),
        ch("e55", "US (ESPN+ 055) | Detroit Red Wings vs. Boston Bruins Dec 05 12…", "|NA| USA NHL"),
        ch("e57", "US (ESPN+ 057) | NHL: FLA vs. MTL • DET vs. BOS (FLA vs. MTL ) …", "|NA| USA NHL"),
        ch("e102", "US (ESPN+ 102) | NHL: DET vs. BOS • CBJ vs. NSH (DET vs. BOS ) (…", "|NA| USA NHL"),
        ch("e103", "US (ESPN+ 103) | NHL: FLA vs. MTL • DET vs. BOS • CBJ vs. NSH (…", "|NA| USA NHL"),
        ch("prime", "Detroit Pistons vs Boston Celtics (Prime Video) @ Dec 5 7:30 PM :…", "|DE| GERMANY SPORTS"),
        ch("det", "NBA DETROIT PISTONS", "|NA| USA NBA"),
        ch("bos", "NBA BOSTON CELTICS", "|NA| USA NBA"),
        ch("nbatv", "USA - NBA TV HD", "|NA| USA NBA"),
        ch("por", "Portland Trail Blazers vs Mem…", "|NA| USA NBA"),
        ch("nba03", "NBA 03", "|NA| USA NBA"),
        ch("nba04", "NBA 04", "|NA| USA NBA")
    )

    @Test fun nicknamesNotCityOrAbbr() {
        val g = pistonsCeltics()
        val det = SportData.matchKeys(g, g.home)
        val bos = SportData.matchKeys(g, g.away)
        assertTrue(det.contains("pistons"))
        assertTrue(bos.contains("celtics"))
        assertFalse("city must not count", det.contains("detroit"))
        assertFalse("city must not count", bos.contains("boston"))
        assertFalse("abbr must not count", det.contains("det"))
        assertFalse("abbr must not count", bos.contains("bos"))
    }

    @Test fun nhlAndCityOnlyTitlesDoNotMatchNbaGame() {
        val g = pistonsCeltics()
        assertFalse(SportData.matches(g, "US (ESPN+ 054) | Detroit Red Wings vs. Boston Bruins Dec 05 12…"))
        assertFalse(SportData.matches(g, "US (ESPN+ 055) | Detroit Red Wings vs. Boston Bruins Dec 05 12…"))
        assertFalse(SportData.matches(g, "US (ESPN+ 057) | NHL: FLA vs. MTL • DET vs. BOS (FLA vs. MTL ) …"))
        assertFalse(SportData.matches(g, "US (ESPN+ 102) | NHL: DET vs. BOS • CBJ vs. NSH (DET vs. BOS ) (…"))
        assertFalse(SportData.matches(g, "US (ESPN+ 103) | NHL: FLA vs. MTL • DET vs. BOS • CBJ vs. NSH (…"))
        assertTrue(SportData.matches(g, "Detroit Pistons vs Boston Celtics (Prime Video) @ Dec 5 7:30 PM :…"))
        assertTrue(SportData.otherLeague(g, "US (ESPN+ 057) | NHL: FLA vs. MTL • DET vs. BOS (FLA vs. MTL ) …"))
    }

    @Test fun watchLiveRanksPrimeVideoFirst_notNhlOrTeamChannels() {
        val g = pistonsCeltics()
        val live = live()
        SportWatch.prewarm(live)
        val hits = SportWatch.resolve(g, live)
        val titles = hits.map { it.ch.title }
        val nhl = setOf(
            "US (ESPN+ 054) | Detroit Red Wings vs. Boston Bruins Dec 05 12…",
            "US (ESPN+ 055) | Detroit Red Wings vs. Boston Bruins Dec 05 12…",
            "US (ESPN+ 057) | NHL: FLA vs. MTL • DET vs. BOS (FLA vs. MTL ) …",
            "US (ESPN+ 102) | NHL: DET vs. BOS • CBJ vs. NSH (DET vs. BOS ) (…",
            "US (ESPN+ 103) | NHL: FLA vs. MTL • DET vs. BOS • CBJ vs. NSH (…"
        )
        assertTrue("NHL leftovers must not appear: $titles", titles.none { it in nhl })
        val prime = hits.first { it.ch.id == "prime" }
        assertEquals(2, prime.why)
        assertEquals(70, prime.conf)
        assertEquals("prime", SportWatch.playable(hits).first().id)
        assertTrue(hits.indexOf(prime) < hits.indexOfFirst { it.why == 3 })
        val teams = hits.filter { it.why == 3 }.map { it.ch.title }
        assertTrue("NBA DETROIT PISTONS" in teams)
        assertTrue("NBA BOSTON CELTICS" in teams)
    }

    @Test fun eventDatedForAnotherTimeRanksLow() {
        val g = pistonsCeltics()
        val other = ch("noon", "Detroit Pistons vs Boston Celtics Dec 5 12:00 PM", "|NA| USA NBA")
        val live = listOf(other, ch("det", "NBA DETROIT PISTONS", "|NA| USA NBA"))
        SportWatch.prewarm(live)
        val hits = SportWatch.resolve(g, live)
        val ev = hits.first { it.ch.id == "noon" }
        assertEquals(12, ev.conf)
        assertEquals("det", SportWatch.playable(hits).first().id)
    }

    @Test fun titleTimeAndBroadcaster() {
        assertEquals(false, SportTitleTime.agrees("Dec 05 12:00 PM", start))
        assertEquals(true, SportTitleTime.agrees("Dec 5 7:30 PM", start))
        assertEquals(true, SportTitleTime.agrees("@ Dec 5 7:30 PM :…", start))
        assertEquals(false, SportTitleTime.agrees("Dec 4 7:30 PM", start))
        assertTrue(SportTitleTime.mentionsBroadcaster("Prime Video", "Detroit Pistons vs Boston Celtics (Prime Video) @ Dec 5 7:30 PM :…"))
        assertFalse(SportTitleTime.mentionsBroadcaster("Prime Video", "US (ESPN+ 054) | Detroit Red Wings vs. Boston Bruins Dec 05 12…"))
    }

    @Test fun collegeStillMatchesSchoolNames() {
        val g = SportData.Game(
            "kyapp", "College Football", "College Football", start, 1, "",
            team("Kentucky Wildcats", "Kentucky", "UK"),
            team("Appalachian State Mountaineers", "App State", "APP"),
            tv = "SEC Network"
        )
        assertTrue(SportData.matches(g, "Kentucky vs Appalachian State"))
        assertTrue(SportData.matches(g, "Kentucky Wildcats at App State"))
        assertFalse(SportData.matches(g, "NBA: Pistons at Celtics"))
    }

    @Test fun primeNfl_prefersTsnOverNflNetworkAndTeamChannels() {
        val json = java.io.File("src/main/assets/mrtv2-sport-channels.json").readText()
        SportChannelMap.use(SportChannelMap.parse(json))
        SportWatch.clearIndexes()
        val live = listOf(
            ch("nfln", "USA - NFL NETWORK HD", "|NA| USA SPORTS"),
            ch("team1", "NFL: MINNESOTA VIKINGS", "|NA| USA NFL"),
            ch("tsn1", "CA - TSN 1 HD", "|NA| CANADA SPORTS"),
            ch("tsn4", "CA - TSN 4 HD", "|NA| CANADA SPORTS")
        )
        val g = SportData.Game(
            "nfl-min-ne", "NFL", "American Football", start, 1, "",
            team("New England Patriots", "Patriots", "NE"),
            team("Minnesota Vikings", "Vikings", "MIN"),
            tv = "Prime Video"
        )
        val hits = SportWatch.resolve(g, live)
        assertTrue("TSN must be matched for Prime Video NFL", hits.isNotEmpty())
        assertTrue("TSN 1 or 4 should rank first, got: " + hits.map { it.ch.title }, hits.first().ch.title.contains("TSN"))
        assertFalse("NFL Network fallback should be skipped for Prime Video NFL", hits.any { it.ch.id == "nfln" && it.why == 4 })
        SportChannelMap.resetForTest()
    }

    @Test fun ranking_nationalBeforeSportSpecificBeforeStreaming_acrossSports() {
        val json = java.io.File("src/main/assets/mrtv2-sport-channels.json").readText()
        SportChannelMap.use(SportChannelMap.parse(json))
        SportWatch.clearIndexes()
        val live = listOf(
            ch("espnplus", "USA - ESPN+ 01", "|NA| USA ESPN+"),
            ch("nbatv", "USA - NBA TV HD", "|NA| USA SPORTS"),
            ch("espn", "USA - ESPN HD", "|NA| USA SPORTS")
        )
        val g = SportData.Game(
            "nba-espn", "NBA", "Basketball", start, 1, "",
            team("Boston Celtics", "Celtics", "BOS"),
            team("New York Knicks", "Knicks", "NYK"),
            tv = "ESPN, NBA TV, ESPN+"
        )
        val hits = SportWatch.resolve(g, live)
        assertEquals(listOf("espn", "nbatv", "espnplus"), hits.map { it.ch.id })
        SportChannelMap.resetForTest()
    }

    @Test fun channelDisplayName_stripsNaAndUsaPrefixOnly() {
        assertEquals("USA NBC", CategoryLabel.displayName("|NA| USA NBC"))
        assertEquals("NBC 18 LEXINGTON KY (WLEX)", CategoryLabel.channelDisplayName("USA - NBC 18 LEXINGTON KY (WLEX)"))
        assertEquals("ESPN HD", CategoryLabel.channelDisplayName("|NA| USA - ESPN HD"))
        assertEquals("USA Network", CategoryLabel.channelDisplayName("USA Network"))
        assertEquals("NASCAR TV", CategoryLabel.channelDisplayName("NASCAR TV"))
    }

    @Test fun iowaTennessee_linearAbcAndEspnBeforeEspnPlusEventChannel_andNoAffiliateFlood() {
        val json = java.io.File("src/main/assets/mrtv2-sport-channels.json").readText()
        SportChannelMap.use(SportChannelMap.parse(json))
        SportWatch.clearIndexes()
        SportWatch.setLocalHints(listOf("Lexington", "WTVQ"))
        val live = ArrayList<Item>()
        live.add(ch("espnp", "US (ESPN+ 038) | Football: #11 Iowa vs. #6 Tennessee", "|NA| USA ESPN+"))
        live.add(ch("espn", "USA - ESPN HD", "|NA| USA SPORTS"))
        live.add(ch("wtvq", "USA - ABC 36 LEXINGTON KY (WTVQ)", "|NA| USA ABC"))
        live.add(ch("wabc", "USA - ABC 7 NEW YORK (WABC)", "|NA| USA ABC"))
        for (i in 1..170) live.add(ch("aff" + i, "USA - ABC " + (i % 60 + 1) + " CITY" + i + " (W" + ('A' + i % 26) + "XY)", "|NA| USA ABC"))
        val g = SportData.Game(
            "cfb-iowa-tenn", "College Football", "College Football", start, 0, "",
            team("Iowa Hawkeyes", "Iowa", "IOWA"),
            team("Tennessee Volunteers", "Tennessee", "TENN"),
            tv = "ABC, ESPN"
        )
        SportWatch.prewarm(live)
        val hits = SportWatch.resolve(g, live)
        val ids = hits.map { it.ch.id }
        val plus = ids.indexOf("espnp")
        assertTrue("ESPN HD missing: " + hits.map { it.ch.title }, "espn" in ids)
        assertTrue("Lexington ABC missing", "wtvq" in ids)
        assertTrue("ESPN HD must rank before ESPN+ event channel: " + ids, ids.indexOf("espn") < plus || plus < 0)
        assertTrue("Lexington ABC must rank before ESPN+ event channel: " + ids, ids.indexOf("wtvq") < plus || plus < 0)
        assertEquals("local ABC affiliate first, got " + hits.map { it.ch.title }.take(4), "wtvq", ids.first())
        assertTrue("channel list must be capped, got " + ids.size, ids.size <= 30)
        SportWatch.setLocalHints(emptyList())
        SportChannelMap.resetForTest()
    }

    @Test fun cwBroadcast_matchesCwChannelsAndLocalAffiliate_beforeEspnPlus() {
        val json = java.io.File("src/main/assets/mrtv2-sport-channels.json").readText()
        SportChannelMap.use(SportChannelMap.parse(json))
        SportWatch.clearIndexes()
        SportWatch.setLocalHints(listOf("Lexington"))
        val live = listOf(
            ch("espnp", "US (ESPN+ 079) | Basketball: Louisville vs. Eastern Michigan", "|NA| USA ESPN+"),
            ch("cw", "USA - THE CW HD", "|NA| USA GENERAL"),
            ch("cwlex", "USA - CW LEXINGTON KY", "|NA| USA GENERAL"),
            ch("cwny", "USA - CW 11 NEW YORK (WPIX)", "|NA| USA GENERAL")
        )
        val g = SportData.Game(
            "cbb-lou-emu", "College Basketball", "College Basketball", start, 0, "",
            team("Louisville Cardinals", "Louisville", "LOU"),
            team("Eastern Michigan Eagles", "Eastern Michigan", "EMU"),
            tv = "CW"
        )
        SportWatch.prewarm(live)
        val hits = SportWatch.resolve(g, live)
        val ids = hits.map { it.ch.id }
        assertTrue("CW channel missing: " + hits.map { it.ch.title }, "cw" in ids)
        assertTrue("local CW affiliate missing: " + hits.map { it.ch.title }, "cwlex" in ids)
        val plus = ids.indexOf("espnp")
        if (plus >= 0) {
            assertTrue("CW must rank before ESPN+: " + ids, ids.indexOf("cw") < plus)
            assertTrue("local CW must rank before ESPN+: " + ids, ids.indexOf("cwlex") < plus)
        }
        assertTrue("first channel should be CW, got " + hits.first().ch.title, ids.first() == "cwlex" || ids.first() == "cw")
        assertEquals(0, SportBroadcast.channelTier(live[1]))
        SportWatch.setLocalHints(emptyList())
        SportChannelMap.resetForTest()
    }
}
