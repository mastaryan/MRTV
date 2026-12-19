package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Scale2018Test {
    private fun ch(id: String, title: String, group: String) = Item(id, Kind.LIVE, title, null, "http://t.invalid/" + id + ".ts", id, group)

    var matchMs = -1L
    var matchAlloc = -1L
    var oneMs = -1L

    @Test fun scale() {
        SportWatch.clearIndexes(); SportData.clearCaches()
        val groups = listOf("|NA| USA SPORTS", "|NA| USA CBS", "|NA| USA ESPN+", "|NA| USA NCAA", "|NA| USA GENERAL", "|NA| USA ABC", "|NA| UK GENERAL", "|NA| USA NFL", "|NA| USA NBA")
        val live = (0 until 15000).map { i ->
            val t = when (i % 12) {
                0 -> "USA - ESPN HD"
                1 -> "US (ESPN+ " + (i % 300) + ") | Football: School" + (i % 150) + " Wildcats vs. School" + ((i + 1) % 150) + " Tigers"
                2 -> "USA - CBS " + (i % 30) + " CITY" + i + " (WAAA)"
                3 -> "USA - ABC " + (i % 40) + " CITY" + i + " (WBBB)"
                4 -> "USA - NFL NETWORK HD"
                5 -> "NCAA School" + (i % 150) + " WILDCATS"
                else -> "USA - Channel " + i + " HD"
            }
            ch("c" + i, t, groups[i % groups.size])
        }
        val games = (0 until 209).map { k ->
            val lg = when { k < 2 -> "NFL"; k < 6 -> "NBA"; k < 11 -> "College Football"; k < 20 -> "NHL"; k < 109 -> "College Basketball"; k < 186 -> "Women's College Basketball"; k < 188 -> "Tennis"; else -> "Soccer" }
            SportData.Game("g" + k, lg, "x", 1_766_160_000L + k * 300, k % 3, "",
                SportData.Team("School" + k + " Wildcats", "School" + k, "S" + k, null, null, false),
                SportData.Team("School" + (k + 300) + " Tigers", "School" + (k + 300), "T" + k, null, null, false),
                tv = listOf("ESPN", "CBS", "ABC, ESPN", "FOX", "ESPN+")[k % 5])
        }
        val now = 1_766_160_000L
        val progs: (Item) -> List<EpgEntry> = { c ->
            val h = c.id.hashCode()
            (0 until 8).map { j -> EpgEntry("School" + ((j + h).mod(150)) + " Wildcats at School" + ((j * 7 + h).mod(150)) + " Tigers", "College", now - 3600 + j * 3600, now + j * 3600) }
        }
        val tb = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        fun alloc() = tb.getThreadAllocatedBytes(Thread.currentThread().id)
        var a = alloc(); var t0 = System.nanoTime()
        SportWatch.prewarm(live, progs, now)
        println("SCALE prewarm ms=" + (System.nanoTime() - t0) / 1_000_000 + " allocMB=" + (alloc() - a) / 1_000_000 + " recs=" + SportEpgIndex.size())
        a = alloc(); t0 = System.nanoTime()
        SportWatch.matchAll(games, live)
        matchMs = (System.nanoTime() - t0) / 1_000_000; matchAlloc = (alloc() - a) / 1_000_000
        println("SCALE matchAll cold ms=" + matchMs + " allocMB=" + matchAlloc)
        SportWatch.clearIndexes(); SportWatch.prewarm(live, progs, now)
        a = alloc(); t0 = System.nanoTime()
        SportWatch.resolve(games[50], live)
        oneMs = (System.nanoTime() - t0) / 1_000_000
        println("SCALE one resolve ms=" + oneMs + " allocMB=" + (alloc() - a) / 1_000_000)
        // repeated prewarm like the 60 s slots loop
        a = alloc(); t0 = System.nanoTime()
        for (i in 0 until 5) SportWatch.prewarm(live, progs, now + 301)
        println("SCALE prewarm x5 new slot ms=" + (System.nanoTime() - t0) / 1_000_000 + " allocMB=" + (alloc() - a) / 1_000_000)
        SportWatch.clearIndexes(); SportWatch.prewarm(live, progs, now)
        val sc = live.filter { SportLogic.isSportChannel(it) }
        fun stage(name: String, f: (SportData.Game) -> Unit) {
            val a0 = alloc(); val s0 = System.nanoTime()
            for (g in games) f(g)
            println("STAGE " + name + " ms=" + (System.nanoTime() - s0) / 1_000_000 + " allocMB=" + (alloc() - a0) / 1_000_000)
        }
        stage("epgHits") { SportEpgIndex.hits(it) }
        stage("channelsFor") { SportData.channelsFor(it, sc) }
        stage("broadcast") { SportBroadcast.channelsForGame(it.league, it.tv, live, emptyList()) }
        stage("map") { SportChannelMap.channelsFor(it.league, it.tv, live, emptyList()) }
        stage("team") { SportWatch.teamChannels(it, live) }
        stage("league") { SportWatch.leagueChannels(it, live) }
        stage("isSportChannel") { live.count { c -> SportLogic.isSportChannel(c) } }
        SportWatch.clearIndexes(); SportWatch.prewarm(live, progs, now)
        stage("resolve") { SportWatch.resolve(it, live) }
        stage("resolveAgain") { SportWatch.resolve(it, live) }
        SportWatch.clearIndexes(); SportWatch.prewarm(live, progs, now)
        stage("matchAllAgain") { }
        stage("keys") { SportBroadcast.channelKeys(live[1]) }
        stage("tier") { SportBroadcast.channelTier(live[1]) }
        stage("eventConf") { SportWatch.eventConf(it, live[1]) }
        stage("bcKeys") { SportBroadcast.broadcastKeys(it.tv) }
        var eh = 0; for (g in games) eh += SportEpgIndex.hits(g).size
        val scl = live.filter { SportLogic.isSportChannel(it) }
        var cf = 0; for (g in games) cf += SportData.channelsFor(g, scl).size
        var bh = 0; for (g in games) bh += SportBroadcast.channelsForGame(g.league, g.tv, live, emptyList()).size
        var bc = 0; for (g in games) bc += SportBroadcast.channelsForGame(g.league, SportChannelMap.linearParts(g.tv).joinToString(", ").ifBlank { g.tv }, live, emptyList()).size
        for (tier in listOf(0)) {
            Mem.setTierForTest(tier)
            SportData.clearCaches(); SportWatch.clearIndexes(); SportWatch.prewarm(live, progs, now)
            val a0 = alloc(); val s0 = System.nanoTime()
            SportWatch.matchAll(games, live)
            println("TIER " + tier + " matchAll ms=" + (System.nanoTime() - s0) / 1_000_000 + " allocMB=" + (alloc() - a0) / 1_000_000 + " normCache=" + SportData.normCacheSize())
        }
        Mem.setTierForTest(-1)
        println("COUNT epgHits=" + eh + " chanFor=" + cf + " broadcast=" + bh + " sportCh=" + scl.size)
        println("SCALE sportCh=" + live.count { SportLogic.isSportChannel(it) } + " normCache=" + SportData.normCacheSize())
        assertEquals(209, games.count { SportWatch.isMatched(it) })
        assertTrue("matchAll 209x15000 took " + matchMs + " ms", matchMs in 0..4000)
        assertTrue("matchAll allocated " + matchAlloc + " MB", matchAlloc in 0..1500)
        assertTrue("single resolve took " + oneMs + " ms", oneMs in 0..150)
    }
}
