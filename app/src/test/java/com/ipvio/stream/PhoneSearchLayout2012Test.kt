package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * 2.0.12 phone / foldable Search layout: field and chips at the top, IME insets,
 * a short window (cover / landscape) keeps a results row visible, query survives config change.
 * TV two-column layout is left alone.
 */
class PhoneSearchLayout2012Test {
    private fun src(name: String) = File("src/main/java/com/ipvio/stream/$name").readText()

    @Test fun shortWindowThreshold() {
        assertFalse(PhoneSearchLayout.shortWindow(480f))
        assertTrue(PhoneSearchLayout.shortWindow(479f))
        assertTrue(PhoneSearchLayout.shortWindow(300f))
        assertTrue(PhoneSearchLayout.compactField(true))
        assertFalse(PhoneSearchLayout.compactField(false))
        assertTrue(PhoneSearchLayout.singleRowChips(true))
        assertFalse(PhoneSearchLayout.singleRowChips(false))
        assertTrue(PhoneSearchLayout.hideKeyboardOnResultsScroll(true))
        assertFalse(PhoneSearchLayout.hideKeyboardOnResultsScroll(false))
    }

    @Test fun phoneBranch_fieldAndChipsAtTop_imePadding_noInfoPanel() {
        val s = src("SearchScreen.kt")
        val phone = s.substringAfter("if (MobilePrefs.mobile)", "").substringBefore("} else Row(")
        assertTrue("phone uses imePadding", "imePadding()" in phone)
        assertTrue("phone sizes to the window (BoxWithConstraints)", "BoxWithConstraints" in phone)
        assertTrue("field is in the phone column", "Field(" in phone)
        assertTrue("compact field on short windows", "compact = PhoneSearchLayout.compactField(short)" in phone)
        assertTrue("noExtractUi on short windows", "noExtractUi = short" in phone)
        val fieldAt = phone.indexOf("Field(")
        val chipsAt = phone.indexOf("SEARCH_FILTERS")
        val resultsAt = phone.indexOf("searchHits(")
        assertTrue("field before chips", fieldAt in 0 until chipsAt)
        assertTrue("chips before results", chipsAt in 0 until resultsAt)
        assertFalse("phone has no 190.dp info panel", "190.dp" in phone)
        assertFalse("phone does not use the 430.dp TV column", "430.dp" in phone)
        assertTrue("hides keyboard when results scroll", "isScrollInProgress" in phone)
        assertTrue("query is rememberSaveable", "rememberSaveable" in s && "setQuery" in s)
        assertFalse("SearchScreen must not add a second statusBars pad", "statusBars" in s)
    }

    @Test fun tvBranch_unchangedTwoColumn() {
        val s = src("SearchScreen.kt")
        val tv = s.substringAfter("} else Row(Modifier.fillMaxSize().sidebarPad()) {")
            .substringBefore("Sidebar(")
        assertTrue("TV keeps the 430.dp left column", "Modifier.width(430.dp)" in tv)
        assertTrue("TV still parks the field at the bottom", "Spacer(Modifier.weight(1f))" in tv)
        assertTrue("TV keeps the 190.dp info panel", "height(190.dp)" in tv)
        assertFalse("TV column is not ime-padded", "imePadding()" in tv)
    }

    @Test fun phonesAdjustResize_andFieldAcceptsCompact() {
        val main = src("MainActivity.kt")
        assertTrue(main.contains("SOFT_INPUT_ADJUST_RESIZE"))
        assertTrue(main.contains("if (MobilePrefs.mobile)"))
        val ui = src("Ui.kt")
        assertTrue(ui.contains("compact: Boolean = false"))
        assertTrue(ui.contains("noExtractUi: Boolean = false"))
        assertTrue(ui.contains("if (compact) touchH(48.dp) else 62.dp"))
    }
}
