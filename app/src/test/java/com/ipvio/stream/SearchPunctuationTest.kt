package com.ipvio.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPunctuationTest {
    private fun item(id: String, k: Kind, t: String, group: String = "g") =
        Item(id, k, t, null, "u$id", null, group)

    private val idx = SearchIndex(listOf(
        item("swat", Kind.SERIES, "S.W.A.T."),
        item("swatm", Kind.MOVIE, "S.W.A.T."),
        item("csi", Kind.SERIES, "C.S.I."),
        item("mash", Kind.MOVIE, "M*A*S*H"),
        item("spider", Kind.MOVIE, "Spider-Man"),
        item("greys", Kind.SERIES, "Grey's Anatomy"),
        item("house", Kind.SERIES, "House of the Dragon"),
        item("amelie", Kind.MOVIE, "Amélie"),
        item("live", Kind.LIVE, "S.W.A.T. Live")
    ))

    private fun ids(q: String): Set<String> {
        val (m, s, l) = idx.find(q)
        return (m + s + l).map { it.id }.toSet()
    }

    @Test fun packDropsPunctuationAndSpaces() {
        assertEquals("swat", SearchIndex.pack(SearchIndex.norm("S.W.A.T.")))
        assertEquals("swat", SearchIndex.pack(SearchIndex.norm("swat")))
        assertEquals("csi", SearchIndex.pack(SearchIndex.norm("C.S.I.")))
        assertEquals("mash", SearchIndex.pack(SearchIndex.norm("M*A*S*H")))
        assertEquals("spiderman", SearchIndex.pack(SearchIndex.norm("Spider-Man")))
        assertEquals("greysanatomy", SearchIndex.pack(SearchIndex.norm("Grey's Anatomy")))
        assertEquals("greysanatomy", SearchIndex.pack(SearchIndex.norm("greys anatomy")))
    }

    @Test fun swatFindsDottedTitle() {
        assertEquals(setOf("swat", "swatm", "live"), ids("swat"))
        assertEquals(setOf("swat", "swatm", "live"), ids("S.W.A.T."))
        assertEquals(setOf("swat", "swatm", "live"), ids("S.w.a.t."))
    }

    @Test fun acronymsAndHyphensAndApostrophes() {
        assertTrue("csi" in ids("csi"))
        assertTrue("mash" in ids("mash"))
        assertTrue("spider" in ids("spiderman"))
        assertTrue("spider" in ids("spider-man"))
        assertTrue("greys" in ids("greys anatomy"))
        assertTrue("greys" in ids("grey's anatomy"))
    }

    @Test fun existingForgivingSearchStillWorks() {
        assertTrue("amelie" in ids("amelie"))
        assertTrue("house" in ids("house of dragons"))
    }

    @Test fun typoOnDottedTitleIsForgivenWhenFewHits() {
        val small = SearchIndex(listOf(item("swat", Kind.SERIES, "S.W.A.T.")))
        val hit = small.find("swet").second.map { it.id }
        assertEquals(listOf("swat"), hit)
    }

    @Test fun channelSearchFindsDottedNames() {
        val channels = listOf(
            item("swat", Kind.LIVE, "S.W.A.T."),
            item("erste", Kind.LIVE, "Das Erste HD"),
            item("tele", Kind.LIVE, "Tele-5")
        )
        assertEquals(listOf("swat"), ChannelSearch.filter(channels, "swat").map { it.id })
        assertEquals(listOf("erste"), ChannelSearch.filter(channels, "das erste").map { it.id })
        assertEquals(listOf("tele"), ChannelSearch.filter(channels, "tele5").map { it.id })
        assertEquals(listOf("tele"), ChannelSearch.filter(channels, "tele-5").map { it.id })
    }

    @Test fun channelSearchMatchesUsedByGuideShows() {
        val words = listOf("swat")
        val qPacked = ChannelSearch.packed(ChannelSearch.norm("swat"))
        assertTrue(ChannelSearch.matches(ChannelSearch.norm("S.W.A.T."), words, qPacked))
        assertTrue(ChannelSearch.matches(ChannelSearch.norm("M*A*S*H"), listOf("mash"), ChannelSearch.packed(ChannelSearch.norm("mash"))))
        assertTrue(ChannelSearch.matches(ChannelSearch.norm("Grey's Anatomy"), listOf("greys", "anatomy"), ChannelSearch.packed(ChannelSearch.norm("greys anatomy"))))
        assertFalse(ChannelSearch.matches(ChannelSearch.norm("Breaking Bad"), words, qPacked))
    }
}
