package com.ipvio.stream

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 2.0.15 fix: tapping a row in "Choose another channel" must start that channel,
 * not keep playing the previous (wrong) one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SportPick2015Test {
    private lateinit var ctx: android.content.Context

    @Before fun setup() {
        ctx = RuntimeEnvironment.getApplication()
        DeadLinks.init(ctx)
        DeadLinks.clear(ctx)
        SportWatch.setSlots(emptyList())
        SportWatch.setLocalHints(emptyList())
        SportWatch.clearIndexes()
        SportData.clearCaches()
        SportFix.map.clear()
        SportFix.init(ctx)
    }

    @After fun tearDown() {
        DeadLinks.clear(ctx)
        SportWatch.clearIndexes()
        SportData.clearCaches()
        SportFix.map.clear()
    }

    private fun ch(id: String, title: String, group: String) =
        Item(id, Kind.LIVE, title, null, "http://t.invalid/$id.ts", null, group)

    private fun team(name: String, short: String) = SportData.Team(name, short, "", null, null, false)

    @Test fun applyPickStartsChosenChannelNotThePreviousOne() {
        val wrong = ch("e54", "US (ESPN+ 054) | Detroit Red Wings vs. Boston Bruins Dec 05 12…", "|NA| USA NHL")
        val pistons = ch("det", "NBA DETROIT PISTONS", "|NA| USA NBA")
        val celtics = ch("bos", "NBA BOSTON CELTICS", "|NA| USA NBA")
        val live = listOf(wrong, pistons, celtics)
        val g = SportData.Game(
            "nba-det-bos", "NBA", "", 1_800_000_000L, 1, "",
            team("Detroit Pistons", "Pistons"), team("Boston Celtics", "Celtics"),
            tv = "Prime Video"
        )
        SportWatch.prewarm(live)
        // First autoplay candidate may be whatever matched; then the user picks the Pistons team channel.
        SportFix.set(ctx, g, pistons.id)
        val picked = SportWatch.applyPick(g, live, pistons.id)
        assertNotNull(picked)
        assertEquals("det", picked!!.first.id)
        assertEquals("det", picked.second.first().id)
        assertEquals(pistons.id, SportFix.map[SportFix.key(g)])
        val hits = SportWatch.resolve(g, live)
        assertEquals(0, hits.first().why)
        assertEquals("det", hits.first().ch.id)
        assertEquals("det", SportWatch.playable(hits).first().id)
    }

    @Test fun unknownIdReturnsNullAndDoesNotStartAStaleChannel() {
        val g = SportData.Game(
            "g", "NBA", "", 0L, 0, "",
            team("Detroit Pistons", "Pistons"), team("Boston Celtics", "Celtics")
        )
        val live = listOf(ch("det", "NBA DETROIT PISTONS", "|NA| USA NBA"))
        assertNull(SportWatch.applyPick(g, live, "missing"))
    }
}
