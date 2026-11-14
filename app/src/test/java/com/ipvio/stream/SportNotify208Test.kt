package com.ipvio.stream

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 2.0.8: sports pop-up switches (Off / Favorites only / On), per-game mute after closing, one pop-up per score. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class SportNotify208Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val now get() = System.currentTimeMillis() / 1000

    @Before fun setUp() {
        Profiles.sp(ctx, "ipvio_sportalerts").edit().clear().commit()
        SportAlerts.resetForTest()
        SportAlerts.init(ctx)
    }

    private fun team(n: String) = SportData.Team(n, n, n.take(3).uppercase(), null, null, false)
    private fun game(id: String, state: Int, start: Long) = SportData.Game(id, "NFL", "", start, state, "", team("Bears"), team("Lions"))

    @Test fun switchesDecideWhoGetsPopups() {
        // On = today's behavior: favorite teams and games picked for the overlay
        assertTrue(SportNotify.allowed(SportNotify.ON, fav = true, pinned = false))
        assertTrue(SportNotify.allowed(SportNotify.ON, fav = false, pinned = true))
        assertFalse(SportNotify.allowed(SportNotify.ON, fav = false, pinned = false))
        // Favorites only: picked games no longer notify
        assertTrue(SportNotify.allowed(SportNotify.FAVS, true, false))
        assertTrue(SportNotify.allowed(SportNotify.FAVS, true, true))
        assertFalse(SportNotify.allowed(SportNotify.FAVS, false, true))
        // Off
        assertFalse(SportNotify.allowed(SportNotify.OFF, true, true))
        assertEquals(SportNotify.ON, SportNotify.mode(7)); assertEquals(SportNotify.ON, SportNotify.mode(-1)); assertEquals(SportNotify.FAVS, SportNotify.mode(1))
    }

    @Test fun switchesDefaultToOnAndPersist() {
        assertEquals(SportNotify.ON, SportAlerts.startMode)
        assertEquals(SportNotify.ON, SportAlerts.scoreMode)
        SportAlerts.setStartMode(ctx, SportNotify.FAVS)
        SportAlerts.setScoreMode(ctx, SportNotify.OFF)
        SportAlerts.resetForTest(); SportAlerts.startMode = SportNotify.ON; SportAlerts.scoreMode = SportNotify.ON
        SportAlerts.init(ctx)
        assertEquals(SportNotify.FAVS, SportAlerts.startMode)
        assertEquals(SportNotify.OFF, SportAlerts.scoreMode)
    }

    @Test fun muteHoldsPerGameUntilItEnds() {
        val m = SportNotify.Mutes()
        m.mute("nfl|1", start = 1000, nowSec = 1100)
        assertTrue(m.isMuted("nfl|1", 1200))
        assertFalse(m.isMuted("nfl|2", 1200))                         // other games still notify
        assertFalse(m.seen("nfl|1", 1))                               // still live: stays muted
        assertTrue(m.isMuted("nfl|1", 5000))
        assertTrue(m.seen("nfl|1", 2))                                // ended: mute dropped
        assertFalse(m.isMuted("nfl|1", 5000))
        // Never seen ending: dropped at the latest MUTE_MAX_SEC after kickoff
        m.mute("nfl|3", start = 1000, nowSec = 900)
        assertTrue(m.isMuted("nfl|3", 1000 + SportNotify.MUTE_MAX_SEC - 1))
        assertFalse(m.isMuted("nfl|3", 1000 + SportNotify.MUTE_MAX_SEC))
        assertTrue(m.prune(1000 + SportNotify.MUTE_MAX_SEC)); assertTrue(m.keys().isEmpty())
        // Round trip, garbage lines ignored
        m.mute("nba|9", 2000, 2000)
        val back = SportNotify.Mutes.decode(m.encode() + "\nbroken\n\tx\nno\tnumber")
        assertEquals(setOf("nba|9"), back.keys()); assertTrue(back.isMuted("nba|9", 2100))
        assertTrue(SportNotify.Mutes.decode(null).keys().isEmpty())
    }

    @Test fun muteSurvivesAppRestartAndClosesThatGamesPopups() {
        val g = game("401", 1, now - 600)
        SportAlerts.current = SportAlerts.Alert("Score!", "CHI 7 : 0 DET", g)
        SportAlerts.startNote = g
        SportAlerts.muteGame(ctx, g.key, g.start)
        assertNull(SportAlerts.current); assertNull(SportAlerts.startNote)
        assertTrue(SportAlerts.isMuted(g.key)); assertFalse(SportAlerts.isMuted("NFL|402"))
        SportAlerts.resetForTest(); SportAlerts.init(ctx)                // app restarted
        assertTrue(SportAlerts.isMuted(g.key))
        // A pop-up of another game is not touched
        val other = SportAlerts.Alert("Score!", "x", game("402", 1, now))
        SportAlerts.current = other
        SportAlerts.muteGame(ctx, g.key, g.start)
        assertSame(other, SportAlerts.current)
    }

    @Test fun oneAnnouncementPerScore() {
        val d = SportNotify.Dedup()
        assertTrue(d.firstTime("g", 0, 0))                            // first seen (not announced by the caller)
        assertTrue(d.firstTime("g", 7, 0))
        assertFalse(d.firstTime("g", 7, 0))                           // same score again (feed repeats / delayed pop-up)
        assertTrue(d.firstTime("g", 7, 3))
        assertFalse(d.firstTime("g", 7, 0))                           // score corrected back and forth: no repeat
        assertFalse(d.firstTime("g", 7, 3))
        assertTrue(d.firstTime("other", 7, 0))                        // per game
        d.forget("g"); assertTrue(d.firstTime("g", 7, 0))
    }

    private val BACK = android.view.KeyEvent.KEYCODE_BACK
    private val MENU = android.view.KeyEvent.KEYCODE_MENU
    private fun press(k: Int) = SportAlerts.onKey(ctx, k, true) to SportAlerts.onKey(ctx, k, false)

    @Test fun scorePopupTakesNoFocusAndOtherKeysPassThrough() {
        val g = game("501", 1, now - 300)
        SportAlerts.current = SportAlerts.Alert("Punkte!", "CHI 7 : 0 DET", g)
        rule.setContent { SportAlertHost() }
        rule.mainClock.advanceTimeBy(400); rule.waitForIdle()
        rule.onNodeWithTag("popup-hint").assertExists()
        assertTrue(rule.onAllNodesWithText("Menu: options · Back: close").fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithTag("popup-watch").fetchSemanticsNodes().isEmpty())     // no buttons, nothing focused
        // Up / Down / OK / Left / Right keep working on the player
        for (k in listOf(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
            assertEquals(false to false, press(k))
        assertSame(g, SportAlerts.current?.game)
    }

    @Test fun backClosesThePopupMutesTheGameAndIsConsumed() {
        val g = game("502", 1, now - 300)
        SportAlerts.current = SportAlerts.Alert("Punkte!", "x", g)
        assertEquals(true to true, press(BACK))                       // both halves consumed: player never sees this Back
        assertNull(SportAlerts.current)
        assertTrue(SportAlerts.isMuted(g.key))
        assertEquals(false to false, press(BACK))                     // next Back belongs to the player again
    }

    @Test fun backUpIsConsumedEvenIfThePopupClosedInBetween() {
        val g = game("503", 1, now - 300)
        SportAlerts.current = SportAlerts.Alert("Punkte!", "x", g)
        assertTrue(SportAlerts.onKey(ctx, BACK, true))
        SportAlerts.current = null                                     // closed by itself between key down and up
        assertTrue(SportAlerts.onKey(ctx, BACK, false))               // no stray Back for the player (no Back-twice)
        assertFalse(SportAlerts.isMuted(g.key))
    }

    @Test fun menuOpensOptionsWithWatchFocusedAndBackReturnsToThePlayer() {
        val g = game("504", 1, now - 300)
        SportAlerts.current = SportAlerts.Alert("Punkte!", "x", g)
        rule.setContent { SportAlertHost() }
        rule.waitForIdle()
        val before = SportAlerts.focusBack
        assertEquals(true to true, press(MENU))
        rule.waitForIdle(); rule.mainClock.advanceTimeBy(300); rule.waitForIdle()
        rule.onNodeWithTag("popup-watch").assertIsFocused()
        rule.onNodeWithTag("popup-mute").assertExists()
        assertEquals(true to true, press(BACK))                       // leaves the options only
        rule.waitForIdle()
        assertFalse(SportAlerts.options)
        assertEquals(before + 1, SportAlerts.focusBack)               // player takes the focus back
        assertSame(g, SportAlerts.current?.game)                      // pop-up still there, game not muted
        assertFalse(SportAlerts.isMuted(g.key))
    }

    @Test fun optionsMuteAndWatch() {
        val g = game("505", 1, now - 300)
        SportAlerts.current = SportAlerts.Alert("Punkte!", "x", g)
        rule.setContent { SportAlertHost() }
        rule.waitForIdle()
        press(MENU); rule.waitForIdle(); rule.mainClock.advanceTimeBy(300); rule.waitForIdle()
        rule.onNodeWithTag("popup-mute").performClick(); rule.waitForIdle()
        assertNull(SportAlerts.current); assertTrue(SportAlerts.isMuted(g.key)); assertFalse(SportAlerts.options)
        // Watch: asks the app to tune to the game (channel or Sports), closes the pop-up, does not mute
        val h = game("506", 1, now - 300)
        SportAlerts.current = SportAlerts.Alert("Punkte!", "x", h)
        rule.waitForIdle()
        press(MENU); rule.waitForIdle(); rule.mainClock.advanceTimeBy(300); rule.waitForIdle()
        rule.onNodeWithTag("popup-watch").performClick(); rule.waitForIdle()
        assertSame(h, SportAlerts.watchReq); assertNull(SportAlerts.current); assertFalse(SportAlerts.isMuted(h.key))
    }

    @Test fun popupWithoutGameHasNoButton() {
        SportAlerts.current = SportAlerts.Alert("Punkte!", "x")
        rule.setContent { SportAlertHost() }
        rule.mainClock.advanceTimeBy(400); rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("popup-hint").fetchSemanticsNodes().isEmpty())
        assertEquals(false to false, press(BACK)); assertEquals(false to false, press(MENU))   // keys untouched
    }

    @Test fun kickoffNoteKeepsWatchFocusedAndEveryCloseIsByUser() {
        val closes = ArrayList<Boolean>()
        rule.setContent { GameStartCard(game("601", 1, now), canWatch = true, modifier = androidx.compose.ui.Modifier, onClose = { closes.add(it) }) {} }
        rule.mainClock.advanceTimeBy(400); rule.waitForIdle()
        rule.onNodeWithTag("game-watch").assertIsFocused()
        rule.onNodeWithTag("game-mute").assertExists()
        rule.onNodeWithTag("game-close").performClick()
        rule.onNodeWithTag("game-mute").performClick()
        assertEquals(listOf(true, true), closes)
        rule.mainClock.advanceTimeBy(GameStartLogic.SHOW_MS + 1000); rule.waitForIdle()
        assertEquals(listOf(true, true, false), closes)               // closing by itself does not mute
    }

    @Test fun newTextsAreEnglish() {
        I18nCore.load(DictA, DictB, DictC, DictD, DictE, DictF, DictG, DictH, DictI, DictJ, DictK, DictMrtv, com.ipvio.stream.locals.DictLocals)
        val en = mapOf(
            "Sport-Hinweise" to "Sports notifications", "Hinweise zum Spielbeginn" to "Game start notes", "Punkte-Pop-ups" to "Score pop-ups",
            "Für dieses Spiel nicht zeigen" to "Don't show for this game", "Menü: Optionen · Zurück: schließen" to "Menu: options · Back: close", "Nur Favoriten" to "Favorites only", "Aus" to "Off", "An" to "On"
        )
        en.forEach { (de, e) -> assertEquals(de, e, I18nCore.translate(de, 1)) }
        assertTrue(I18nCore.translate("„Nur Favoriten“: nur Spiele deiner Lieblingsteams. „An“: auch Spiele, die du für die Ergebnis-Einblendung ausgewählt hast. Schließt du einen Hinweis, kommen für dieses Spiel keine weiteren, bis es vorbei ist.", 1).startsWith("\"Favorites only\""))
        // Every language column is filled for the short texts
        for (de in listOf("Sport-Hinweise", "Hinweise zum Spielbeginn", "Punkte-Pop-ups", "Für dieses Spiel nicht zeigen"))
            for (l in 2 until I18nCore.CODES.size.coerceAtMost(10)) assertNotEquals("$de [$l]", de, I18nCore.translate(de, l))
    }
}
