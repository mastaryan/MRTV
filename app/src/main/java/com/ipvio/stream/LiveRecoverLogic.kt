package com.ipvio.stream

/**
 * MR TV 2 (2.0.18): pure live-playback recovery rules (hand-ported from upstream 1.5.4/1.5.8 + byte-flow stall gate).
 * - First 2 live errors/ends retry quietly (spinner only); message appears from the 3rd attempt.
 * - The 30-end STATE_ENDED cap resets after 60 s of clean playback so long sessions don't permanently stop reconnecting.
 * - Live HTTP 401/403 connection-limit refusals retry up to 4 times (3, 5, 8, 12 s).
 * - Stall watchdog only reconnects when no new bytes/progress have arrived for the stall window (10 s live).
 */
object LiveRecoverLogic {
    const val BEHIND_LIVE_WINDOW = 1002
    const val SILENT_TRIES = 2
    const val STABLE_MS = 60_000L
    const val MAX_ENDS = 30
    const val LIMIT_TRIES = 4

    fun retryDelayMs(live: Boolean, attempt: Int, errorCode: Int): Long {
        val n = attempt.coerceAtLeast(1)
        if (!live) return minOf(1500L * n, 15_000L)
        if (errorCode == BEHIND_LIVE_WINDOW) return 0L
        return when (n) {
            1 -> 250L
            2 -> 1_000L
            else -> minOf(1_500L * (n - 1), 10_000L)
        }
    }

    fun limitRetry(live: Boolean, status: Int, retries: Int): Boolean =
        live && (status == 401 || status == 403) && retries < LIMIT_TRIES

    fun limitDelayMs(attempt: Int): Long = when (attempt.coerceAtLeast(1)) {
        1 -> 3_000L
        2 -> 5_000L
        3 -> 8_000L
        else -> 12_000L
    }

    fun showMessage(live: Boolean, attempt: Int, errorCode: Int): Boolean =
        !live || (errorCode != BEHIND_LIVE_WINDOW && attempt > SILENT_TRIES)

    fun stallMs(live: Boolean): Long = if (live) 10_000L else PlayRecovery.WATCHDOG_VOD_MS

    fun nextEnds(ends: Int, readySinceMs: Long, nowMs: Long): Int =
        if (readySinceMs > 0L && nowMs - readySinceMs >= STABLE_MS) 1 else ends + 1

    fun shouldReconnectStall(live: Boolean, bufSinceMs: Long, nowMs: Long, lastProgressMs: Long): Boolean {
        if (bufSinceMs <= 0L) return false
        val limit = stallMs(live)
        if (nowMs - bufSinceMs <= limit) return false
        if (!live) return true
        return lastProgressMs <= 0L || (nowMs - lastProgressMs) >= limit
    }
}
