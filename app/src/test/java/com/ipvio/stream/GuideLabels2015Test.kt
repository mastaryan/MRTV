package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test

/** 2.0.15: the TV guide must not show a leftover NA region tag in group headers or channel labels. */
class GuideLabels2015Test {
    @Test fun stripsNaPrefixAndPipes() {
        assertEquals("USA GENERAL", GuideLabels.group("|NA| USA GENERAL"))
        assertEquals("USA", GuideLabels.group("NA USA"))
        assertEquals("USA", GuideLabels.group("NA | USA"))
        assertEquals("USA", GuideLabels.group("NA: USA"))
        assertEquals("USA GENERAL", GuideLabels.group("  |NA|  USA GENERAL  "))
        assertEquals("USA ABC", CategoryLabel.displayName("|NA| USA ABC"))
    }

    @Test fun doesNotStripWordsThatStartWithNa() {
        assertEquals("NASCAR", GuideLabels.group("NASCAR"))
        assertEquals("NATIONAL", GuideLabels.group("NATIONAL"))
        assertFalse(CategoryLabel.hide("NASCAR"))
    }

    @Test fun guideCategoriesUseCleanGroupNames() {
        fun ch(id: String, group: String) = Item(id, Kind.LIVE, "Ch $id", null, "http://t.invalid/$id.ts", null, group)
        val all = listOf(ch("1", "|NA| USA GENERAL"), ch("2", "|NA| USA GENERAL"), ch("3", "|UK| UK GENERAL"))
        val cats = guideCategories(all, all)
        val names = cats.map { it.name }
        assertTrue("raw NA tag leaked in $names", names.none { it.startsWith("|NA|") || it.startsWith("NA ") || it == "NA USA" })
        assertTrue("expected a clean USA group in $names", names.any { it == "USA GENERAL" || it.contains("United States") || it == "USA" })
        assertTrue(names.any { it.contains("UK") || it.contains("United Kingdom") || it.contains("General") })
    }

    @Test fun channelNamesAreStripped() {
        assertEquals("USA Network", GuideLabels.channel("NA USA Network"))
        assertEquals("CNN", GuideLabels.channel("|NA| CNN"))
        assertEquals("ESPN", GuideLabels.channel("NA: ESPN"))
        assertEquals("NASCAR", GuideLabels.channel("NASCAR"))
        assertEquals("NATIONAL GEOGRAPHIC", GuideLabels.channel("NATIONAL GEOGRAPHIC"))
    }
}
