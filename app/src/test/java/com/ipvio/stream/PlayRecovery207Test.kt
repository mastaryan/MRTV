package com.ipvio.stream

import com.ipvio.stream.PlayRecovery.OnError
import com.ipvio.stream.PlayRecovery.Toggle
import org.junit.Assert.*
import org.junit.Test

/**
 * MR TV 2 (2.0.7): pause, skip and rewind never break playback of movies, episodes, catch-up and recordings.
 * The player follows these rules (PlayerScreen calls exactly these functions); every scenario Ryan listed is here.
 */
class PlayRecovery207Test {
    private val min = 60_000L
    private val movie = 120 * min            // a 2 h movie

    // ───── repeated fast skips ─────

    @Test fun fastSkips_neverLeaveTheTitle_andLandExactNearTheEnd() {
        var t = 5_000L
        repeat(40) { t = PlayRecovery.clampSeek(t - 10_000L, movie) }        // 40× back from 5 s
        assertEquals(0L, t)
        repeat(1_000) { t = PlayRecovery.clampSeek(t + 30_000L, movie) }     // far past the end
        assertEquals(movie - PlayRecovery.END_MARGIN_MS, t)
        assertTrue("near the end: exact, never a key frame behind the end", PlayRecovery.exactSeek(false, movie - 5 * min, t, movie))
        // ordinary short skips: exact; long jumps in the middle: nearest key frame (fast on TV sticks), as in 2.0.6
        assertTrue(PlayRecovery.exactSeek(false, 30 * min, 30 * min + 10_000L, movie))
        assertFalse(PlayRecovery.exactSeek(false, 10 * min, 50 * min, movie))
        // catch-up and live: always exact
        assertTrue(PlayRecovery.exactSeek(true, 10 * min, 50 * min, movie))
        // unknown length (some servers send none): only "not below 0"
        assertEquals(999_999_999L, PlayRecovery.clampSeek(999_999_999L, 0L))
        assertEquals(0L, PlayRecovery.clampSeek(-5L, 0L))
        // a very short title: never a negative target
        assertEquals(0L, PlayRecovery.clampSeek(10_000L, 1_000L))
    }

    // ───── long pause, then resume (connection / token expired) ─────

    @Test fun longPause_serverDropsConnection_whilePaused_waitsForPlay_thenReopensAtThePosition() {
        val pos = 47 * min + 12_000L
        // the idle connection is cut (IO error, status 0) or the token expired (403) while paused
        for (status in listOf(0, 403, 401, 410)) {
            assertEquals(OnError.WAIT_FOR_PLAY, PlayRecovery.onError(false, status, playedBefore = true, decoder = false, playWhenReady = false, reopens = 0))
        }
        // play pressed: try again (not "play" on a failed player, which does nothing)
        assertEquals(Toggle.RETRY, PlayRecovery.toggle(playWhenReady = false, failed = true))
        // at the same place (2 s earlier, nothing is missed)
        assertEquals(pos - PlayRecovery.REWIND_ON_REOPEN_MS, PlayRecovery.resumeAt(pos, 0L, movie))
        // the player lost its position in the error: the last position seen while playing is used
        assertEquals(pos - PlayRecovery.REWIND_ON_REOPEN_MS, PlayRecovery.resumeAt(0L, pos, movie))
    }

    @Test fun errorWhilePlaying_afterItPlayed_reopensThreeTimes_thenAsBefore() {
        for (status in listOf(0, 401, 403, 404, 408, 410, 416, 429, 458, 500, 503, 509)) {
            assertEquals("status $status", OnError.REOPEN, PlayRecovery.onError(false, status, true, false, true, 0))
        }
        assertEquals(OnError.REOPEN, PlayRecovery.onError(false, 403, true, false, true, 2))
        assertEquals(OnError.AS_BEFORE, PlayRecovery.onError(false, 403, true, false, true, PlayRecovery.MAX_REOPENS))
        // growing, short pauses between tries
        assertTrue(PlayRecovery.reopenDelayMs(1) < PlayRecovery.reopenDelayMs(3))
        assertTrue(PlayRecovery.reopenDelayMs(9) <= 3_000L)
    }

