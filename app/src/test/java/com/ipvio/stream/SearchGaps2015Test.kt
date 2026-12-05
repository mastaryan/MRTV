package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test

/** 2.0.15: suggestion chips pack dotted titles, queries need two characters, Live categories pack too. */
class SearchGaps2015Test {
    private fun item(id: String, k: Kind, t: String, group: String = "g") =
        Item(id, k, t, null, "u$id", null, group)

    @Test fun dottedTitlesBecomeOneSuggestionWord() {
        assertEquals(listOf("swat"), WordSuggest.wordsOf("S.W.A.T."))
        assertEquals(listOf("csi"), WordSuggest.wordsOf("C.S.I."))
        assertEquals(listOf("mash"), WordSuggest.wordsOf("M*A*S*H"))
        assertTrue(WordSuggest.wordsOf("Spider-Man").containsAll(listOf("spider", "man")))
        assertFalse(WordSuggest.wordsOf("Spider-Man").contains("spiderman"))
        val chips = WordSuggest(listOf(
            item("1", Kind.SERIES, "S.W.A.T."),
            item("2", Kind.SERIES, "C.S.I."),
            item("3", Kind.MOVIE, "Spider-Man")
        ))
        assertEquals(listOf("swat"), chips.suggest("sw"))
        assertEquals(listOf("csi"), chips.suggest("cs"))
        assertTrue("spider" in chips.suggest("sp"))
    }

    @Test fun twoCharacterMinimum() {
        val idx = SearchIndex(listOf(
            item("swat", Kind.SERIES, "S.W.A.T."),
            item("espn", Kind.LIVE, "ESPN")
        ))
        assertTrue(SearchIndex.tooShort("s"))
        assertTrue(SearchIndex.tooShort("s."))
        assertTrue(SearchIndex.tooShort("."))
        assertFalse(SearchIndex.tooShort("sw"))
        assertTrue(idx.find("s").first.isEmpty() && idx.find("s").second.isEmpty() && idx.find("s").third.isEmpty())
        assertTrue(idx.find("S.").second.isEmpty())
        assertTrue("swat" in idx.find("sw").second.map { it.id })
        val ch = listOf(item("espn", Kind.LIVE, "ESPN"), item("s", Kind.LIVE, "S Network"))
        assertTrue(ChannelSearch.filter(ch, "s").isEmpty())
        assertEquals(listOf("espn"), ChannelSearch.filter(ch, "es").map { it.id })
        assertTrue(GuideSearchLogic.search(ch, "s", 0L).isEmpty())
    }

    @Test fun liveCategoryNamesArePunctuationPacked() {
        val channels = listOf(
            item("1", Kind.LIVE, "Game 1", "|US| USA SPORTS"),
            item("2", Kind.LIVE, "News 1", "|US| USA NEWS"),
            item("3", Kind.LIVE, "Other", "General")
        )
        assertEquals(listOf("1"), ChannelSearch.filter(channels, "usasports").map { it.id })
        assertEquals(listOf("1"), ChannelSearch.filter(channels, "usa sports").map { it.id })
        assertEquals(listOf("2"), ChannelSearch.filter(channels, "usanews").map { it.id })
        assertTrue(ChannelSearch.filter(channels, "sports").none { it.id == "2" })
    }

    @Test fun twentyKCatalogStaysFast() {
        val items = ArrayList<Item>(20_000)
        for (i in 0 until 20_000) {
            val title = if (i == 7) "S.W.A.T." else if (i == 8) "C.S.I." else "Channel $i HD"
            val group = if (i % 50 == 0) "|US| USA SPORTS" else "General"
            items.add(item("c$i", Kind.LIVE, title, group))
        }
        val t0 = System.nanoTime()
        val idx = SearchIndex(items)
        val chips = WordSuggest(items)
        val indexMs = (System.nanoTime() - t0) / 1_000_000.0
        val t1 = System.nanoTime()
        val found = idx.find("swat")
        val filtered = ChannelSearch.filter(items, "usasports")
        val sug = chips.suggest("sw")
        val findMs = (System.nanoTime() - t1) / 1_000_000.0
        assertTrue("c7" in found.third.map { it.id })
        assertTrue(filtered.any { it.id == "c0" })
        assertEquals(listOf("swat"), sug)
        assertTrue("index ${indexMs}ms", indexMs < 5_000)
        assertTrue("lookup ${findMs}ms", findMs < 500)
    }
}
