package com.ipvio.stream

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * MR TV 2 (2.0.7): Multi View 2 × 2. Offered only on mid/high memory boxes whose decoder reports ≥ 4 instances and that are
 * not on the weak-model list; GRID and BIG stay; every 2 × 2 tile plays at the lowest quality; refused tiles say
 * "connection limit".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class MultiView207Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun ch(i: Int) = Item("c$i", Kind.LIVE, "Channel $i", null, "http://t.invalid/$i", null, "News")
    private val live = (1..8).map { ch(it) }

    @Test fun quadNeedsMidOrHighMemoryAndFourDecoders() {
        assertFalse(MultiViewCaps.quadAllowed(0, 16, "SomeBox"))      // low memory
        assertFalse(MultiViewCaps.quadAllowed(1, 3, "SomeBox"))       // too few decoders
        assertFalse(MultiViewCaps.quadAllowed(2, 0, "SomeBox"))       // unknown decoder count = not offered
        assertTrue(MultiViewCaps.quadAllowed(1, 4, "SomeBox"))
        assertTrue(MultiViewCaps.quadAllowed(2, 32, "SHIELD Android TV"))
    }

    @Test fun weakModelsAreForcedToTwo() {
        for (m in listOf("AFTSS", "AFTSSS", "AFTMM", " aftt ", "Chromecast HD", "MIBOX4")) {
            assertTrue(m, MultiViewCaps.isWeakModel(m))
            assertFalse(m, MultiViewCaps.quadAllowed(2, 32, m))
        }
        assertFalse(MultiViewCaps.isWeakModel("AFTKA"))   // Fire TV Stick 4K Max is fine
    }

    @Test fun layoutCycleKeepsGridAndBigAndAddsQuadOnlyWhenAllowed() {
        assertEquals(listOf(MultiViewLogic.GRID, MultiViewLogic.BIG), MultiViewLogic.layouts(false))
        assertEquals(MultiViewLogic.BIG, MultiViewLogic.next(MultiViewLogic.GRID, false))
        assertEquals(MultiViewLogic.GRID, MultiViewLogic.next(MultiViewLogic.BIG, false))
        assertEquals(MultiViewLogic.QUAD, MultiViewLogic.next(MultiViewLogic.BIG, true))
        assertEquals(MultiViewLogic.GRID, MultiViewLogic.next(MultiViewLogic.QUAD, true))
        assertEquals(MultiViewLogic.GRID, MultiViewLogic.next(MultiViewLogic.QUAD, false))   // can never stay in 2 × 2 when not allowed
        assertEquals(2, MultiViewLogic.slotsOf(MultiViewLogic.GRID))
        assertEquals(2, MultiViewLogic.slotsOf(MultiViewLogic.BIG))
        assertEquals(4, MultiViewLogic.slotsOf(MultiViewLogic.QUAD))
    }

    @Test fun startAndFillChannelsAreDistinctFavoritesFirst() {
        val s = MultiViewLogic.startChannels(live, listOf("c5", "c5", "c9"), listOf("c2"), 2)
        assertEquals(listOf("c5", "c2"), s.map { it.id })
        val q = MultiViewLogic.fill(s, 4, live, listOf("c5", "c7"), listOf("c2", "c3"))
        assertEquals(listOf("c5", "c2", "c7", "c3"), q.map { it.id })
        assertEquals(q, MultiViewLogic.fill(q, 4, live, emptyList(), emptyList()))
        assertEquals(listOf("c1"), MultiViewLogic.fill(emptyList(), 4, listOf(ch(1)), emptyList(), emptyList()).map { it.id })
        // 2.0.6 behaviour unchanged for two tiles
        assertEquals(listOf("c1", "c2"), MultiViewLogic.startChannels(live, emptyList(), emptyList()).map { it.id })
    }

    @Test fun quadTilesGetLowestQuality() {
        val withSound = MultiViewLogic.tileQuality(true, true)
        val muted = MultiViewLogic.tileQuality(true, false)
        assertEquals(withSound, muted)
        assertTrue(withSound.first <= 640 && withSound.second <= 360)
        assertTrue(withSound.third <= MultiViewLogic.tileQuality(false, false).third)
        assertEquals(Triple(960, 540, 3_500_000), MultiViewLogic.tileQuality(false, true))   // two screens as before
    }

    @Test fun connectionLimitStatuses() {
        for (c in listOf(401, 403, 429, 458, 509)) assertTrue("$c", MultiViewLogic.isConnectionLimit(c))
        for (c in listOf(0, 200, 404, 410, 500, 502)) assertFalse("$c", MultiViewLogic.isConnectionLimit(c))
    }

    private fun tiles() = rule.onAllNodesWithTag("mv-tile", useUnmergedTree = true).fetchSemanticsNodes().size

    private fun cycle() { rule.onNodeWithTag("mv-layout").performClick(); rule.waitForIdle() }

    @Test fun screenShowsFourTilesOnlyWhenAllowed() {
        rule.setContent { MultiViewScreen(live, quadOk = true, onClose = {}) }
        rule.waitForIdle()
        assertEquals(2, tiles())          // GRID
        cycle(); assertEquals(2, tiles()) // BIG
        cycle(); assertEquals(4, tiles()) // 2 × 2
        cycle(); assertEquals(2, tiles()) // back to GRID
        cycle(); cycle(); assertEquals(4, tiles())
    }

    @Test fun screenNeverOffersQuadOnWeakBox() {
        rule.setContent { MultiViewScreen(live, quadOk = false, onClose = {}) }
        rule.waitForIdle()
        repeat(5) { cycle(); assertEquals(2, tiles()) }
    }

    /** A tile refused with 509 (provider's connection limit) shows the "Connection limit reached" note; a 404 does not. */
    @Test fun refusedTileShowsConnectionLimitNote() {
        val srv = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/") { ex -> val code = if (ex.requestURI.path.contains("full")) 509 else 404; ex.sendResponseHeaders(code, -1); ex.close() }
        srv.start()
        try {
            val base = "http://127.0.0.1:" + srv.address.port
            val chans = listOf(Item("a", Kind.LIVE, "A", null, "$base/full/1.ts", null, "News"), Item("b", Kind.LIVE, "B", null, "$base/gone/2.ts", null, "News"))
            rule.setContent { MultiViewScreen(chans, quadOk = true, onClose = {}) }
            rule.waitUntil(20_000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                rule.onAllNodesWithTag("mv-limit", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                    rule.onAllNodesWithTag("mv-failed", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, rule.onAllNodesWithTag("mv-limit", useUnmergedTree = true).fetchSemanticsNodes().size)
            assertEquals(1, rule.onAllNodesWithTag("mv-failed", useUnmergedTree = true).fetchSemanticsNodes().size)
        } finally { srv.stop(0) }
    }

    @Test fun watchdogReopensOnlyEndedOrFrozenLiveTiles() {
        assertTrue(MultiViewLogic.stuck(ended = true, failed = false, playWhenReady = true, sinceMs = 0))
        assertTrue(MultiViewLogic.stuck(false, false, true, MultiViewLogic.STUCK_MS))
        assertFalse(MultiViewLogic.stuck(false, false, true, MultiViewLogic.STUCK_MS - 1))
        assertFalse(MultiViewLogic.stuck(false, false, false, 60_000))   // paused on purpose
        assertFalse(MultiViewLogic.stuck(true, true, true, 60_000))      // failed: the message stays, no loop
    }
}
