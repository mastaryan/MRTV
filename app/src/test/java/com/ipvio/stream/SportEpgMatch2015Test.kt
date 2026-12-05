package com.ipvio.stream

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * 2.0.15: game-to-channel matching is EPG-first, then the network index, then the GitHub channel map.
 * Dead and mismatched event listings are flagged and not auto-started. The 20k-channel index stays one-time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SportEpgMatch2015Test {
    private val start = 1_800_000_000L
    private var n = 0
    private lateinit var ctx: android.content.Context

    @Before fun setup() {
        ctx = RuntimeEnvironment.getApplication()
        DeadLinks.init(ctx)
        DeadLinks.clear(ctx)
        SportWatch.setSlots(emptyList())
        SportWatch.setLocalHints(emptyList())
        SportWatch.clearIndexes()
        SportChannelMap.use(SportChannelMap.parse(File("src/main/assets/mrtv2-sport-channels.json").readText()))
        n = 0
    }

    @After fun tearDown() {
        DeadLinks.clear(ctx)
        SportWatch.setLocalHints(emptyList())
        SportWatch.clearIndexes()
        SportChannelMap.resetForTest()
    }

    private fun ch(id: String, title: String, group: String, tvg: String? = null, url: String = "http://t.invalid/$id.ts") =
        Item(id, Kind.LIVE, title, null, url, null, group, tvgId = tvg)

    private fun team(name: String, short: String, abbr: String = short.take(3).uppercase()) =
        SportData.Team(name, short, abbr, null, null, false)

    private fun game(home: String, away: String, hs: String, ashort: String, tv: String, state: Int = 1, id: String = "kyapp") =
        SportData.Game(id, "College Football", "College Football", start, state, "", team(home, hs), team(away, ashort), tv = tv)

    @Test fun aliases_appStateMatchesAppalachianState() {
        val g = game("Kentucky Wildcats", "Appalachian State Mountaineers", "Kentucky", "App State", "SEC Network")
        assertTrue("alias must match guide wording", SportData.matches(g, "Kentucky vs Appalachian State"))
        assertTrue(SportData.matches(g, "Kentucky Wildcats at App State"))
        assertTrue("APP" in SportData.keys(g.away) || SportData.keys(g.away).any { it.contains("appalachian") })
    }

    @Test fun kentuckyAppState_epgPicksSecNetwork_notTeamOrStaleOrDead() {
        val sec = ch("sec", "SP - SEC NETWORK HD", "|NA| USA SPORTS", "secn.us")
        val ky = ch("ky", "NCAA KENTUCKY WILDCATS", "|NA| USA NCAA")
        val stale = ch("stale", "NCAAF 17: Kentucky vs App State", "|NA| USA NCAA", "evt.us")
        val espn = ch("espn", "USA ESPN HD", "|NA| USA SPORTS", "espn.us")
        val dead = ch("secd", "SEC NETWORK SD", "|NA| USA SPORTS", "secn-sd.us")
        DeadLinks.fail(ctx, dead.url, true)
        val live = listOf(ky, stale, dead, espn, sec)
        val g = game("Kentucky Wildcats", "Appalachian State Mountaineers", "Kentucky", "App State", "SEC Network")
        val progs: (Item) -> List<EpgEntry> = { ch ->
            when (ch.tvgId) {
                "secn.us" -> listOf(EpgEntry("Kentucky vs Appalachian State", "SEC", start - 300, start + 10_800))
                "evt.us" -> listOf(EpgEntry("World News Tonight", "", start - 600, start + 2_400))
                "espn.us" -> listOf(EpgEntry("NBA Tonight", "", start - 100, start + 3_600))
                else -> emptyList()
            }
        }
        SportWatch.prewarm(live, progs, start)
        LiveFlags.prewarm(live, progs, start)
        val hits = SportWatch.resolve(g, live)
        val play = SportWatch.playable(hits)
        assertEquals("SP - SEC NETWORK HD", play.first().title)
        assertEquals(1, hits.first { it.ch.id == "sec" }.why)
        assertTrue("team channel is not autoplay first", play.first().id != "ky")
        assertTrue("stale event is not autoplay first", play.first().id != "stale")
        assertTrue("dead SEC copy is not autoplay first", play.first().id != "secd")
        assertTrue(DeadLinks.isDead(dead.url))
        assertEquals(LiveFlags.STALE, LiveFlags.of(stale))
        assertTrue(LiveFlags.isFlagged(stale) || LiveFlags.isFlagged(dead))
    }

    @Test fun withoutGuide_networkBeatsTeamChannel_mapPrefersSec() {
        val sec = ch("sec", "SP - SEC NETWORK HD", "|NA| USA SPORTS")
        val ky = ch("ky", "NCAA KENTUCKY WILDCATS", "|NA| USA NCAA")
        val espn = ch("espn", "USA ESPN HD", "|NA| USA SPORTS")
        val live = listOf(ky, espn, sec)
        val g = game("Kentucky Wildcats", "Appalachian State Mountaineers", "Kentucky", "App State", "SEC Network", state = 0)
        SportWatch.prewarm(live)
        val hits = SportWatch.resolve(g, live)
        val play = SportWatch.playable(hits)
        assertEquals("SP - SEC NETWORK HD", play.first().title)
        assertTrue(hits.any { it.ch.id == "sec" && (it.why == 4 || it.why == 5) })
        assertTrue(hits.first { it.ch.id == "sec" }.conf > hits.first { it.ch.id == "ky" }.conf)
    }

    @Test fun streamingOnlyBroadcast_isNotMappedToLinearEspn() {
        val espn = ch("espn", "USA ESPN HD", "|NA| USA SPORTS")
        val plus = ch("plus", "ESPN+ HD", "|NA| USA SPORTS")
        val g = game("Kentucky Wildcats", "Appalachian State Mountaineers", "Kentucky", "App State", "ESPN+", state = 0)
        SportWatch.prewarm(listOf(espn, plus))
        val hits = SportWatch.resolve(g, listOf(espn, plus))
        // Linear ESPN must not win a streaming-only listing; a channel actually named ESPN+ may still match the map/name
        assertFalse(hits.filter { it.conf >= 35 }.any { it.ch.id == "espn" })
    }

    @Test fun searchAndCategory_demoteDeadAndStale() {
        val good = ch("sec", "SP - SEC NETWORK HD", "|NA| USA SPORTS", "secn.us")
        val stale = ch("stale", "Kentucky vs App State", "|NA| USA NCAA", "evt.us")
        val dead = ch("dead", "USA ESPN HD", "|NA| USA SPORTS")
        DeadLinks.fail(ctx, dead.url, true)
        val live = listOf(stale, dead, good)
        val progs: (Item) -> List<EpgEntry> = { ch ->
            when (ch.tvgId) {
                "evt.us" -> listOf(EpgEntry("World News Tonight", "", start - 600, start + 2_400))
                "secn.us" -> listOf(EpgEntry("Kentucky vs Appalachian State", "", start - 300, start + 10_800))
                else -> emptyList()
            }
        }
        LiveFlags.prewarm(live, progs, start)
        val demoted = LiveFlags.demote(live)
        assertEquals("SP - SEC NETWORK HD", demoted.first().title)
        assertTrue(demoted.last().id == "stale" || demoted.takeLast(2).map { it.id }.containsAll(listOf("stale", "dead")))
        val search = LiveFlags.demote(ChannelSearch.filter(live, "kentucky"))
        if (search.isNotEmpty() && search.any { it.id == "sec" || it.id == "stale" }) {
            assertTrue(search.indexOfFirst { it.id == "stale" } >= search.indexOfFirst { !LiveFlags.isFlagged(it) }.coerceAtLeast(0) || search.last().id == "stale")
        }
    }

    @Test fun matchAll_isIndexLookup_on20kChannels() {
        val live = ArrayList<Item>(20_200)
        for (i in 0 until 20_000) live.add(ch("u$i", "USA - RANDOM CHANNEL $i HD", "|NA| USA GENERAL"))
        live.add(ch("sec", "SP - SEC NETWORK HD", "|NA| USA SPORTS", "secn.us"))
        live.add(ch("espn", "USA ESPN HD", "|NA| USA SPORTS"))
        val games = (1..20).map { game("Kentucky Wildcats", "Appalachian State Mountaineers", "Kentucky", "App State", "SEC Network", id = "g$it") }
        val progs: (Item) -> List<EpgEntry> = { ch ->
            if (ch.tvgId == "secn.us") listOf(EpgEntry("Kentucky vs Appalachian State", "", start - 300, start + 10_800)) else emptyList()
        }
        val t0 = System.nanoTime()
        SportWatch.prewarm(live, progs, start)
        val indexMs = (System.nanoTime() - t0) / 1_000_000.0
        val t1 = System.nanoTime()
        SportWatch.matchAll(games, live)
        val matchMs = (System.nanoTime() - t1) / 1_000_000.0
        val t2 = System.nanoTime()
        val cached = games.map { SportWatch.channelsCached(it, live) }
        val lookupMs = (System.nanoTime() - t2) / 1_000_000.0
        assertTrue(cached[0].any { it.title.contains("SEC") })
        assertTrue("index ${indexMs}ms", indexMs < 5_000)
        assertTrue("matchAll ${matchMs}ms", matchMs < 2_000)
        assertTrue("cached lookups ${lookupMs}ms", lookupMs < 200)
    }

    @Test fun secNetworkIsASportsChannel() {
        assertTrue(SportLogic.isSportChannel(ch("sec", "SP - SEC NETWORK HD", "|NA| USA GENERAL")))
        assertTrue(SportLogic.isSportChannel(ch("acc", "ACC Network", "|NA| USA GENERAL")))
        assertTrue(SportLogic.isSportEvent("NCAAF Kentucky vs App State"))
    }
}
