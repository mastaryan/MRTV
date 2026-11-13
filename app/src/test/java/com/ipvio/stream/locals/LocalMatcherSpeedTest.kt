package com.ipvio.stream.locals

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** MR TV 2 (2.0.7): saved cities load fast and the cache returns the same result. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LocalMatcherSpeedTest {
    private val cat by lazy { DmaCatalog.parse(File("src/main/assets/locals/dmas.json").readText()) }

    @Test fun bigListIsQuickAndCached() {
        val names = ArrayList<String>()
        for (i in 0 until 20_000) names.add("US: RANDOM CHANNEL $i HD")
        names.add("US: WLEX 18 NBC LEXINGTON"); names.add("US: ABC 36 LEXINGTON WTVQ")
        val lex = cat.market(541)!!
        val t0 = System.nanoTime()
        val a = LocalMatcher.channelsCached(lex, names, { it })
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("took $ms ms", ms < 3_000)
        assertEquals(LocalMatcher.channels(lex, names, { it }), a)
        assertTrue(a.contains("US: WLEX 18 NBC LEXINGTON"))
        assertSame(a, LocalMatcher.channelsCached(lex, names, { it }))
        // a different list object is matched again
        assertNull(LocalMatcher.cached(lex, ArrayList(names)))
    }
}
