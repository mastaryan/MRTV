package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** MR TV 2 (2.0.13): safer Hide default, PIN required to reveal, version bump. */
class Release2013Test {
    @Test fun versionIs2013() {
        val src = File("build.gradle.kts").readText()
        assertTrue(src.contains("versionCode = 14"))
        assertTrue(src.contains("versionName = \"2.0.13\""))
    }

    @Test fun hideIsOnWheneverNoPinIsSet() {
        assertTrue(AdultsLogic.defaultHideAdult(false, false, false, pinSet = false))
        assertTrue(AdultsLogic.defaultHideAdult(false, false, true, pinSet = false))
        assertTrue(AdultsLogic.defaultHideAdult(true, false, true, pinSet = false))
        assertTrue(AdultsLogic.defaultHideAdult(true, true, true, pinSet = false))
        assertTrue(AdultsLogic.defaultHideAdult(false, false, true, pinSet = true))
        assertFalse(AdultsLogic.defaultHideAdult(true, false, true, pinSet = true))
        assertTrue(AdultsLogic.defaultHideAdult(true, true, true, pinSet = true))
    }

    @Test fun turningProtectionOffNeedsAPin() {
        assertTrue(AdultsLogic.revealNeedsPin(false))
        assertFalse(AdultsLogic.revealNeedsPin(true))
    }

    @Test fun adultsRowAndEighteenPlusStayAvailable() {
        assertTrue(AdultsLogic.showLiveRow(true))
        assertTrue(AdultsLogic.showEntry(hideAdult = true, pinSet = false, hasAdults = true))
        assertTrue(AdultsLogic.needsUnlock(true))
        assertFalse(AdultsLogic.needsUnlock(false))
    }
}
