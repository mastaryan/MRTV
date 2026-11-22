package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * 2.0.12 phone search: IME Search/Go must not move focus into a lazy list (ANR),
 * and the top search pill must be tappable below the status bar with a 48 dp target.
 */
class PhoneSearch2012Test {

    private fun src(name: String) = File("src/main/java/com/ipvio/stream/$name").readText()

    @Test fun imeActionsNeverMoveFocus() {
        val ui = src("Ui.kt")
        val actions = Regex("""keyboardActions\s*=\s*KeyboardActions\s*\((?:[^()]|\([^()]*\))*\)""", RegexOption.DOT_MATCHES_ALL)
        val block = actions.find(ui)?.value ?: throw AssertionError("Field KeyboardActions missing")
        assertFalse("IME submit must not call moveFocus", "moveFocus" in block)
        for (name in listOf("onDone", "onSearch", "onGo", "onSend")) {
            assertTrue("$name must be handled", "$name = { submitIme() }" in block)
        }
        assertTrue("submitIme hides the keyboard", "kb?.hide()" in ui)
        assertTrue("phones clear focus instead of moving it", "fm.clearFocus()" in ui)
        // D-pad Up/Down may still move focus, but only from a key event — not from an IME action
        val preview = ui.substringAfter("onPreviewKeyEvent")
        assertTrue(preview.contains("moveFocus"))
        assertTrue(preview.contains("DirectionUp") || preview.contains("DirectionDown"))
    }

    @Test fun searchFieldsUseSearchImeAndPhoneKeyboard() {
        val search = src("SearchScreen.kt")
        assertTrue(search.contains("useDeviceKb = AppSettings.systemKeyboard || MobilePrefs.mobile"))
        assertTrue(search.contains("autoOpen = openIme"))
        assertTrue(search.contains("imeAction = ImeAction.Search"))
        assertTrue(search.contains("if (openIme) return@LaunchedEffect"))
        assertTrue(src("LiveTab.kt").contains("ImeAction.Search"))
        assertTrue(src("GuideSearch.kt").contains("ImeAction.Search"))
    }

    @Test fun headerPillHasPhoneTouchTargetAndRootRespectsStatusBar() {
        val header = src("Header.kt")
        assertTrue("pill uses touchH", header.contains("touchH(dpx(50))"))
        assertTrue("bar uses touchH", header.contains("touchH(dpx(52))"))
        assertTrue("whole pill is clickable", header.contains(".clickable(onClick = onClick)"))
        val main = src("MainActivity.kt")
        assertTrue(main.contains("windowInsetsPadding(WindowInsets.statusBars)"))
        assertTrue(main.contains("MobilePrefs.mobile && playing == null"))
    }

    @Test fun touchHKeepsTvSizeAndEnforces48dpOnPhone() {
        assertEquals(27.5f, TouchTarget.height(designDp = 27.5f, mobile = false))
        assertEquals(48f, TouchTarget.height(designDp = 27.5f, mobile = true))
        assertEquals(60f, TouchTarget.height(designDp = 60f, mobile = true))
    }
}
