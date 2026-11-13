package com.ipvio.stream

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** MR TV 2 (2.0.7), phase 3 item 2: fantasy points on the Roster page. Real ESPN answers (trimmed) as fixtures, no network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SportFantasy207Test {
    private val realHttp = SportFantasy.http
    private val calls = ArrayList<Pair<String, String?>>()
    private fun res(n: String) = JSONObject(javaClass.getResource("/fantasy/$n")!!.readText())

    @Before fun setUp() { SportFantasy.clearForTest(); calls.clear() }
    @After fun tearDown() { SportFantasy.http = realHttp; SportFantasy.clearForTest() }

    private fun team(id: String) = SportData.Team(id, id, id, null, null, false, null, null, id)
    private fun game(id: String, start: Long, state: Int) = SportData.Game(id, "NBA", "", start, state, "", team("13"), team("9"))

    @Test fun seasonAndFilter() {
        assertEquals(2026 to 10, SportFantasy.parseSeason(JSONObject("""{"currentSeason":{"id":2026,"currentScoringPeriod":{"id":10}}}""")))
        assertNull(SportFantasy.parseSeason(JSONObject("{}")))
        assertNull(SportFantasy.parseSeason(null))
        val f = JSONObject(SportFantasy.filter(SportFantasy.NFL, 8, 10, emptyList(), 2026)).getJSONObject("players")
        assertEquals(8, f.getJSONObject("filterProTeamIds").getJSONArray("value").getInt(0))
        assertEquals(10, f.getJSONObject("filterStatsForCurrentSeasonScoringPeriodId").getJSONArray("value").getInt(0))
        assertTrue(f.has("limit") && f.has("sortPercOwned"))     // ESPN needs a sort with a limit
        val n = JSONObject(SportFantasy.filter(SportFantasy.NBA, 13, 25, listOf("401909952", "bad id"), 2027)).getJSONObject("players")
        assertEquals("[2027,401909952]", n.getJSONObject("filterStatsForExternalIds").getJSONArray("value").toString())
        assertEquals(SportFantasy.NFL, SportFantasy.kindOf("football/nfl")); assertEquals(SportFantasy.NBA, SportFantasy.kindOf("basketball/nba"))
        assertEquals(0, SportFantasy.kindOf("hockey/nhl")); assertEquals(0, SportFantasy.kindOf("football/college-football"))
        assertEquals(-16008, SportFantasy.dstId(8)); assertEquals(-16034, SportFantasy.dstId(34))
    }

    @Test fun nflProjectedActualAndDst() {
        val t = SportFantasy.parseNfl(res("nfl_det_week9.json"), 2026, 9, 8)!!
        assertEquals(26.54, t.byId["4429795"]!!.proj!!, 0.01)    // Gibbs, projection
        assertEquals(13.4, t.byId["4429795"]!!.actual!!, 0.01)   // Gibbs, actual PPR points
        assertEquals(5.3, t.byId["3046779"]!!.actual!!, 0.01)    // Goff
        assertEquals(10.0, t.dst!!.actual!!, 0.01)
        assertFalse(t.byId.containsKey("-16008"))                // D/ST is its own line
        // another week (or season) = no values → dashes, never wrong numbers
        val w10 = SportFantasy.parseNfl(res("nfl_det_week9.json"), 2026, 10, 8)!!
        assertNull(w10.byId["4429795"]!!.proj); assertNull(w10.byId["4429795"]!!.actual)
        assertEquals("–", SportFantasy.fmt(null)); assertEquals("13.4", SportFantasy.fmt(13.4)); assertEquals("5.9", SportFantasy.fmt(5.88626588))
        assertNull(SportFantasy.parseNfl(JSONObject("""{"players":[]}"""), 2026, 9, 8))
        assertNull(SportFantasy.parseNfl(JSONObject("""{"error":"x"}"""), 2026, 9, 8))
    }

    @Test fun nbaPerGameProjectionAndWeekSum() {
        val t = SportFantasy.parseNba(res("nba_lal.json"), 2027, setOf("401909952", "401909971"))!!
        assertEquals(60.63, t.byId["3945274"]!!.proj!!, 0.01)
        assertEquals(121.0, t.byId["3945274"]!!.actual!!, 0.01)   // 79 + 42
        assertEquals(44.0, t.byId["4066457"]!!.actual!!, 0.01)    // 0 + 44 (a 0 game counts)
        val one = SportFantasy.parseNba(res("nba_lal.json"), 2027, setOf("401909971"))!!
        assertEquals(42.0, one.byId["3945274"]!!.actual!!, 0.01)
        val none = SportFantasy.parseNba(res("nba_lal.json"), 2027, emptySet())!!
        assertNull(none.byId["3945274"]!!.actual)                 // no game this week yet → dash
    }

    @Test fun weekStartIsMondayEasternAndOnlyStartedGamesCount() {
        // Fri 13 Nov 2026 23:00 UTC (18:00 ET) → Mon 9 Nov 2026 00:00 ET = 05:00 UTC
        val fri = 1794610800L
        assertEquals(1794200400L, SportFantasy.weekStart(fri))
        val g = listOf(game("a", 1794200400L + 3600, 2), game("b", fri - 100, 1), game("c", fri + 3600, 0), game("old", 1794200400L - 3600, 2))
        assertEquals(listOf("a", "b"), SportFantasy.weekGames(g, fri).map { it.id })
        assertTrue(SportFantasy.live(g)); assertFalse(SportFantasy.live(g.filter { it.state != 1 }))
    }

    @Test fun fetchCachesAndFailsSilently() = runBlocking {
        SportFantasy.http = { url, f ->
            calls.add(url to f)
            when {
                url.endsWith("/games/ffl") -> JSONObject("""{"currentSeason":{"id":2026,"currentScoringPeriod":{"id":9}}}""")
                url.contains("leaguedefaults/3") -> res("nfl_det_week9.json")
                else -> null
            }
        }
        val now = System.currentTimeMillis()
        val t = SportFantasy.fetch("football/nfl", "8", emptyList(), now)!!
        assertEquals(13.4, t.byId["4429795"]!!.actual!!, 0.01)
        assertTrue(calls.last().first.contains("seasons/2026/segments/0/leaguedefaults/3?view=kona_player_info&scoringPeriodId=9"))
        assertNotNull(calls.last().second)
        val n = calls.size
        SportFantasy.fetch("football/nfl", "8", emptyList(), now + 60_000); assertEquals(n, calls.size)   // cached (no live game)
        assertNull(SportFantasy.fetch("hockey/nhl", "8", emptyList(), now)); assertEquals(n, calls.size)  // no fantasy league: no call
        assertNull(SportFantasy.fetch("basketball/nba", "13", emptyList(), now))                          // ESPN down → null
        val m = calls.size
        assertNull(SportFantasy.fetch("basketball/nba", "13", emptyList(), now + 1000)); assertEquals(m, calls.size)  // no retry storm
        SportFantasy.http = { _, _ -> throw RuntimeException("boom") }
        SportFantasy.clearForTest()
        assertNull(SportFantasy.fetch("football/nfl", "8", emptyList(), now))                             // never throws
    }

    @Test fun liveGameRefreshesAfterAMinute() = runBlocking {
        var detCalls = 0
        SportFantasy.http = { url, _ -> if (url.endsWith("/games/ffl")) JSONObject("""{"currentSeason":{"id":2026,"currentScoringPeriod":{"id":9}}}""") else { detCalls++; res("nfl_det_week9.json") } }
        val now = System.currentTimeMillis()
        val live = listOf(SportData.Game("g", "NFL", "", now / 1000 - 600, 1, "", team("8"), team("9")))
        SportFantasy.fetch("football/nfl", "8", live, now)
        SportFantasy.fetch("football/nfl", "8", live, now + 30_000); assertEquals(1, detCalls)
        SportFantasy.fetch("football/nfl", "8", live, now + SportFantasy.LIVE_MS + 1); assertEquals(2, detCalls)
    }

    @Test fun columnTitlesAreEnglish() {
        val (a, b) = SportFantasy.heads(SportFantasy.NFL)
        assertEquals("Proj.", Lang.tr(a)); assertEquals("Pts", Lang.tr(b))
        val (c, d) = SportFantasy.heads(SportFantasy.NBA)
        assertEquals("Proj./game", Lang.tr(c)); assertEquals("This week", Lang.tr(d))
        assertEquals("Fantasy points · PPR", Lang.tr("Fantasy-Punkte · PPR"))
    }
}
