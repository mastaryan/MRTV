package com.ipvio.stream

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Perf2018Test {
    private fun ch(id: String, title: String, group: String) = Item(id, Kind.LIVE, title, null, "http://t.invalid/" + id + ".ts", id, group)

    @Test fun perf() {
        SportWatch.clearIndexes(); SportData.clearCaches()
        val groups = listOf("|NA| USA SPORTS", "|NA| USA CBS", "|NA| USA ESPN+", "|NA| USA NCAA", "|NA| USA GENERAL", "|NA| USA ABC", "|NA| UK GENERAL", "|NA| USA NFL", "|NA| USA NBA")
        val live = (0 until 4365).map { i ->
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
        val now = 1_766_160_000L
        // ~1500 epg entries spread over channels, ~8 per channel for some
        val withEpg = 190
        val progs: (Item) -> List<EpgEntry> = { c ->
            val idx = c.id.substring(1).toInt()
            if (idx >= withEpg) emptyList() else {
                val h = idx
                (0 until 8).map { j -> EpgEntry("School" + ((j + h).mod(150)) + " Wildcats at School" + ((j * 7 + h).mod(150)) + " Tigers", "College", now - 3600 + j * 3600, now + j * 3600) }
            }
        }
        fun time(name: String, f: () -> Unit) { val t = System.nanoTime(); f(); println("PERF " + name + " ms=" + (System.nanoTime() - t) / 1_000_000) }
        time("channelmap init") { SportChannelMap.init(org.robolectric.RuntimeEnvironment.getApplication()) }
        time("broadcast index") { SportBroadcast.prewarm(live) }
        time("map index") { SportChannelMap.prewarm(live) }
        SportWatch.clearIndexes()
        time("cold prewarm") { SportWatch.prewarm(live, progs, now) }
        println("PERF recs=" + SportEpgIndex.size())
        time("sportChannels via prewarm(no epg)") { SportWatch.prewarm(live) }
        time("sportChannels via prewarm(no epg) 2") { SportWatch.prewarm(live) }
        time("broadcast prewarm again") { SportBroadcast.prewarm(live) }
        time("map prewarm again") { SportChannelMap.prewarm(live) }
        println("PERF mapIdx=" + SportChannelMap.index(live).size + " version=" + SportChannelMap.current().version + " sportCh=" + live.count { SportLogic.isSportChannel(it) })
        SportChannelMap.clearIndex(); time("map index rebuild") { SportChannelMap.prewarm(live) }
        SportBroadcast.clear(); time("broadcast rebuild") { SportBroadcast.prewarm(live) }
        time("channelKeys x4365") { for (x in live) SportBroadcast.channelKeys(x) }
        time("warm prewarm") { SportWatch.prewarm(live, progs, now) }
        time("warm prewarm +61s") { SportWatch.prewarm(live, progs, now + 61) }
        time("isSportChannel scan") { live.count { SportLogic.isSportChannel(it) } }
        time("isSportEvent x1500") { for (i in 0 until 1500) SportLogic.isSportEvent("School1 Wildcats at School2 Tigers") }
        time("norm cold x4365") { SportData.clearCaches(); for (c in live) SportData.norm(c.title) }
        time("eventTitle scan") { for (c in live) LiveFlags.eventTitle(c.title) }
        time("LiveFlags prewarm +61s") { LiveFlags.prewarm(live, progs, now + 61) }
        time("epgindex prewarm +301s") { SportEpgIndex.prewarm(live, progs, now + 301) }
    }
}
