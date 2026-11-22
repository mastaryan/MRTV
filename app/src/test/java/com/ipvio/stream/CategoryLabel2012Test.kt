package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test

class CategoryLabel2012Test {
    @Test fun displayName_stripsLeadingRegionTagsOnly() {
        assertEquals("USA SPORTS", CategoryLabel.displayName("|NA| USA SPORTS"))
        assertEquals("USA SPORTS", CategoryLabel.displayName("|NA|  USA SPORTS"))
        assertEquals("USA GENERAL", CategoryLabel.displayName("|NA||US| USA GENERAL"))
        assertEquals("FOR ADULTS", CategoryLabel.displayName("FOR ADULTS"))
        assertEquals("", CategoryLabel.displayName("   ").let { CategoryLabel.displayName(it) })
        assertTrue(CategoryLabel.hide("NA"))
        assertTrue(CategoryLabel.hide("|NA|"))
        assertFalse(CategoryLabel.hide("|NA| USA SPORTS"))
        // stored key is unchanged — this is display only
        val raw = "|NA| USA SPORTS"
        assertEquals("USA SPORTS", CategoryLabel.displayName(raw))
        assertEquals("|NA| USA SPORTS", raw)
    }

    @Test fun liveNav_dropsReservedSearchDuplicate() {
        val names = LiveNavKeys.navNames(
            listOf("HOME", "GUIDE", "SEARCH", "MULTI"),
            favCats = listOf("SEARCH", "|NA| USA SPORTS"),
            sectionNames = listOf("SEARCH", "HOME", "|NA| USA NEWS")
        )
        assertEquals(1, names.count { it == "SEARCH" })
        assertTrue("|NA| USA SPORTS" in names)
        assertTrue("|NA| USA NEWS" in names)
        assertTrue("SEARCH" in LiveNavKeys.RESERVED)
        val src = java.io.File("src/main/java/com/ipvio/stream/LiveTab.kt").readText()
        assertTrue(src.contains("it !in LiveNavKeys.RESERVED"))
    }
}
