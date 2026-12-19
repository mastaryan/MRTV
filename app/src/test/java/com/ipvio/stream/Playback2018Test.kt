package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Playback2018Test {
    @Before fun setup() {
        PlaybackHealth.resetForTest()
    }

    @Test fun liveBufferPlan_rebufferIs3To5Seconds() {
        assertEquals(3_000, Mem.bufferPlan(0)[3])
        assertEquals(4_000, Mem.bufferPlan(1)[3])
        assertEquals(5_000, Mem.bufferPlan(2)[3])
    }

    @Test fun liveRecoverLogic_quietFirstTwoRetries_andBackoff() {
        assertFalse(LiveRecoverLogic.showMessage(true, 1, 2001))
        assertFalse(LiveRecoverLogic.showMessage(true, 2, 2001))
        assertTrue(LiveRecoverLogic.showMessage(true, 3, 2001))
        assertFalse(LiveRecoverLogic.showMessage(true, 5, LiveRecoverLogic.BEHIND_LIVE_WINDOW))
        assertEquals(0L, LiveRecoverLogic.retryDelayMs(true, 1, LiveRecoverLogic.BEHIND_LIVE_WINDOW))
        assertEquals(250L, LiveRecoverLogic.retryDelayMs(true, 1, 2001))
        assertEquals(1_000L, LiveRecoverLogic.retryDelayMs(true, 2, 2001))
        assertEquals(3_000L, LiveRecoverLogic.retryDelayMs(true, 3, 2001))
        assertEquals(10_000L, LiveRecoverLogic.retryDelayMs(true, 20, 2001))
    }

    @Test fun liveRecoverLogic_stateEndedCapResetsAfter60sCleanPlayback() {
        val t0 = 1_000_000L
        assertEquals(30, LiveRecoverLogic.nextEnds(29, t0, t0 + 30_000L))
        assertEquals(1, LiveRecoverLogic.nextEnds(29, t0, t0 + 60_000L))
        assertEquals(1, LiveRecoverLogic.nextEnds(30, t0, t0 + 120_000L))
    }

    @Test fun liveRecoverLogic_http401403Retries4TimesWith3_5_8_12s() {
        assertTrue(LiveRecoverLogic.limitRetry(true, 401, 0))
        assertTrue(LiveRecoverLogic.limitRetry(true, 403, 3))
        assertFalse(LiveRecoverLogic.limitRetry(true, 403, 4))
        assertFalse(LiveRecoverLogic.limitRetry(false, 403, 0))
        assertFalse(LiveRecoverLogic.limitRetry(true, 404, 0))
        assertEquals(3_000L, LiveRecoverLogic.limitDelayMs(1))
        assertEquals(5_000L, LiveRecoverLogic.limitDelayMs(2))
        assertEquals(8_000L, LiveRecoverLogic.limitDelayMs(3))
        assertEquals(12_000L, LiveRecoverLogic.limitDelayMs(4))
    }

    @Test fun liveRecoverLogic_stallWatchdogOnlyReconnectsWhenNoBytesArrived() {
        val t0 = 500_000L
        assertFalse(LiveRecoverLogic.shouldReconnectStall(true, t0, t0 + 12_000L, t0 + 10_000L))
        assertTrue(LiveRecoverLogic.shouldReconnectStall(true, t0, t0 + 12_000L, t0 + 1_000L))
        assertFalse(LiveRecoverLogic.shouldReconnectStall(true, t0, t0 + 8_000L, t0))
    }

    @Test fun playbackHealth_ringBufferCapsAt12_countsAllTriggers_andScrubsUrlsAndSecrets() {
        for (i in 1..15) {
            PlaybackHealth.record(
                channelTitle = "USA - ESPN HD http://secret.panel.tv:8080/live/user1/pass1/$i.ts",
                trigger = when (i % 5) {
                    0 -> PlaybackHealth.TRIG_STREAM_ENDED
                    1 -> PlaybackHealth.TRIG_CONNECTION_LOST
                    2 -> PlaybackHealth.TRIG_STALL_TIMEOUT
                    3 -> PlaybackHealth.TRIG_HTTP_401_403
                    else -> PlaybackHealth.TRIG_BUFFERING
                },
                detail = "HTTP 403 username=alice&password=bob",
                bytesArriving = (i % 2 == 0),
                atMs = 1_700_000_000_000L + i * 1000L
            )
        }
        assertEquals(12, PlaybackHealth.recentEvents().size)
        assertEquals(3, PlaybackHealth.streamEndedReconnects)
        assertEquals(3, PlaybackHealth.connectionLostReconnects)
        assertEquals(3, PlaybackHealth.stallTimeoutReconnects)
        assertEquals(3, PlaybackHealth.http401403Retries)
        assertEquals(3, PlaybackHealth.bufferingStalls)

        val text = PlaybackHealth.format(memTier = 1, bufferMode = 0, bufferLearned = 1)
        assertTrue(text.contains("mem=mid"))
        assertTrue(text.contains("buf=auto(level=1)"))
        assertTrue(text.contains("ended=3"))
        assertFalse("URL must never appear in report", text.contains("secret.panel.tv"))
        assertFalse("Credentials must never appear in report", text.contains("pass1"))
        assertFalse("Password param must never appear in report", text.contains("bob"))

        val json = PlaybackHealth.toJson(memTier = 0, bufferMode = 1, bufferLearned = 0).toString()
        assertFalse(json.contains("secret.panel.tv"))
        assertFalse(json.contains("bob"))
    }
}
