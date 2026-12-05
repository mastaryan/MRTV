package com.ipvio.stream

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** 2.0.15: trim Sports/search caches on low-RAM devices and do not keep long EPG blurbs. */
class MemTrim2015Test {
    private fun item(id: String, t: String, group: String = "g") =
        Item(id, Kind.LIVE, t, null, "u$id", null, group)

    @Before fun setUp() {
        Mem.resetTierForTest()
        Mem.trimCaches()
    }

    @After fun tearDown() {
        Mem.resetTierForTest()
        Mem.trimCaches()
    }

    @Test fun epgIndexClipsLongDescriptions() {
        val short = SportEpgIndex.clip("Kentucky vs App State", "SEC Network")
        assertTrue(short.startsWith("Kentucky vs App State"))
        val blurb = "x".repeat(4_000)
        val clipped = SportEpgIndex.clip("Kentucky vs App State", blurb)
        assertEquals(SportEpgIndex.NORM_CHARS, clipped.length)
        assertTrue(clipped.startsWith("Kentucky vs App State"))
        val recs = listOf(EpgEntry("Kentucky vs App State", blurb, 1_000, 2_000))
        SportEpgIndex.prewarm(listOf(item("sec", "SP - SEC NETWORK HD", "Sports")), { recs }, 1_100)
        assertTrue(SportEpgIndex.size() >= 1)
        // Stored recs stay small even when the guide blurb is huge
        assertTrue(SportEpgIndex.size() * SportEpgIndex.NORM_CHARS < 4_000 * 10)
    }

    @Test fun lowRamTierUsesSmallerIndexAndCaches() {
        Mem.setTierForTest(0)
        assertEquals(1_500, SportEpgIndex.maxRecs())
        assertEquals(8_000, ChannelSearch.cap())
        Mem.setTierForTest(2)
        assertEquals(4_000, SportEpgIndex.maxRecs())
        assertEquals(40_000, ChannelSearch.cap())
    }

    @Test fun trimCachesDropsSearchAndBroadcastIndexes() {
        ChannelSearch.norm("Das Erste HD")
        ChannelSearch.norm("S.W.A.T.")
        assertTrue(ChannelSearch.cacheSize() >= 2)
        SportData.normCached("Kentucky vs App State")
        assertTrue(SportData.normCacheSize() >= 1)
        SportBroadcast.prewarm(listOf(item("espn", "ESPN HD", "Sports"), item("sec", "SEC Network", "Sports")))
        assertTrue(SportBroadcast.size() > 0)
        Mem.trimCaches()
        assertEquals(0, ChannelSearch.cacheSize())
        assertEquals(0, SportData.normCacheSize())
        assertEquals(0, SportBroadcast.size())
        assertEquals(0, SportEpgIndex.size())
    }
}
