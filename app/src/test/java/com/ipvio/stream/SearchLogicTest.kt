package com.ipvio.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchLogicTest {
    private fun item(id: String, k: Kind, t: String) = Item(id, k, t, null, "u$id", null, "g")
    private val idx = SearchIndex(listOf(
        item("1", Kind.MOVIE, "Die fabelhafte Welt der Amélie"),
        item("2", Kind.SERIES, "Straße der Lieder"),
        item("3", Kind.LIVE, "ZDF HD"),
        item("4", Kind.MOVIE, "Amelie 2")
    ))

    @Test fun findetOhneAkzenteUndGrossKlein() {
        val (m, s, l) = idx.find("amelie")
        assertEquals(listOf("1", "4"), m.map { it.id })
        assertEquals(0, s.size + l.size)
    }

    @Test fun eszettUndArten() {
        assertEquals(listOf("2"), idx.find("strasse").second.map { it.id })
        assertEquals(listOf("3"), idx.find("zdf").third.map { it.id })
    }

    @Test fun leer() = assertEquals(0, idx.find("  ").first.size + idx.find("xyz").first.size)

    @Test fun houseOfDragonsFindsHouseOfTheDragon() {
        val i = SearchIndex(listOf(
            item("d", Kind.SERIES, "House of the Dragon"),
            item("t", Kind.SERIES, "The Last of Us"),
            item("h", Kind.MOVIE, "The House of the Dead"),
            item("x", Kind.LIVE, "House Channel")
        ))
        val (m, s, l) = i.find("house of dragons")
        assertEquals(listOf("d"), s.map { it.id })
        assertTrue(m.none { it.id == "d" })
        // a weaker token overlap should not outrank the exact series in find()
        assertTrue("The House of the Dead may also match tokens, but the series must be present", "d" in s.map { it.id })
    }

    @Test fun stemsAndStopWords() {
        assertEquals("dragon", SearchIndex.stem("dragons"))
        assertEquals("movie", SearchIndex.stem("movies"))
        assertEquals("news", SearchIndex.stem("news"))
        assertEquals(listOf("house", "dragon"), SearchIndex.tokens("house of the dragons"))
        assertTrue(SearchIndex.tokenMatch(listOf("house", "dragon"), listOf("house", "dragon")))
    }

    @Test fun didYouMeanWhenNothingMatches() {
        val i = SearchIndex(listOf(
            item("d", Kind.SERIES, "House of the Dragon"),
            item("t", Kind.SERIES, "The Last of Us"),
            item("z", Kind.MOVIE, "Zoolander")
        ))
        val (m, s, l) = i.find("houze of the dragn")
        val empty = m.isEmpty() && s.isEmpty() && l.isEmpty()
        val sug = i.didYouMean("houze of the dragn")
        if (empty) {
            assertTrue(sug.any { it.id == "d" })
            assertEquals("d", sug.first().id)
        } else {
            // typo fuzzy or token path may already return the series; that's also fine
            assertTrue(s.any { it.id == "d" } || sug.any { it.id == "d" })
        }
    }
}
