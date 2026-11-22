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

/** MR TV 2 (2.0.13 / 2.0.14): Fire TV Sports — per-load errors, pause during playback; leaders are not downloaded. */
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

    @Test fun nflAndCfbKeepPaths() {
        assertEquals("football/nfl", nfl.path)
        assertEquals("football/college-football", cfb.path)
    }

    @Test fun leadersAreNotDownloaded() = kotlinx.coroutines.runBlocking {
        assertTrue(SportLeaders.fetch(nfl).isEmpty())
        assertTrue(SportLeaders.fetch(cfb).isEmpty())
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
