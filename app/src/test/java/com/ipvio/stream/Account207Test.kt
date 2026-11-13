package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test

/** MR TV 2 (2.0.7): Settings › Account username, provider tag folding, series category on the detail page. */
class Account207Test {
    @Test fun signedInUser_onlyTheUsername() {
        assertEquals("ryan123", LoadLogic.signedInUser("http://panel.example:8080/get.php?username=ryan123&password=secret&type=m3u_plus"))
        assertEquals("a b", LoadLogic.signedInUser("https://x.tld/get.php?username=a%20b&password=p"))
        assertNull(LoadLogic.signedInUser("http://x.tld/playlist.m3u"))
        assertNull(LoadLogic.signedInUser(null))
        assertNull(LoadLogic.signedInUser("http://x.tld/get.php?username=&password=p"))
        // never leaks the server or password
        val u = LoadLogic.signedInUser("http://panel.example:8080/get.php?username=u1&password=pw")!!
        assertFalse(u.contains("panel") || u.contains("pw"))
    }

    @Test fun seriesVodTagFoldsIntoSeries() {
        assertEquals("SRS", IgnoredGroups.foldTag(Kind.SERIES, "VOD"))
        assertEquals("VOD", IgnoredGroups.foldTag(Kind.MOVIE, "VOD"))
        assertEquals("EN", IgnoredGroups.foldTag(Kind.SERIES, "EN"))
        val s = Item("1", Kind.SERIES, "Some Show", null, "u", null, "VOD | Mixed")
        assertEquals("SRS", IgnoredGroups.tagOf(s))
        val m = Item("2", Kind.MOVIE, "Some Movie", null, "u", null, "VOD | Mixed")
        assertEquals("VOD", IgnoredGroups.tagOf(m))
    }

    @Test fun accountHintIsTranslated() {
        I18nCore.load(DictA, DictB, DictC, DictD, DictE, DictF, DictG, DictH, DictI, DictJ, DictK, DictMrtv)
        I18nCore.loadColumn(I18nCore.CODES.indexOf("nl"), DictNl1, DictNl2, DictNl3, DictNl4, DictNl5)
        val de = "Zugangsdaten werden nur auf diesem Gerät gespeichert und hier nicht angezeigt. Es ist immer eine Playlist aktiv. Mit „Zur Hauptliste machen“ wechselst du die Liste."
        assertEquals("Login details are stored only on this device and not shown here. One playlist is always active. Use “Make main list” to switch lists.", I18nCore.translate(de, 1))
        for (li in 1 until I18nCore.CODES.size) assertNotEquals(de, I18nCore.translate(de, li))
        assertEquals("Conferenza", I18nCore.translate("Konferenz", I18nCore.CODES.indexOf("it")))
        assertEquals("Conferentie", I18nCore.translate("Konferenz", I18nCore.CODES.indexOf("nl")))
    }
}
