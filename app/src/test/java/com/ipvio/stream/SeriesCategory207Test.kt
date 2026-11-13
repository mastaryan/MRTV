package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test

/** MR TV 2 (2.0.7): the series detail page shows the series' category. */
class SeriesCategory207Test {
    @Test fun seriesCategoryShownForSeriesOnly() {
        assertEquals("USA | Reality", seriesCategory(Item("1", Kind.SERIES, "Average Joe", null, "u", null, " USA | Reality ")))
        assertNull(seriesCategory(Item("2", Kind.MOVIE, "M", null, "u", null, "USA | Movies")))
        assertNull(seriesCategory(Item("3", Kind.SERIES, "S", null, "u", null, "  ")))
        // provider names are shown cleaned (no "SRS -" prefix or tags)
        assertEquals("Netflix", seriesCategory(Item("4", Kind.SERIES, "S", null, "u", null, "SRS - NETFLIX [MULTISUB]")))
        assertEquals("Turkey · English subtitles", seriesCategory(Item("5", Kind.SERIES, "S", null, "u", null, "SRS - TURKISH SERIES SUB [EN]")))
    }
}
