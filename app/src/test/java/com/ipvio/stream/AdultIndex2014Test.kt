package com.ipvio.stream

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** MR TV 2 (2.0.14): adult detection is computed once and then looked up by id / group. */
class AdultIndex2014Test {
    @Before fun setup() { AdultContent.resetForTest() }
    @After fun tearDown() { AdultContent.resetForTest() }

    private fun ch(id: String, title: String, group: String, kind: Kind = Kind.LIVE) =
        Item(id, kind, title, null, "http://h/${kind.name.lowercase()}/u/p/$id", null, group)

    @Test fun indexMatchesPerItemRulesAndKeywordHide() {
        val list = listOf(
            ch("n0", "USA Network", "|NA| USA GENERAL"),
            ch("a1", "XX: Hot Channel", "FOR ADULTS"),
            ch("a2", "Hot Movie", "VOD - ADULT +18", Kind.MOVIE),
            ch("a3", "Something XXX", "VOD - ACTION [EN]", Kind.MOVIE),
            ch("n1", "Hot Shots (1991)", "VOD - ACTION [EN]", Kind.MOVIE),
            ch("n2", "USA - ADULT SWIM HD", "Musik")
        )
        // Before index, the public rules still work
        assertFalse(AdultContent.isAdult(list[0]))
        assertTrue(AdultContent.isAdult(list[1]))
        assertTrue(AdultContent.isAdult(list[2]))
        assertTrue(AdultContent.isAdult(list[3]))
        assertFalse(AdultContent.isAdult(list[4]))
        assertFalse(ParentalLogic.isAdult("Musik", "USA - ADULT SWIM HD"))

        AdultContent.index(list)
        for (i in list) {
            val expected = AdultContent.isAdultGroup(i.kind, i.group) || ParentalLogic.isAdult(i.group, i.title)
            // Re-read through the index path
            assertEquals(i.title, expected, i.id in AdultContent.idsOf(list))
        }
        assertTrue(AdultContent.hasAdultLive(list))
        assertEquals(listOf("a1"), AdultContent.adultLive(list).map { it.id })
        assertEquals(listOf("n0", "n1", "n2"), AdultContent.strip(list).map { it.id })
        // Hide uses keyword rules only (title/group regex), same as the old Parental.filter
        val hidden = Parental.filter(list)
        val keyword = list.filterNot { ParentalLogic.isAdult(it.group, it.title) }
        assertEquals(keyword.map { it.id }, hidden.map { it.id })
    }

    @Test fun groupCacheTreatsWholeAdultCategoryAsAdult() {
        assertTrue(AdultContent.isAdultGroup(Kind.LIVE, "FOR ADULTS"))
        assertTrue(AdultContent.isAdultGroup(Kind.MOVIE, "VOD - ADULT +18"))
        assertFalse(AdultContent.isAdultGroup(Kind.LIVE, "|NA| USA GENERAL"))
    }

    /**
     * Sanity check for the Live TV category-switch freeze: a 20,000-channel playlist used to be
     * walked 2–3 times per move with regex adult checks. After [AdultContent.index], the same work
     * is id-set lookups. Results must match; the cached passes must be clearly cheaper.
     */
    @Test fun categorySwitchOnTwentyThousandChannels_isCachedAndFaster() {
        val groups = (1..80).map { "|NA| USA CAT $it" }
        val list = ArrayList<Item>(20_000)
        for (i in 0 until 19_000) list.add(ch("n$i", "USA Channel $i HD", groups[i % groups.size]))
        for (i in 0 until 1_000) list.add(ch("a$i", "XX: Adult Channel $i", "|XX| ADULTS"))

        fun oldPass(): Triple<Boolean, Int, Int> {
            val has = list.any { it.kind == Kind.LIVE && (LiveCats.looksAdult(it.group) || ParentalLogic.isAdult(it.group, it.title)) }
            val adults = list.filter { it.kind == Kind.LIVE && (LiveCats.looksAdult(it.group) || ParentalLogic.isAdult(it.group, it.title)) }
            val stripped = list.filterNot { LiveCats.looksAdult(it.group) || ParentalLogic.isAdult(it.group, it.title) }
            return Triple(has, adults.size, stripped.size)
        }
        fun newPass(): Triple<Boolean, Int, Int> {
            val adults = AdultContent.adultLive(list)
            val ids = AdultContent.idsOf(list)
            val stripped = if (ids.isEmpty()) list else list.filter { it.id !in ids }
            return Triple(adults.isNotEmpty(), adults.size, stripped.size)
        }

        var expected: Triple<Boolean, Int, Int>? = null
        val t0 = System.nanoTime()
        repeat(3) {
            AdultContent.resetForTest()
            LiveCats.resetForTest()
            expected = oldPass()
        }
        val uncachedNs = System.nanoTime() - t0

        AdultContent.resetForTest()
        LiveCats.resetForTest()
        val tIndex = System.nanoTime()
        AdultContent.index(list)
        val indexNs = System.nanoTime() - tIndex

        val t1 = System.nanoTime()
        var got: Triple<Boolean, Int, Int>? = null
        repeat(3) { got = newPass() }
        val cachedNs = System.nanoTime() - t1

        assertEquals(expected, got)
        assertEquals(true, got!!.first)
        assertEquals(1000, got.second)
        assertEquals(19_000, got.third)
        val uncachedMs = uncachedNs / 1_000_000.0
        val cachedMs = cachedNs / 1_000_000.0
        val indexMs = indexNs / 1_000_000.0
        println("PERF 20k category-switch uncached=${uncachedMs}ms index=${indexMs}ms cached=${cachedMs}ms")
        // Three uncached redraws used to be a large fraction of a second on a Fire Stick.
        // After the index, the same three passes should be several times cheaper.
        assertTrue(
            "20k category-switch uncached=${uncachedMs}ms index=${indexMs}ms cached=${cachedMs}ms",
            cachedNs * 3 < uncachedNs || cachedMs < 25
        )
    }
}
