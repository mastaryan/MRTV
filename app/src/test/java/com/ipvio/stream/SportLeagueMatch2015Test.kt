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
}
