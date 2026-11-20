package com.ipvio.stream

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

/** MR TV 2 (2.0.7), phase 2 item 5: Up next card, What's on now, game start note, Back twice, sleep timer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class UpNext207Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun setUp() {
        HiddenChannels.resetForTest()
        HiddenChannels.init(ApplicationProvider.getApplicationContext())
    }

    private fun ch(i: Int) = Item("c$i", Kind.LIVE, "Channel $i", null, "http://t.invalid/$i", null, "News")
    private fun team(n: String) = SportData.Team(n, n, n.take(3).uppercase(), null, null, false)
    private fun game(state: Int, start: Long) = SportData.Game("1", "NBA", "", start, state, "", team("Lakers"), team("Celtics"))

    // ── Up next ──
    @Test fun upNextCountdownAndLines() {
        assertEquals(12, UpNextLogic.seconds(11_200))
        assertEquals(0, UpNextLogic.seconds(-5))
        assertEquals(30, UpNextLogic.seconds(30_000))
        assertEquals(0f, UpNextLogic.elapsed(30_000), 0.001f)
        assertEquals(0f, UpNextLogic.elapsed(90_000), 0.001f)
        assertEquals(1f, UpNextLogic.elapsed(0), 0.001f)
        assertEquals(0.5f, UpNextLogic.elapsed(15_000), 0.001f)
        assertTrue(UpNextLogic.headline(9_100, true).endsWith(" · 10 s"))
        assertFalse(UpNextLogic.headline(9_100, false).contains(" s"))
        assertEquals("S2 E5 · The Return", UpNextLogic.episodeLine(Episode(2, 5, "The Return", "u")))
        assertEquals("S2 E5", UpNextLogic.episodeLine(Episode(2, 5, "Episode 5", "u")))
        assertEquals("S2 E5", UpNextLogic.episodeLine(Episode(2, 5, "S02E05", "u")))
        assertEquals("S1 E1", UpNextLogic.episodeLine(Episode(1, 1, "  ", "u")))
        assertTrue(UpNextLogic.useCard(true)); assertFalse(UpNextLogic.useCard(false))
    }

    @Test fun upNextSettingIsSavedAndDefaultsOn() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        AppSettings.init(ctx)
        assertTrue(AppSettings.upNextCard)
        AppSettings.setUpNextCard(ctx, false)
        AppSettings.upNextCard = true
        AppSettings.init(ctx)
        assertFalse(AppSettings.upNextCard)
        AppSettings.setUpNextCard(ctx, true)
    }

    @Test fun upNextCardShowsEpisodeAndCountdown() {
        var clicked = 0
        rule.setContent { UpNextCard(Episode(1, 4, "Pilot II", "u"), { 7_400L }, auto = true, showOk = true) { clicked++ } }
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("S1 E4 · Pilot II").fetchSemanticsNodes().isNotEmpty())
        val head = rule.onNodeWithTag("upnext-head", useUnmergedTree = true).fetchSemanticsNode().config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString("") ?: ""
        assertTrue(head, head.endsWith("8 s"))
        rule.onNodeWithTag("upnext-card").performClick()
        assertEquals(1, clicked)
    }

    // ── Back twice ──
    @Test fun backTwiceOnlyOnLiveWithALastChannel() {
        val ids = listOf("a", "b", "c")
        assertTrue(BackTwice.active(live = true, archive = false, boomer = false, lastId = "b", curId = "a", listIds = ids))
        assertFalse(BackTwice.active(true, false, false, null, "a", ids))       // no last channel → Back leaves at once, as before
        assertFalse(BackTwice.active(true, false, false, "a", "a", ids))        // last = current
        assertFalse(BackTwice.active(true, false, false, "z", "a", ids))        // last not in this list
        assertFalse(BackTwice.active(true, true, false, "b", "a", ids))         // catch-up: Back returns to live as before
        assertFalse(BackTwice.active(false, false, false, "b", "a", ids))       // movies/series
        assertFalse(BackTwice.active(true, false, true, "b", "a", ids))         // Boomer mode
    }

    @Test fun backDuplicatesAreMergedOnlyAcrossSources() {
        assertTrue(BackTwice.duplicate(1_100, 1_000, src = 1, lastSrc = 0, pending = false))   // key + system for one press
        assertTrue(BackTwice.duplicate(1_100, 1_000, src = 1, lastSrc = 0, pending = true))    // … also while Back twice waits
        assertFalse(BackTwice.duplicate(1_100, 1_000, src = 0, lastSrc = 0, pending = true))   // real second press: last channel
        assertTrue(BackTwice.duplicate(1_100, 1_000, src = 0, lastSrc = 0, pending = false))   // otherwise as 2.0.6: ignored
        assertFalse(BackTwice.duplicate(1_400, 1_000, src = 1, lastSrc = 0, pending = false))
        assertTrue(BackTwice.WINDOW_MS in 300..700)
    }

    // ── Sleep timer ──
    @Test fun sleepTimerOffers30_60_90() {
        assertEquals(0, SLEEP_MIN.first())
        assertTrue(SLEEP_MIN.containsAll(listOf(30, 60, 90)))
    }

    // ── What's on now ──
    @Test fun whatsOnUsesFavoritesAndLiveRowAvoidsDoubles() {
        val favs = listOf(ch(1), ch(2), ch(2), Item("m", Kind.MOVIE, "Movie", 2020, "u", null, "M"))
        assertEquals(listOf("c1", "c2"), WhatsOnLogic.channels(favs).map { it.id })
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        HiddenChannels.hide(ctx, listOf(ch(2)))
        assertEquals(listOf("c1"), WhatsOnLogic.channels(favs).map { it.id })
        HiddenChannels.unhideAll(ctx)
        val hist = listOf(ch(2), ch(3))
        val live = (1..30).map { ch(it) }
        assertEquals(listOf("c3"), WhatsOnLogic.liveRow(favs.take(2), hist, live, whatsOnShown = true).map { it.id })
        assertEquals(listOf("c1", "c2", "c3"), WhatsOnLogic.liveRow(favs.take(2), hist, live, whatsOnShown = false).map { it.id })
        assertEquals(20, WhatsOnLogic.liveRow(emptyList(), emptyList(), live, whatsOnShown = true).size)   // no favorites: as before
        assertEquals(0.5f, WhatsOnLogic.progress(1000, 3000, 2000), 0.001f)
        assertEquals(1f, WhatsOnLogic.progress(1000, 3000, 9000), 0.001f)
        assertEquals(0f, WhatsOnLogic.progress(1000, 1000, 1000), 0.001f)
        assertEquals(2, WhatsOnLogic.minutesLeft(1000 + 61, 1000))
    }

    @Test fun newHomeBlockGoesNextToItsNeighbourNotToTheEnd() {
        val old = listOf("hero", "tiles", "resume", "favch", "chnow", "trend", "because", "wl", "hist", "newm", "topm", "news", "tops", "sg", "mg")
        val n = HomeLayout.normalize(old)
        assertEquals(old.size + 2, n.size)   // 2.0.10: nowfav + newrel
        assertEquals(n.indexOf("resume") + 1, n.indexOf("nowfav"))
        assertEquals(n.indexOf("newm") + 1, n.indexOf("newrel"))
        assertEquals("hero", n.first())
        // a user who moved "resume" down keeps the order; the new block follows it
        val moved = listOf("hero", "tiles", "favch", "chnow", "trend", "because", "wl", "hist", "newm", "resume", "topm", "news", "tops", "sg", "mg")
        val m = HomeLayout.normalize(moved)
        assertEquals(m.indexOf("resume") + 1, m.indexOf("nowfav"))
        assertEquals(m.indexOf("newm") + 1, m.indexOf("newrel"))
        assertTrue(HomeLayout.blocks.any { it.id == "nowfav" })
    }

    // ── Game start note ──
    @Test fun gameStartsOnceAtKickoff() {
        val t = 1_800_000_000L
        assertTrue(GameStartLogic.starts(prevState = 0, state = 1, start = t, nowSec = t + 30))
        assertTrue(GameStartLogic.starts(null, 1, t, t + 300))           // app opened just after kickoff
        assertFalse(GameStartLogic.starts(null, 1, t, t + 3600))         // opened in the second half: no note
        assertFalse(GameStartLogic.starts(1, 1, t, t + 30))              // already running
        assertFalse(GameStartLogic.starts(0, 0, t, t - 60))
        assertFalse(GameStartLogic.starts(1, 2, t, t + 9000))
        assertTrue(GameStartLogic.alreadyWatching("c2", listOf("c1", "c2")))
        assertFalse(GameStartLogic.alreadyWatching(null, listOf("c1")))
        assertFalse(GameStartLogic.alreadyWatching("c9", listOf("c1")))
    }

    @Test fun gameStartCardFocusesWatch() {
        var watched = 0; var closed = 0
        rule.setContent { GameStartCard(game(1, 0L), canWatch = true, modifier = androidx.compose.ui.Modifier, onClose = { closed++ }) { watched++ } }
        rule.mainClock.advanceTimeBy(400); rule.waitForIdle()
        rule.onNodeWithTag("game-watch").assertIsFocused()
        assertTrue(rule.onAllNodesWithText("Lakers – Celtics").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("game-watch").performClick()
        assertEquals(1, watched)
        rule.onNodeWithTag("game-close").performClick()
        assertEquals(1, closed)
    }

    @Test fun gameStartCardWithoutChannelOffersOnlyClose() {
        rule.setContent { GameStartCard(game(1, 0L), canWatch = false, modifier = androidx.compose.ui.Modifier, onClose = {}) {} }
        rule.mainClock.advanceTimeBy(400); rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("game-watch").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("game-close").assertIsFocused()
    }
}
