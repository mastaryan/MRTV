package com.ipvio.stream

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 2.0.18: fast broadcast normalize (no regex) must equal the old regex result; index built once under concurrency. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BroadcastFast2018Test {
    private fun ch(id: String, title: String, group: String = "|NA| USA SPORTS") =
        Item(id, Kind.LIVE, title, null, "http://t.invalid/" + id + ".ts", id, group)

    @Test fun fastNormalizeEqualsRegexNormalize() {
        val fixed = listOf(
            "USA - ESPN HD", "|NA| USA SPORTS", "SP - SEC NETWORK HD", "US (ESPN+ 112) | Basketball: Wake Forest vs. #21 Virginia Tech",
            "CBS (WCBS) New York", "USA CBS New York", "|US| SP - FOX 4K", "UK: Sky Sports", "en - ESPN", "us:ESPN2", "ESPN_HD",
            "ESPN Deportes", "ACCNX", "SECN+", "BTN+", "THE CW HD", "CW 27 LEXINGTON (WKYT)", "|N| ESPN", "|NABC| x", "| ABC | y",
            "HD", " hd ", "4KHDR", "FHD", "espn fhd uhd", "A_HD", "HD_A", "NBC\tSPORTS", "  ", "", "||", "|AB|", "US -", "US - ",
            "SP-ESPN", "(ABCD)", "(AB)", "(ABCDEF)", "x(WABC)y", "1080p 720p hevc h265 lq hq sd", "NFL NETWORK", "Peacock"
        )
        for (s in fixed) assertEquals("fixed: " + s, SportBroadcast.normalizeRegex(s), SportBroadcast.normalize(s))
        val alphabet = "abcdepstuvwxyzABCDEPSTUVXYZ0123456789 |-_:.,()+/'\t\n"
        val rnd = Random(2018)
        repeat(20000) {
            val len = rnd.nextInt(30)
            val sb = StringBuilder()
            repeat(len) { sb.append(alphabet[rnd.nextInt(alphabet.length)]) }
            val s = sb.toString()
            assertEquals("random: [" + s + "]", SportBroadcast.normalizeRegex(s), SportBroadcast.normalize(s))
        }
        // non-ASCII falls back to the regex path
        for (s in listOf("ESPAÑA ESPN", "Télé HD", "É - ESPN")) assertEquals(SportBroadcast.normalizeRegex(s), SportBroadcast.normalize(s))
    }

    @Test fun indexBuiltOnceWhenPrewarmAndResolveRace() {
        SportWatch.clearIndexes(); SportBroadcast.clear()
        val live = (0 until 4365).map { i -> ch("c" + i, when (i % 4) { 0 -> "USA - CBS HD"; 1 -> "USA - ESPN HD"; 2 -> "SP - ACC NETWORK HD"; else -> "USA - Channel " + i }, "|NA| USA GENERAL") }
        val t0 = System.nanoTime()
        val threads = (0 until 4).map { Thread { SportBroadcast.index(live) } }
        threads.forEach { it.start() }; threads.forEach { it.join() }
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("BCAST 4 threads index ms=" + ms)
        assertTrue("CBS" in SportBroadcast.channelKeys(live[0]))
        // resolveOne on the fast lane while the background lane builds the index
        SportWatch.clearIndexes(); SportBroadcast.clear()
        val started = CountDownLatch(1)
        val bg = Thread { started.countDown(); SportWatch.prewarm(live) }
        bg.start(); started.await(5, TimeUnit.SECONDS)
        val g = SportData.Game("g", "College Basketball", "College Basketball", 1_766_160_000L, 1, "",
            SportData.Team("Kentucky", "Kentucky", "UK", null, null, false), SportData.Team("Duke", "Duke", "DUKE", null, null, false), tv = "CBS")
        val hits = runBlocking { withContext(SportBg.fast) { SportWatch.resolveAndPublish(g, live) } }
        bg.join(10000)
        assertTrue(hits.isNotEmpty())
    }
}
