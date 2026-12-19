package com.ipvio.stream

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors

/**
 * 2.0.18 fix: one dedicated low-priority thread for background Sports work (guide index, matching all games).
 * It never occupies [kotlinx.coroutines.Dispatchers.Default], so Sports Overview, Match Center and My Locals
 * (which compute on Default) are never queued behind a long matching pass on a 4-core Fire Stick.
 */
object SportBg {
    val dispatcher: CoroutineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            r.run()
        }, "mrtv-sport-bg").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    /**
     * 2.0.18: fast lane for ONE game (Watch live / Match Center / featured game). Its own normal-priority thread,
     * so a single game is never queued behind the background prewarm / matchAll on [dispatcher] and is not
     * slowed down by that thread's background priority.
     */
    val fast: CoroutineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mrtv-sport-fast").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}
