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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SportsFast2018Test {
    private lateinit var ctx: android.content.Context

    @Before fun setup() {
        ctx = RuntimeEnvironment.getApplication()
        DeadLinks.init(ctx)
        DeadLinks.clear(ctx)
        SportWatch.setSlots(emptyList())
        SportWatch.setLocalHints(emptyList())
        SportWatch.clearIndexes()
        SportData.clearCaches()
        SportFix.map.clear()
    }

    @After fun tearDown() {
        SportWatch.clearIndexes()
        SportData.clearCaches()
    }

    private fun ch(id: String, title: String, group: String = "|NA| USA SPORTS") =
        Item(id, Kind.LIVE, title, null, "http://t.invalid/$id.ts", id, group)

    private fun team(name: String, short: String, abbr: String) =
        SportData.Team(name, short, abbr, null, null, false, id = abbr)

    @Test fun epgDiskCache_roundTrip_freshness_andMemoryStop() {
        val f = File(ctx.cacheDir, "test_epg_cache_2018.bin")
        f.delete()
        val uHash = EpgDiskCache.urlsHash(listOf("http://a.invalid/epg.xml"))
        val wHash = EpgDiskCache.wantedHash(setOf("espn.us", "cbs.us"))
        val now = 1_700_000_000_000L
        val progs = mapOf(
            "espn.us" to listOf(EpgEntry("Celtics at Knicks", "NBA Live", 1_700_000_000L, 1_700_007_200L)),
            "cbs.us" to listOf(EpgEntry("Chiefs vs Bills", "NFL", 1_700_000_000L, 1_700_010_800L))
        )
        assertTrue(EpgDiskCache.write(f, uHash, wHash, now, progs))

        val fresh = EpgDiskCache.read(f, uHash, wHash, now + 6L * 3600L * 1000L)
        assertNotNull(fresh)
        assertTrue(fresh!!.fresh)
        assertEquals(2, fresh.progs.size)
        assertEquals("Celtics at Knicks", fresh.progs["espn.us"]!!.first().title)

        val stale = EpgDiskCache.read(f, uHash, wHash, now + 13L * 3600L * 1000L)
        assertNotNull(stale)
        assertFalse(stale!!.fresh)

        assertNull(EpgDiskCache.read(f, uHash + 1, wHash, now + 1000L))
        f.delete()
    }

    @Test fun sportWatch_oneMinuteSlotTickDoesNotWipeCachedChannels() {
        val live = listOf(ch("espn", "USA - ESPN HD"))
        val g = SportData.Game(
            "nba-1", "NBA", "Basketball", 1_700_000_000L, 1, "",
            team("Boston Celtics", "Celtics", "BOS"),
            team("New York Knicks", "Knicks", "NYK"),
            tv = "ESPN"
        )
        assertFalse(SportWatch.isMatched(g))
        SportWatch.matchAll(listOf(g), live)
        assertTrue(SportWatch.isMatched(g))
        assertEquals(listOf("espn"), SportWatch.channelsCached(g, live).map { it.id })

        SportWatch.setSlots(emptyList())
        assertEquals(listOf("espn"), SportWatch.channelsCached(g, live).map { it.id })

        SportWatch.setLocalHints(listOf("New York"))
        assertEquals(listOf("espn"), SportWatch.channelsCached(g, live).map { it.id })
    }

    @Test fun sportEpgIndex_tokenLookupFindsGameAndTracksContentVersion() {
        val nowSec = 1_700_000_000L
        val espn = ch("espn", "USA - ESPN HD")
        val other = ch("cnn", "USA - CNN", "|NA| USA NEWS")
        val live = listOf(espn, other)
        val v0 = SportEpgIndex.contentVersion
        SportEpgIndex.prewarm(live, { c ->
            if (c.id == "espn") listOf(EpgEntry("Boston Celtics vs New York Knicks", "NBA", nowSec - 600, nowSec + 7200))
            else emptyList()
        }, nowSec)
        val v1 = SportEpgIndex.contentVersion
        assertTrue("contentVersion must bump when index content changes", v1 > v0)

        val g = SportData.Game(
            "nba-epg", "NBA", "Basketball", nowSec, 1, "",
            team("Boston Celtics", "Celtics", "BOS"),
            team("New York Knicks", "Knicks", "NYK"),
            tv = "ESPN"
        )
        val hits = SportEpgIndex.hits(g)
        assertEquals(1, hits.size)
        assertEquals("espn", hits.first().ch.id)

        SportEpgIndex.prewarm(live, { c ->
            if (c.id == "espn") listOf(EpgEntry("Boston Celtics vs New York Knicks", "NBA", nowSec - 600, nowSec + 7200))
            else emptyList()
        }, nowSec + 600)
        assertEquals(v1, SportEpgIndex.contentVersion)
    }
}
