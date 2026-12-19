package com.ipvio.stream

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 2.0.18: single-game launch on the fast lane, lean cold prewarm. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Launch2018Test {
    private val start = 1_766_160_000L

    @Before fun setup() {
        val ctx = RuntimeEnvironment.getApplication()
        DeadLinks.init(ctx); DeadLinks.clear(ctx)
        SportWatch.setLocalHints(emptyList()); SportWatch.clearIndexes(); SportData.clearCaches()
        SportChannelMap.use(SportChannelMap.parse(java.io.File("src/main/assets/mrtv2-sport-channels.json").readText()))
    }

    @After fun tearDown() { SportWatch.clearIndexes(); SportData.clearCaches(); SportChannelMap.resetForTest() }

    private fun ch(id: String, title: String, group: String = "|NA| USA SPORTS") =
        Item(id, Kind.LIVE, title, null, "http://t.invalid/" + id + ".ts", id, group)
    private fun team(n: String) = SportData.Team(n, n, n.take(3).uppercase(), null, null, false, id = n)
    private fun game(id: String, home: String, away: String, tv: String) =
        SportData.Game(id, "College Basketball", "College Basketball", start, 1, "", team(home), team(away), tv = tv)

    @Test fun singleGameResolvesWhileBackgroundLaneIsBusy() {
        val live = listOf(ch("cbs", "USA - CBS HD", "|NA| USA CBS"), ch("espn", "USA - ESPN HD"))
        val g = game("uk", "Kentucky", "Duke", "CBS")
        val busy = CountDownLatch(1)
        val release = CountDownLatch(1)
        // occupy the background Sports lane like a long cold prewarm
        val bg = Thread { runBlocking { withContext(SportBg.dispatcher) { busy.countDown(); release.await(20, TimeUnit.SECONDS) } } }
        bg.start()
        assertTrue(busy.await(5, TimeUnit.SECONDS))
        try {
            val t0 = System.nanoTime()
            val hits = runBlocking { withContext(SportBg.fast) { SportWatch.resolveAndPublish(g, live) } }
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertTrue("fast lane waited " + ms + " ms", ms < 2000)
            assertTrue("CBS missing: " + hits.map { it.ch.id }, hits.any { it.ch.id == "cbs" })
            assertTrue(SportWatch.isMatched(g))
        } finally { release.countDown(); bg.join(5000) }
    }

    @Test fun singleGameResolvesBeforeAnyPrewarmOrGuideIndex() {
        SportWatch.clearIndexes()
        val live = listOf(ch("cbs", "USA - CBS HD", "|NA| USA CBS"), ch("ukev", "US (ESPN+ 101) | Basketball: Kentucky vs. Duke", "|NA| USA ESPN+"))
        val g = game("uk2", "Kentucky", "Duke", "CBS")
        assertEquals(0, SportEpgIndex.size())
        val hits = SportWatch.resolveAndPublish(g, live)
        assertEquals("cbs", hits.first().ch.id)
    }

    @Test fun prewarmGuideLookupsHappenOnceAndLiveFlagsOnlyForEventChannels() {
        val live = (0 until 600).map { i ->
            when (i % 3) {
                0 -> ch("c" + i, "USA - ESPN HD")
                1 -> ch("c" + i, "US (ESPN+ " + i + ") | Basketball: School A vs. School B", "|NA| USA ESPN+")
                else -> ch("c" + i, "USA - Channel " + i, "|NA| USA GENERAL")
            }
        }
        val calls = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val progs: (Item) -> List<EpgEntry> = { c ->
            calls.merge(c.id, 1, Int::plus)
            listOf(EpgEntry("School A vs. School B", "", start - 600, start + 3600))
        }
        SportWatch.clearIndexes()
        SportWatch.prewarm(live, progs, start)
        val eventIds = live.filter { LiveFlags.eventTitle(it.title) }.map { it.id }.toSet()
        for (c in live) {
            val n = calls[c.id] ?: 0
            assertEquals("lookups for " + c.title, if (c.id in eventIds) 2 else 1, n)
        }
        assertTrue(eventIds.isNotEmpty())
        // second prewarm in the same 5-minute bucket: nothing at all
        val before = calls.values.sum()
        SportWatch.prewarm(live, progs, start + 61)
        assertEquals(before, calls.values.sum())
    }
}