    @Test fun neverPlayed_decoder_live_unchanged() {
        // a link that never played: the 2.0.6 handling (other source, dead-link note, message)
        assertEquals(OnError.AS_BEFORE, PlayRecovery.onError(false, 404, playedBefore = false, decoder = false, playWhenReady = true, reopens = 0))
        assertEquals(OnError.AS_BEFORE, PlayRecovery.onError(false, 0, false, false, false, 0))
        // decoder problems are the device's, not the connection's
        assertEquals(OnError.AS_BEFORE, PlayRecovery.onError(false, 0, true, true, true, 0))
        // Live TV keeps its own reconnect (50 tries, live picture)
        assertEquals(OnError.AS_BEFORE, PlayRecovery.onError(true, 0, true, false, true, 0))
        assertEquals(OnError.AS_BEFORE, PlayRecovery.onError(true, 0, true, false, false, 0))
        // a redirect or 302-style answer is not a reason
        assertEquals(OnError.AS_BEFORE, PlayRecovery.onError(false, 302, true, false, true, 0))
    }

    // ───── seeks past the buffer / near the end ─────

    @Test fun seekPastTheBuffer_intoADeadConnection_reopensAtTheTarget() {
        // the player reports the seek target as its position while it opens the new range
        val target = 95 * min
        assertEquals(OnError.REOPEN, PlayRecovery.onError(false, 0, true, false, true, 0))
        assertEquals(target - PlayRecovery.REWIND_ON_REOPEN_MS, PlayRecovery.resumeAt(target, 30 * min, movie))
        // never past the end on reopen
        assertEquals(movie - PlayRecovery.END_MARGIN_MS, PlayRecovery.resumeAt(movie + 9_000L, 0L, movie))
    }

    @Test fun endedLongBeforeTheEnd_continues_realEndFinishes() {
        assertTrue(PlayRecovery.reopenAtEnd(false, 40 * min, movie, 0))                  // server closed at 40 min
        assertFalse(PlayRecovery.reopenAtEnd(false, movie - 20_000L, movie, 0))          // the real end (credits)
        assertFalse(PlayRecovery.reopenAtEnd(false, 40 * min, movie, PlayRecovery.MAX_REOPENS))   // gives up, ends normally
        assertFalse(PlayRecovery.reopenAtEnd(false, 40 * min, 0L, 0))                    // unknown length: ends as before
        assertFalse(PlayRecovery.reopenAtEnd(true, 40 * min, movie, 0))                  // live: own reconnect
    }

    // ───── seek + pause back to back ─────

    @Test fun pauseRightAfterASeek_whileBuffering_pauses() {
        // after a seek the player buffers: "is playing" is false but play was asked for → the key must PAUSE
        assertEquals(Toggle.PAUSE, PlayRecovery.toggle(playWhenReady = true, failed = false))
        assertEquals(Toggle.PLAY, PlayRecovery.toggle(playWhenReady = false, failed = false))
    }

    // ───── no stuck spinner ─────

    @Test fun watchdog_reopensTwice_thenAClearNoteInsteadOfAnEndlessSpinner() {
        val now = 1_000_000L
        assertFalse(PlayRecovery.watchdogDue(0L, now, 0))
        assertFalse(PlayRecovery.watchdogDue(now - 10_000L, now, 0))
        assertFalse(PlayRecovery.watchdogDue(now - 29_000L, now, 0))
        assertTrue(PlayRecovery.watchdogDue(now - 31_000L, now, 0))
        assertTrue(PlayRecovery.watchdogDue(now - 31_000L, now, 1))
        assertFalse(PlayRecovery.watchdogDue(now - 31_000L, now, PlayRecovery.WATCHDOG_TRIES))
        // a hang counts as "failed": OK / play tries again
        assertEquals(Toggle.RETRY, PlayRecovery.toggle(playWhenReady = true, failed = true))
    }

    @Test fun recordingsAndCatchUp_useTheSameRules() {
        // a recording file (still growing) that "ends" at the current end of the file continues
        assertTrue(PlayRecovery.reopenAtEnd(false, 10 * min, 60 * min, 0))
        // catch-up is not "live": reopen like a movie
        assertEquals(OnError.REOPEN, PlayRecovery.onError(false, 403, true, false, true, 0))
    }
}
