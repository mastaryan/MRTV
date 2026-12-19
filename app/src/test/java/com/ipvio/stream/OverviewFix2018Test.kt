package com.ipvio.stream

import com.ipvio.stream.locals.DmaCatalog
import com.ipvio.stream.locals.LocalMatcher
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class OverviewFix2018Test {
    private lateinit var ctx: android.content.Context

    @Before fun setup() {
        ctx = RuntimeEnvironment.getApplication()
        DeadLinks.init(ctx); DeadLinks.clear(ctx)
        SportWatch.setSlots(emptyList()); SportWatch.setLocalHints(emptyList())
        SportWatch.clearIndexes(); SportData.clearCaches(); SportFix.map.clear()
    }

    @After fun tearDown() { SportWatch.clearIndexes(); SportData.clearCaches() }

    private fun ch(id: String, title: String, group: String) = Item(id, Kind.LIVE, title, null, "http://t.invalid/" + id + ".ts", id, group)

    private fun playlist(): List<Item> {
        val groups = listOf("|NA| USA SPORTS", "|NA| USA CBS", "|NA| USA ESPN+", "|NA| USA NCAA", "|NA| USA GENERAL", "|NA| USA ABC", "|NA| UK GENERAL")
        return (0 until 4500).map { i ->
            val t = when (i % 10) {
                0 -> "USA - ESPN HD"
                1 -> "US (ESPN+ " + (i % 200) + ") | School" + (i % 60) + " Wildcats vs. School" + ((i + 1) % 60) + " Tigers"
                2 -> "USA - CBS " + (i % 30) + " HD"
                3 -> "USA - NBC " + (i % 40) + " CITY"
                4 -> "USA - NFL NETWORK HD"
                else -> "USA - Channel " + i + " HD"
            }
            ch("c" + i, t, groups[i % groups.size])
        }
    }

    private fun games209(): List<SportData.Game> {
        val out = ArrayList<SportData.Game>()
        for (k in 0 until 209) {
            val lg = when {
                k < 2 -> "NFL"; k < 6 -> "NBA"; k < 11 -> "College Football"; k < 20 -> "NHL"
                k < 109 -> "College Basketball"; k < 186 -> "Women's College Basketball"; k < 188 -> "Tennis"; else -> "Soccer"
            }
            val h = "Home" + k + " Nick" + k; val a = "Away" + k + " Foe" + k
            out.add(SportData.Game("g" + k, lg, "x", 1_766_160_000L + k * 300, k % 3, "",
                SportData.Team(h, "Nick" + k, "H" + k, null, null, false), SportData.Team(a, "Foe" + k, "A" + k, null, null, false),
                tv = listOf("ESPN", "CBS", "FOX", "Prime Video", "ESPN+")[k % 5]))
        }
        return out
    }

    @Test fun overview_with209Games_isNeverEmpty_andBuildsImmediately() {
        val games = games209()
        val hub = HubCtx(HubNav(), playlist(), { _, _ -> }) { _, _ -> }
        val t0 = System.nanoTime()
        val m = buildOverview(SportRailLogic.filter(games, null), hub, null)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("overview build (unmatched) ms=" + ms)
        assertEquals(209, m.games.size)
        assertNotNull("overview must feature a game when 209 games are loaded", m.top)
        assertTrue("overview build took " + ms + " ms", ms < 500)
        SportWatch.matchAll(games, hub.live)
        val m2 = buildOverview(games, hub, null)
        assertEquals(209, m2.games.size)
        assertNotNull(m2.top)
    }

    @Test fun matchAll_209Games_4500Channels_withGuide_isFast() {
        val live = playlist()
        val games = games209()
        val now = 1_766_160_000L
        val progs: (Item) -> List<EpgEntry> = { c ->
            (0 until 12).map { j -> EpgEntry("Nick" + ((j + c.id.hashCode()).mod(209)) + " at Foe" + ((j * 7).mod(209)), "College basketball", now - 3600 + j * 3600, now + j * 3600) }
        }
        SportWatch.prewarm(live, progs, now)
        SportWatch.clearIndexes()
        var t0 = System.nanoTime()
        SportWatch.prewarm(live, progs, now)
        val pre = (System.nanoTime() - t0) / 1_000_000
        SportWatch.matchAll(games.take(3), live)
        SportWatch.clearIndexes(); SportWatch.prewarm(live, progs, now)
        t0 = System.nanoTime()
        SportWatch.matchAll(games, live)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("BENCH prewarm ms=" + pre + " matchAll 209x4500 ms=" + ms + " epgRecs=" + SportEpgIndex.size())
        assertEquals(209, games.count { SportWatch.isMatched(it) })
        assertTrue("matchAll 209x4500 took " + ms + " ms", ms < 1500)
    }

    @Test fun matchCenter_singleGameResolve_isMilliseconds_andFindsCbs() {
        val live = playlist()
        val now = 1_766_160_000L
        SportWatch.prewarm(live, { c -> (0 until 6).map { j -> EpgEntry("Show " + j, "", now + j * 3600, now + (j + 1) * 3600) } }, now)
        val g = SportData.Game("cbb-uk-unc", "College Basketball", "x", now + 1800, 0, "",
            SportData.Team("Kentucky Wildcats", "Wildcats", "UK", null, null, false),
            SportData.Team("North Carolina Tar Heels", "Tar Heels", "UNC", null, null, false), tv = "CBS")
        assertFalse(SportWatch.isMatched(g))
        val t0 = System.nanoTime()
        val hits = SportWatch.resolveAndPublish(g, live)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("single resolve ms=" + ms + " hits=" + hits.take(8).map { it.ch.title + "/" + it.ch.group + "/why=" + it.why + "/conf=" + it.conf + "/" + it.show })
        assertTrue(SportWatch.isMatched(g))
        assertTrue("single resolve took " + ms + " ms", ms < 300)
        val chans = SportWatch.channelsCached(g, live)
        assertTrue("CBS channels expected, got " + chans.map { it.title }.take(8), chans.any { SportBroadcast.channelKeys(it).contains("CBS") })
        assertTrue("CBS should lead, got " + chans.firstOrNull()?.title, SportBroadcast.channelKeys(chans.first()).contains("CBS"))
    }

    @Test fun myLocals_lexington_findsStations() {
        val catalog = DmaCatalog.get(ctx)
        val lex = catalog.markets.first { it.name == "Lexington" }
        val live = ArrayList(playlist())
        live.add(ch("wkyt", "USA - CBS LEXINGTON (WKYT) HD", "|NA| USA CBS"))
        live.add(ch("wlex", "USA - NBC LEXINGTON (WLEX) HD", "|NA| USA NBC"))
        live.add(ch("wtvq", "USA - ABC LEXINGTON (WTVQ) HD", "|NA| USA ABC"))
        live.add(ch("wdky", "USA - FOX LEXINGTON (WDKY) HD", "|NA| USA FOX"))
        val t0 = System.nanoTime()
        val r = LocalMatcher.channelsCached(lex, live, { it.title }, { it.group })
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("locals lexington ms=" + ms + " found=" + r.map { it.id })
        for (id in listOf("wkyt", "wlex", "wtvq", "wdky")) assertTrue("missing " + id + " in " + r.map { it.id }, r.any { it.id == id })
    }
}
