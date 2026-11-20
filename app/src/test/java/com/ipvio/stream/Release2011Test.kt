package com.ipvio.stream

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * MR TV 2 (2.0.11, MTB-5): a stale cache (older parser, e.g. a 2.0.9 cache without the adult channels) with no saved whole
 * list must not be served at startup – the app downloads and parses again; only when that fails is the stale copy shown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Release2011Test {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val dir get() = File(ctx.filesDir, "imports").apply { mkdirs() }
    private val src get() = File(dir, "t2011.m3u")
    private val url get() = "file://" + src.absolutePath

    private val oldList = listOf(
        Item("n1", Kind.LIVE, "USA - USA NETWORK HD", null, "http://h/live/u/p/5.ts", null, "|NA| USA GENERAL")
    )

    @Before fun setUp() {
        LiveCats.use(LiveCats.parse(File("src/main/assets/mrtv2-categories.json").readText()))
        Parental.init(ctx); Parental.clearPin(ctx); Parental.setHide(ctx, false)
        PlaylistStore.clearForTest()
        PlaylistStore.gzFile(ctx, url).delete()
        // stale cache: written by the current writer, then marked as version 6 (the 2.0.9 parser)
        val bo = ByteArrayOutputStream()
        PlaylistCacheIO.write(bo, url, oldList, emptyList(), emptyMap())
        val b = bo.toByteArray(); b[3] = (PlaylistCacheIO.VERSION - 1).toByte()
        PlaylistStore.cacheFile(ctx, url).writeBytes(b)
        assertTrue(PlaylistStore.cacheFile(ctx, url).inputStream().use { PlaylistCacheIO.readHeader(it, url) }!!.stale)
    }

    @After fun tearDown() { PlaylistStore.clearForTest(); dir.deleteRecursively() }

    private val fresh = "#EXTM3U\n" +
        "#EXTINF:-1 group-title=\"|NA| USA GENERAL\",USA - USA NETWORK HD\nhttp://h/live/u/p/5.ts\n" +
        "#EXTINF:-1 group-title=\"|NA| USA NEWS\",USA - CNN\nhttp://h/live/u/p/6.ts\n" +
        "#EXTINF:-1 group-title=\"FOR ADULTS\",XX: Hot Channel\nhttp://h/live/u/p/1.ts\n"

    @Test fun staleCache_noGz_startupDownloadsAndReparses_adultsLoad() {
        src.writeText(fresh)
        val ok = runBlocking { PlaylistStore.load(ctx, url, save = false, skipNetworkWhenCached = true, ask = false) }
        assertTrue("load failed: ${PlaylistStore.error}", ok)
        val titles = PlaylistStore.channels.map { it.title }
        assertEquals("fresh list, not the 1-channel stale cache", 3, titles.size)
        assertTrue("adult channel is back", titles.contains("XX: Hot Channel"))
        assertTrue(AdultContent.isAdult(PlaylistStore.channels.first { c -> c.title.startsWith("XX") }))
        // the new cache is current, so the next start serves it without a download
        assertFalse(PlaylistStore.cacheFile(ctx, url).inputStream().use { PlaylistCacheIO.readHeader(it, url) }!!.stale)
    }

    @Test fun staleCache_noGz_downloadFails_showsStaleListAsFallback() {
        src.delete()   // offline / provider unreachable
        val ok = runBlocking { PlaylistStore.load(ctx, url, save = false, skipNetworkWhenCached = true, ask = false) }
        assertTrue("stale copy shown instead of a blank screen: ${PlaylistStore.error}", ok)
        assertEquals(listOf("USA - USA NETWORK HD"), PlaylistStore.channels.map { it.title })
        assertNull(PlaylistStore.error)
    }

    /** Task 2: refresh due at startup (no skip) + stale cache + saved whole list: the local copy is reparsed first (fast). */
    @Test fun staleCache_withGz_refreshDue_reparsesLocalCopyBeforeDownload() {
        java.util.zip.GZIPOutputStream(PlaylistStore.gzFile(ctx, url).outputStream()).use { it.write(fresh.toByteArray()) }
        src.delete()   // the download itself fails here: only the local reparse can show the 3 channels
        val ok = runBlocking { PlaylistStore.load(ctx, url, save = false, skipNetworkWhenCached = false, ask = false) }
        assertTrue(ok)
        assertEquals(3, PlaylistStore.channels.size)
        assertTrue(PlaylistStore.channels.any { it.group == "FOR ADULTS" })
    }

    /** IPVIO 1.4 port: the faster per-category IgnoredGroups.filter gives exactly the same result as isIgnored per title. */
    @Test fun ignoredGroupsFilter_sameAsPerTitleCheck() {
        val fc = File("/workspace/mrtv2-data/livecats.json"); val fs = File("/workspace/mrtv2-data/livestreams.json")
        val items = ArrayList<Item>()
        if (fc.exists() && fs.exists()) {
            val ca = org.json.JSONArray(fc.readText())
            val cats = (0 until ca.length()).associate { ca.getJSONObject(it).let { o -> o.getString("category_id") to o.getString("category_name") } }
            val sa = org.json.JSONArray(fs.readText())
            for (i in 0 until sa.length()) { val o = sa.getJSONObject(i); items.add(Item("l$i", Kind.LIVE, o.optString("name"), null, "http://h/live/u/p/$i.ts", null, cats[o.optString("category_id")] ?: "")) }
        }
        items.add(Item("m1", Kind.MOVIE, "EN - Some Movie (2020)", null, "http://h/movie/u/p/1.mp4", null, "VOD - ACTION"))
        items.add(Item("s1", Kind.SERIES, "TR: Dizi", null, "http://h/series/u/p/1", null, "VOD | TURKISH"))
        val keySets = listOf(
            setOf(IgnoredGroups.bundleKey(Kind.LIVE, "NA")),
            setOf(IgnoredGroups.bundleKey(Kind.LIVE, "AR"), IgnoredGroups.groupKey(Kind.LIVE, "FOR ADULTS"), IgnoredGroups.bundleKey(Kind.SERIES, "SRS")),
            setOf(IgnoredGroups.countryKey("US"), IgnoredGroups.bundleKey(Kind.MOVIE, "EN")),
            setOf(IgnoredGroups.countryKey("INT"), IgnoredGroups.bundleKey(Kind.LIVE, ""))
        )
        try {
            for (ks in keySets) {
                IgnoredGroups.applyDraft(ctx, ks, IgnoredGroups.snapshot() - ks)
                assertEquals(ks, IgnoredGroups.snapshot())
                val fast = IgnoredGroups.filter(items).map { it.id }
                val slow = items.filter { !IgnoredGroups.isIgnored(it) }.map { it.id }
                assertEquals("keys $ks", slow, fast)
            }
        } finally { IgnoredGroups.clear(ctx) }
    }
}
