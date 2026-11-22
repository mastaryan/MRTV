package com.ipvio.stream

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.zip.GZIPInputStream

/** MR TV 2 (2.0.14): no league-stat downloads, standings stream-parse, channel match is an index lookup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Sports2014Test {
    private fun res(name: String) = GZIPInputStream(javaClass.getResourceAsStream("/espn/$name")!!).bufferedReader().use { it.readText() }

    @Before fun setup() {
        SportData.resetCacheForTest()
        SportLeaders.resetCacheForTest()
        AppNav.streamPlaying = false
    }

    @After fun tearDown() {
        SportData.resetCacheForTest()
        SportLeaders.resetCacheForTest()
        AppNav.streamPlaying = false
    }

    @Test fun leadersFetchIsEmpty() = runBlocking {
        for (name in listOf("NFL", "College Football", "NBA", "College Basketball")) {
            assertTrue(name, SportLeaders.fetch(SportData.league(name)!!).isEmpty())
        }
    }

    @Test fun standingsStreamParseMatchesConferenceFixture() {
        val groups = SportStandings.parse(res("ncaab_standings_3conf.json.gz"), SportData.league("College Basketball")!!)
        assertEquals(listOf("Atlantic Coast Conference", "Big 12 Conference", "Pac-12 Conference"), groups.map { it.name })
        assertEquals(listOf(18, 16, 9), groups.map { it.rows.size })
        assertTrue(groups.flatMap { it.rows }.any { it.team.name == "Gonzaga Bulldogs" && it.team.id.isNotBlank() })
    }

    @Test fun broadcastIndexDoesNotRescanThePlaylist() {
        val live = ArrayList<Item>(2_000)
        for (i in 0 until 1990) live.add(ch("u$i", "USA - RANDOM CHANNEL $i HD", "|NA| USA GENERAL"))
        live.add(ch("cbs", "USA CBS New York (WCBS)", "|NA| USA GENERAL"))
        live.add(ch("nfln", "NFL Network HD", "|NA| USA NFL"))
        live.add(ch("kc", "NFL CBS CHIEFS KANSAS CITY MO", "|NA| USA NFL"))
        live.add(ch("ne", "NFL CBS PATRIOTS BOSTON MA", "|NA| USA NFL"))
        // Fill to a large list so a per-row scan would be expensive
        for (i in 1990 until 5000) live.add(ch("z$i", "OTHER CHANNEL $i", "|EU| GENERAL"))

        val t0 = System.nanoTime()
        SportBroadcast.prewarm(live)
        val indexMs = (System.nanoTime() - t0) / 1_000_000.0

        val t1 = System.nanoTime()
        val hits = (1..20).map { SportBroadcast.channelsForGame("NFL", "CBS", live, listOf("New York", "WCBS")) }
        val lookupMs = (System.nanoTime() - t1) / 1_000_000.0
        assertTrue(hits[0].any { it.title.contains("CBS") })
        // 20 lookups after one index must stay well under a second (a 20k scan per row would be multi-second)
        assertTrue("index ${indexMs}ms lookups ${lookupMs}ms", lookupMs < 500)
        assertTrue("index should finish in a couple of seconds, was ${indexMs}ms", indexMs < 5_000)
    }

    @Test fun channelsCachedIsEmptyUntilMatchAll() {
        val live = listOf(ch("kc", "NFL CBS CHIEFS KANSAS CITY MO", "|NA| USA NFL"))
        val g = game("NFL", "Kansas City Chiefs", "KC")
        assertTrue(SportWatch.channelsCached(g, live).isEmpty())
        SportWatch.matchAll(listOf(g), live)
        // After matchAll the row can look up without scanning
        val cached = SportWatch.channelsCached(g, live)
        val resolved = SportWatch.channels(g, live)
        assertEquals(resolved.map { it.id }, cached.map { it.id })
    }

    private fun ch(id: String, title: String, group: String) =
        Item(id, Kind.LIVE, title, null, "http://h/live/u/p/$id.ts", null, group)

    private fun game(league: String, home: String, abbr: String): SportData.Game {
        val h = SportData.Team(home, abbr, abbr, null, null, false, id = "1")
        val a = SportData.Team("Away Team", "AWY", "AWY", null, null, false, id = "2")
        return SportData.Game("99", league, league, 1_800_000_000L, 0, "", h, a, tv = "CBS")
    }
}
