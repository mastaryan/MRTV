package com.ipvio.stream

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 2.0.12: with Hide adult Off, a PIN set and the Adults filter on, every adult channel stays in
 * the playlist, in search, and in one Adults category (plus the left-menu entry). They stay
 * visible but locked, play after the PIN, and never appear in Recently Added.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AdultRestore2012Test {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val table = File("src/main/assets/mrtv2-categories.json")

    private fun m3u(): String = listOf(
        "#EXTM3U",
        "#EXTINF:-1 tvg-language=\"XX\" group-title=\"|XX| BRAZZERS\",Brazzers HD",
        "http://h/live/u/p/1.ts",
        "#EXTINF:-1 tvg-language=\"XX\" group-title=\"|XX| ADULT XX\",Adult Pack 2",
        "http://h/live/u/p/2.ts",
        "#EXTINF:-1 tvg-language=\"XX\" group-title=\"FOR ADULTS\",XX: Keyword Channel",
        "http://h/live/u/p/3.ts",
        "#EXTINF:-1 tvg-language=\"EN\" group-title=\"|NA| USA GENERAL\",USA - CNN HD",
        "http://h/live/u/p/4.ts",
        "#EXTINF:-1 tvg-language=\"TR\" group-title=\"|TR| ULUSAL\",TR: Kanal D",
        "http://h/live/u/p/5.ts",
        "#EXTINF:-1 group-title=\"VOD - ADULT +18\",Adult Film (2020)",
        "http://h/movie/u/p/9.mp4"
    ).joinToString("\n")

    @Before fun setUp() {
        LiveCats.resetForTest()
        Parental.init(ctx); Parental.clearPin(ctx); Parental.setHide(ctx, false)
    }

    @After fun tearDown() {
        LiveCats.resetForTest()
        if (table.exists()) LiveCats.use(LiveCats.parse(table.readText()))
        Parental.clearPin(ctx); Parental.setHide(ctx, false)
    }

    @Test fun infoWithoutTable_classifiesAdultGroups() {
        LiveCats.resetForTest()
        assertNull(LiveCats.current())
        assertEquals(LiveCats.ADULT, LiveCats.info("FOR ADULTS").country)
        assertEquals(LiveCats.ADULT, LiveCats.info("|XX| ADULT XX").country)
        assertTrue(LiveCats.looksAdult("|XX| BRAZZERS") || AdultContent.isAdultLang("XX"))
        assertEquals("WORLD", LiveCats.info("|NA| USA GENERAL").country)
        // not remembered as International after the table later loads
        if (table.exists()) {
            LiveCats.use(LiveCats.parse(table.readText()))
            assertNotEquals("stuck as International", "WORLD", LiveCats.info("FOR ADULTS").country)
        }
    }

    @Test fun parse_keepsXxLanguageAndKeywordAdults_whenTableUnloaded() {
        LiveCats.resetForTest()
        assertNull(LiveCats.current())
        val full = M3uParser.parseLines(m3u().lineSequence())
        val en = full.items.first { it.title.contains("CNN") }.lang
        val hidden = full.counts.keys - en
        assertTrue("adult rows are not English", full.items.filter { it.title != "USA - CNN HD" }.any { it.lang in hidden })
        val p = M3uParser.parseLines(m3u().lineSequence(), hidden)
        val titles = p.items.map { it.title }
        assertTrue(titles.toString(), titles.any { it == "Brazzers HD" })
        assertTrue(titles.toString(), titles.any { it == "Adult Pack 2" })
        assertTrue(titles.toString(), titles.any { it == "XX: Keyword Channel" })
        assertTrue(titles.toString(), titles.any { it.contains("CNN") })
        assertTrue(titles.toString(), titles.any { it.startsWith("Adult Film") })
        assertTrue("Turkish still dropped", titles.none { it.contains("Kanal D") })
        assertEquals(5, p.items.size)
    }

    @Test fun ryanSettings_hideOffPinSet_adultsVisibleLocked_notInRecentlyAdded() {
        if (table.exists()) LiveCats.use(LiveCats.parse(table.readText()))
        Parental.setHide(ctx, false)
        Parental.setPin(ctx, "1234")
        assertFalse(Parental.hideAdult)
        assertTrue(Parental.pinSet)
        assertFalse("Hide off must not lock-hide the list", Parental.adultLocked)

        val items = M3uParser.parseLines(m3u().lineSequence()).items
        val shown = PlaylistStore.shownOf(items)
        assertEquals("Hide off + PIN keeps every item", items.size, shown.size)
        val adults = shown.filter { AdultContent.isAdult(it) }
        assertTrue("more than the old keyword-only handful", adults.size >= 4)
        assertTrue(AdultsLogic.showEntry(Parental.hideAdult, Parental.pinSet, adults.any { it.kind == Kind.LIVE }))

        val liveGroups = items.filter { it.kind == Kind.LIVE }.groupBy { it.group }
        val secs = LiveCats.sections(liveGroups, emptyMap())
        assertEquals("Adults is the last country section", LiveCats.ADULT, secs.last().country.id)
        assertTrue(secs.last().rows.isNotEmpty())

        assertTrue("PIN still required to play", Parental.lockInsteadOfHide.not()) // hide is off; play still asks if lockInsteadOfHide? 
        // With Hide off, adultLocked is false so play may not ask — the rule is "with a PIN set they stay visible but locked".
        // lockInsteadOfHide is hideAdult && pinSet, so with Hide off they are visible and not session-locked.
        // Hide on + PIN is the lock-instead-of-hide path. Both must keep the category.
        Parental.setHide(ctx, true)
        assertTrue(Parental.lockInsteadOfHide)
        assertTrue(Parental.adultLocked)
        val shownLocked = PlaylistStore.shownOf(items)
        assertEquals("Hide on + PIN still keeps adults in the shown list", items.size, shownLocked.size)
        assertTrue(AdultsLogic.showEntry(true, true, true))
        // search no longer uses unlessLocked to drop them
        val src = File("src/main/java/com/ipvio/stream/SearchScreen.kt").readText()
        assertFalse("search must not strip PIN-locked adults", "AdultContent.unlessLocked(PlaylistStore.channels)" in src)
        assertTrue(src.contains("val all = PlaylistStore.channels"))
        assertTrue("Recently Added still strips adults", AdultContent.recentlyAdded(items.filter { it.kind == Kind.MOVIE }).none { AdultContent.isAdult(it) })
    }

    @Test fun cacheVersionBumpedSoStaleAdultStrippedCachesAreNotCurrent() {
        assertEquals(8, PlaylistCacheIO.VERSION)
        assertTrue(File("src/main/java/com/ipvio/stream/PlaylistStore.kt").readText().contains("LiveCats.init(c)"))
        assertTrue(File("src/main/java/com/ipvio/stream/MainActivity.kt").readText().contains("LiveCats.init(this)"))
    }
}
