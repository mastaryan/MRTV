package com.ipvio.stream

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/** MR TV 2 (2.0.7), phase 3 item 3: a recording survives a short drop where the provider refuses the first reconnects. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RecorderReconnect207Test {
    private var server: HttpServer? = null
    private var tap: LiveTap? = null
    @After fun tearDown() { tap?.close(); server?.stop(0) }

    /** 1st request: data then the stream ends (drop); next [refuse] requests: 403; then data again. */
    private fun serve(refuse: Int): Pair<String, AtomicInteger> {
        val hits = AtomicInteger()
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/live.ts") { ex ->
            val n = hits.incrementAndGet()
            if (n in 2..(1 + refuse)) { ex.sendResponseHeaders(403, -1); ex.close(); return@createContext }
            val body = ByteArray(188 * 400) { 0x47 }
            ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
        }
        s.start(); server = s
        return "http://127.0.0.1:${s.address.port}/live.ts" to hits
    }

    private fun newTap(url: String): LiveTap {
        val dir = createTempDir("tap")
        return LiveTap(1, url, dir, 50L * 1024 * 1024, "test").also { tap = it }
    }

    private fun waitFor(ms: Long, ok: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ok()) return true; Thread.sleep(50) }
        return ok()
    }

    @Test fun rules() {
        assertTrue(TapLogic.retryRefusal(true, true, 0))
        assertTrue(TapLogic.retryRefusal(true, true, TapLogic.REC_REFUSAL_RETRIES - 1))
        assertFalse(TapLogic.retryRefusal(true, true, TapLogic.REC_REFUSAL_RETRIES))
        assertFalse(TapLogic.retryRefusal(false, true, 0))   // no recording: unchanged (error right away)
        assertFalse(TapLogic.retryRefusal(true, false, 0))   // never got data (wrong login): unchanged
    }

    @Test fun recordingKeepsGoingAfterRefusedReconnects() {
        val (url, hits) = serve(refuse = 2)
        val t = newTap(url)
        t.recordings = 1
        t.begin()
        val first = 188L * 400
        assertTrue(waitFor(15_000) { t.written >= first * 2 })     // data again after the drop + 2 refusals
        assertNull(t.failure)
        assertTrue(hits.get() >= 4)
    }

    @Test fun withoutRecordingARefusalStillEndsTheBuffer() {
        val (url, _) = serve(refuse = 2)
        val t = newTap(url)
        t.begin()
        assertTrue(waitFor(10_000) { t.failure != null })
        assertEquals(188L * 400, t.written)
    }
}
