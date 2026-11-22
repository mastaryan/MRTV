package com.ipvio.stream

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

/** MR TV 2 (2.0.13): Fire TV Sports — stream-parse leaders, per-load errors, pause during playback. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Sports2013Test {
    private val nfl get() = SportData.league("NFL")!!
    private val cfb get() = SportData.league("College Football")!!
    private val cbase get() = SportData.league("College Baseball")!!
    private val ymd = "20261122"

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

    @Test fun nflAndCfbKeepLeaders() {
        assertTrue(nfl.leaders)
        assertTrue(cfb.leaders)
        assertEquals("football/nfl", nfl.path)
        assertEquals("football/college-football", cfb.path)
    }

    @Test fun streamLeadersKeepsTop25AndSkipsBulk() {
        val junk = "x".repeat(200_000)
        val rows = (1..30).joinToString(",") { i ->
            """{"value":$i.0,"displayValue":"$i yds","athlete":{"id":"$i","displayName":"Player $i","team":{"displayName":"Team $i","logo":"http://l/$i"}}}"""
        }
        val json = """{"junk":"$junk","stats":[{"name":"passingYards","displayName":"Passing Yards","ignored":"$junk","leaders":[$rows]}]}"""
        val cats = SportLeadersParse.parse(json)
        assertEquals(1, cats.size)
        assertEquals("passingYards", cats[0].name)
        assertEquals("Passing Yards", cats[0].title)
        assertEquals(25, cats[0].leaders.size)
        assertEquals("Player 1", cats[0].leaders.first().name)
        assertEquals("1", cats[0].leaders.first().value)
        assertEquals("Team 1", cats[0].leaders.first().team)
        assertEquals("http://l/1", cats[0].leaders.first().teamLogo)
        assertEquals("Player 25", cats[0].leaders.last().name)
        assertEquals(30, """"displayName":"Player """.toRegex().findAll(json).count())
    }

    @Test fun failedLeagueShowsErrorEvenIfAnotherLeagueReturnsEmpty() {
        SportData.putForTest(nfl, ymd, emptyList(), ok = false)
        SportData.putForTest(cbase, ymd, emptyList(), ok = true)
        val ls = listOf(nfl, cbase)
        assertTrue(SportData.loadFailed(nfl, ymd))
        assertFalse(SportData.loadFailed(cbase, ymd))
        assertTrue(SportData.anyFailed(ls, ymd))
        SportData.putForTest(nfl, ymd, listOf(dummy(nfl)), ok = true)
        assertFalse(SportData.anyFailed(listOf(nfl, cbase), ymd))
    }

    @Test fun throttledStreamAbortsWhilePlaying() {
        AppNav.streamPlaying = true
        val src = ThrottledInputStream(ByteArrayInputStream("abcdefghij".toByteArray()), pause = { AppNav.streamPlaying }, sleepMs = 0)
        try {
            src.read(ByteArray(8))
            fail("expected PlaybackAbortException")
        } catch (_: PlaybackAbortException) { }
        AppNav.streamPlaying = false
        val ok = ThrottledInputStream(ByteArrayInputStream("abcdefghij".toByteArray()), pause = { AppNav.streamPlaying }, sleepMs = 0)
        assertEquals(8, ok.read(ByteArray(8)))
    }

    @Test fun liveNflScoreboardParsesWhenFilePresent() {
        val f = File("/tmp/nfl-scoreboard-today.json")
        if (!f.exists()) return
        val viaString = SportData.parse(f.readText(), nfl)
        assertTrue("expected around 11 NFL games today, got ${viaString.size}", viaString.size >= 10)
        assertTrue(viaString.all { it.home.name.isNotBlank() && it.away.name.isNotBlank() && it.start > 0 })
        assertTrue(viaString.all { it.league == "NFL" })
        assertEquals(11, viaString.size)
    }

    private fun dummy(l: SportData.League): SportData.Game {
        val t = SportData.Team("A", "A", "A", null, null, false, id = "1")
        return SportData.Game("1", l.name, l.catName, 1_800_000_000L, 0, "", t, t)
    }
}
