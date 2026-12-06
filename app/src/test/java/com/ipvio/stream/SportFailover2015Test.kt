package com.ipvio.stream

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** 2.0.15: sports playback tries the next ranked channel after a start failure, at most three times. */
class SportFailover2015Test {
    @Before fun setup() { SportFailover.resetForTest() }
    @After fun tearDown() { SportFailover.resetForTest() }

    private fun ch(id: String, title: String) =
        Item(id, Kind.LIVE, title, null, "http://t.invalid/$id.ts", null, "|NA| USA NCAA")

    private val east = ch("east", "Fox East")
    private val west = ch("west", "Fox West")
    private val alt = ch("alt", "BTN")
    private val extra = ch("extra", "CBS")
    private val ranked get() = listOf(east, west, alt, extra)
    private val game = "College Football|iu-vs-osu"

    @Test fun failoverOrderFollowsRankedList() {
        SportFailover.begin(game, ranked, east)
        val first = SportFailover.onStartFailed()
        assertEquals(SportFailover.Action.SWITCH, first.action)
        assertEquals("west", first.next?.id)
        assertEquals("Fox East hat nicht gestartet, wechsle zu Fox West.", first.notice)
        val second = SportFailover.onStartFailed()
        assertEquals("alt", second.next?.id)
        assertEquals("Fox West hat nicht gestartet, wechsle zu BTN.", second.notice)
    }

    @Test fun stopsAfterThreeChannelsAndDoesNotLoop() {
        SportFailover.begin(game, ranked, east)
        assertEquals("west", SportFailover.onStartFailed().next?.id)
        assertEquals("alt", SportFailover.onStartFailed().next?.id)
        val last = SportFailover.onStartFailed()
        assertEquals(SportFailover.Action.GIVE_UP, last.action)
        assertNull(last.next)
        assertEquals("Kein Sender hat gestartet. Bitte einen anderen wählen.", last.notice)
        val again = SportFailover.onStartFailed()
        assertEquals(SportFailover.Action.NONE, again.action)
        assertFalse(SportFailover.isWaiting())
    }

    @Test fun rememberedWinnerIsTriedFirstNextTime() {
        SportFailover.begin(game, ranked, east)
        SportFailover.onStartFailed() // east -> west
        SportFailover.onFirstFrame("west")
        assertEquals("west", SportFailover.winner(game))
        SportFailover.abandon()
        val nextTime = SportFailover.order(ranked, game)
        assertEquals(listOf("west", "east", "alt", "extra"), nextTime.map { it.id })
        SportFailover.begin(game, ranked, nextTime.first())
        assertEquals("west", SportFailover.session()?.currentId)
    }

    @Test fun cancelOnManualPickStopsFailover() {
        SportFailover.begin(game, ranked, east)
        assertTrue(SportFailover.isWaiting())
        SportFailover.cancel()
        assertFalse(SportFailover.isWaiting())
        val d = SportFailover.onStartFailed()
        assertEquals(SportFailover.Action.NONE, d.action)
        assertNull(SportFailover.winner(game))
    }

    @Test fun midStreamFailureDoesNotFailover() {
        SportFailover.begin(game, ranked, east)
        SportFailover.onFirstFrame("east")
        assertFalse(SportFailover.suppressInitialReconnect())
        val d = SportFailover.onStartFailed()
        assertEquals(SportFailover.Action.NONE, d.action)
        assertEquals("east", SportFailover.winner(game))
        assertTrue(SportFailover.session()?.gotFrame == true)
    }

    @Test fun liveTvStartWithoutSessionDoesNothing() {
        assertEquals(SportFailover.Action.NONE, SportFailover.onStartFailed().action)
        SportFailover.begin(game, ranked, east)
        SportFailover.onPlaybackStart("cnn")
        assertNull(SportFailover.session())
        assertEquals(SportFailover.Action.NONE, SportFailover.onStartFailed().action)
    }

    @Test fun shortListGivesUpWithoutRepeatingAChannel() {
        SportFailover.begin(game, listOf(east, west), east)
        assertEquals("west", SportFailover.onStartFailed().next?.id)
        val done = SportFailover.onStartFailed()
        assertEquals(SportFailover.Action.GIVE_UP, done.action)
        assertEquals(SportFailover.Action.NONE, SportFailover.onStartFailed().action)
    }

    @Test fun forgetsWinnerWhenTheGameEnds() {
        SportFailover.begin(game, ranked, west)
        SportFailover.onFirstFrame("west")
        SportFailover.forgetEnded(listOf(game))
        assertNull(SportFailover.winner(game))
        assertNull(SportFailover.session())
        assertEquals(listOf("east", "west", "alt", "extra"), SportFailover.order(ranked, game).map { it.id })
    }
}
