package com.ipvio.stream

/**
 * MR TV 2 (2.0.7): rules that keep pause, skip and rewind from breaking playback of movies, episodes, catch-up shows
 * and recordings (Live TV has its own reconnect). Pure functions, used by the player and tested on their own.
 *
 * - A title that has already played and then fails (connection dropped during a long pause, link token expired,
 *   connection limit hit for a moment, seek past the buffer into a dead connection) is opened again AT THE SAME
 *   POSITION with a fresh connection, a few times, instead of showing an error or marking the link broken.
 * - A stream that "ends" long before its end (server closed the connection) is reopened at the position too.
 * - A buffering watchdog reopens (prepare() alone does nothing while the player is buffering).
 * - Seeks are clamped inside the title and are exact near the end, so a skip never lands behind the end by accident.
 */
object PlayRecovery {
    /** Reopens in a row before the normal error handling takes over. */
    const val MAX_REOPENS = 3

    /** After this much smooth playback since the last reopen the counter starts again. */
    const val REOPEN_RESET_MS = 20_000L

    /** Stream "ended" more than this before its known end: the connection dropped, it did not end. */
    const val EARLY_END_MS = 90_000L

    /** A reopened title starts this much earlier, so nothing is missed (the last seconds before a drop are often lost). */
    const val REWIND_ON_REOPEN_MS = 2_000L

    /** Seeks land at most this close to the end (a skip into the very end would end the title). */
    const val END_MARGIN_MS = 1_500L

    /** Seeks this close to the end are exact (a key frame could lie behind the end). */
    const val EXACT_NEAR_END_MS = 30_000L

    /** Buffering this long while it should play: the connection hangs (movies/series; as in 2.0.6). */
    const val WATCHDOG_VOD_MS = 30_000L

    /** Watchdog reopens for movies/series before the "try again" note (as in 2.0.6: two). */
    const val WATCHDOG_TRIES = 2

    /**
     * Should the player reopen the title at its position after this error? Only when it has played before (so the link
     * itself works) and the error is about the connection or the link's access, never for decoder problems.
     * HTTP 401/403/404/410 after playing usually mean an expired token or a briefly hit connection limit.
     */
    fun reopenable(status: Int, playedBefore: Boolean, decoder: Boolean, reopens: Int): Boolean {
        if (decoder || !playedBefore || reopens >= MAX_REOPENS) return false
        return status == 0 || status == 401 || status == 403 || status == 404 || status == 408 || status == 410 ||
            status == 416 || status == 429 || status == 458 || status == 509 || status in 500..599
    }

    /**
     * Error while paused after the title played (the server dropped the idle connection, the token ran out): keep the
     * paused picture and reopen when play is pressed – not now (it would only fail again while paused) and not counted.
     */
    fun reopenWhenPlayed(status: Int, playedBefore: Boolean, decoder: Boolean, playWhenReady: Boolean): Boolean =
        !playWhenReady && reopenable(status, playedBefore, decoder, 0)

    /** Pause before reopen [n] (1-based): short, growing. */
    fun reopenDelayMs(n: Int): Long = (700L * n).coerceIn(500L, 3_000L)

    /** Where to reopen: the position the viewer was at (or seeking to), a little earlier, inside the title. */
    fun resumeAt(posMs: Long, lastGoodMs: Long, durMs: Long): Long {
        val p = if (posMs > 0) posMs else lastGoodMs
        var t = (p - REWIND_ON_REOPEN_MS).coerceAtLeast(0L)
        if (durMs > 0) t = t.coerceAtMost((durMs - END_MARGIN_MS).coerceAtLeast(0L))
        return t
    }

    /** Did the stream end long before its end? ([lastGoodMs] = last position seen while playing.) */
    fun endedEarly(lastGoodMs: Long, durMs: Long): Boolean = durMs > 0 && lastGoodMs >= 0 && durMs - lastGoodMs > EARLY_END_MS

    /** Seek target inside the title (never negative, never into the last [END_MARGIN_MS]). Unknown length: only ≥ 0. */
    fun clampSeek(t: Long, durMs: Long): Long {
        var r = t.coerceAtLeast(0L)
        if (durMs > 0) r = r.coerceAtMost((durMs - END_MARGIN_MS).coerceAtLeast(0L))
        return r
    }

    /** Exact seek (instead of the nearest key frame): short skips, catch-up/live, and anything near the end. */
    fun exactSeek(liveOrArchive: Boolean, fromMs: Long, toMs: Long, durMs: Long): Boolean =
        liveOrArchive || VodBuffer.exactSeek(fromMs, toMs) || (durMs > 0 && toMs >= durMs - EXACT_NEAR_END_MS)

    /** Buffering watchdog for movies/episodes: due after [WATCHDOG_VOD_MS], at most [WATCHDOG_TRIES] times. */
    fun watchdogDue(bufferingSinceMs: Long, nowMs: Long, tries: Int): Boolean =
        bufferingSinceMs > 0 && nowMs - bufferingSinceMs > WATCHDOG_VOD_MS && tries < WATCHDOG_TRIES

    enum class Toggle { PLAY, PAUSE, RETRY }

    /**
     * Play/pause key: by what the viewer asked for ([playWhenReady]), not by "is a picture moving" – while it buffers
     * after a seek a press must pause, not "play" again. In an error or a hang it tries again.
     */
    fun toggle(playWhenReady: Boolean, failed: Boolean): Toggle = when {
        failed -> Toggle.RETRY
        playWhenReady -> Toggle.PAUSE
        else -> Toggle.PLAY
    }

    enum class OnError {
        /** Paused: keep the picture, reopen when play is pressed. */
        WAIT_FOR_PLAY,
        /** Reopen at the position now (after [reopenDelayMs]). */
        REOPEN,
        /** The player's normal error handling (retries, other source, message) – as before 2.0.7. */
        AS_BEFORE
    }

    /** What the player does with an error. Live TV (not catch-up) always keeps its own reconnect ([OnError.AS_BEFORE]). */
    fun onError(liveNotArchive: Boolean, status: Int, playedBefore: Boolean, decoder: Boolean, playWhenReady: Boolean, reopens: Int): OnError = when {
        liveNotArchive -> OnError.AS_BEFORE
        reopenWhenPlayed(status, playedBefore, decoder, playWhenReady) -> OnError.WAIT_FOR_PLAY
        reopenable(status, playedBefore, decoder, reopens) -> OnError.REOPEN
        else -> OnError.AS_BEFORE
    }

    /** At "ended": reopen (it stopped long before its end) instead of finishing the title? */
    fun reopenAtEnd(live: Boolean, lastGoodMs: Long, durMs: Long, reopens: Int): Boolean =
        !live && reopens < MAX_REOPENS && endedEarly(lastGoodMs, durMs)
}
