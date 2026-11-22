package com.ipvio.stream

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * MR TV 2 (2.0.8 fix): Settings › Hide content › Countries in Live TV › "International" off.
 * Bug: the Live TV category table only loaded with the Live TV tab or the Countries page, so when the playlist was filtered
 * at app start every channel counted as "International" – with International off, all Live TV channels were gone after a
 * restart (and stayed gone, the filtered list was never rebuilt). Also: the switch on every screen, with International as
 * the saved Live TV category, and with International as the only country left.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class CountryHide208Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val data = File("/workspace/mrtv2-data")
    private val table = File("src/main/assets/mrtv2-categories.json")

    private fun ch(id: String, name: String, group: String) = Item(id, Kind.LIVE, name, null, "http://t.invalid/$id.ts", null, group)

    /** The real panel export when it is there (names and categories only), else a small made-up list. */
    private fun liveItems(): List<Item> {
        val f = File(data, "livestreams.json"); val c = File(data, "livecats.json")
        if (!f.exists() || !c.exists()) return listOf("|NA| USA NEWS", "|NA| USA SPORTS", "4K UHD", "FORMULA 1 + MOTO GP", "WORLD CRICKET", "|AM| MEXICO", "SOMETHING UNKNOWN")
            .flatMapIndexed { g, n -> (1..4).map { ch("i$g-$it", "Channel $g-$it", n) } }
        val ca = JSONArray(c.readText())
        val cat = (0 until ca.length()).map { ca.getJSONObject(it) }.associate { it.getString("category_id") to it.getString("category_name").trim() }
        val sa = JSONArray(f.readText())
        return (0 until sa.length()).map { sa.getJSONObject(it) }.filter { !it.optString("name").startsWith("#") }.map { o ->
            ch("s" + o.optString("stream_id"), o.optString("name"), cat[o.optString("category_id")] ?: "")
        }
    }
    private fun items(): List<Item> = liveItems() +
        listOf("VOD - ACTION [EN]", "VOD - NETFLIX [MULTISUB]", "VOD - SOMETHING ELSE").flatMapIndexed { g, n -> (1..3).map { Item("m$g-$it", Kind.MOVIE, "Movie $g $it (2020)", null, "http://t.invalid/m$g$it.mp4", null, n) } } +
        listOf("SRS - KIDS [EN]", "SRS - OTHER STUFF").flatMapIndexed { g, n -> (1..3).map { Item("r$g-$it", Kind.SERIES, "Series $g $it", null, "http://t.invalid/r$g$it", null, n) } }

    private fun setPlaylist(items: List<Item>) {
        val m = PlaylistStore::class.java.getDeclaredMethod("setItems", List::class.java, List::class.java)
        m.isAccessible = true
        m.invoke(PlaylistStore, items, null)
    }
    /** As after a restart: no table loaded yet, nothing remembered. */
    private fun dropTable() {
        val f = LiveCats::class.java.getDeclaredField("model"); f.isAccessible = true; f.set(LiveCats, null)
        val m = LiveCats::class.java.getDeclaredField("memo"); m.isAccessible = true; (m.get(LiveCats) as java.util.Map<*, *>).clear()
    }
    private fun world(l: List<Item>) = l.count { it.kind == Kind.LIVE && LiveCats.info(it.group).country == "WORLD" }
    private fun liveCount(l: List<Item>) = l.count { it.kind == Kind.LIVE }
    private fun pass(ms: Long) { var t = 0L; while (t < ms) { Thread.sleep(50); rule.mainClock.advanceTimeBy(100); rule.waitForIdle(); t += 100 } }

    @Before fun setUp() {
        MobilePrefs.mobile = false
        // a fresh cached copy of the table, so LiveCats.init never goes to the network in a test
        File(ctx.filesDir, LiveCats.ASSET).writeText(table.readText())
        LiveCats.use(LiveCats.parse(table.readText()))
        IgnoredGroups.init(ctx); IgnoredGroups.clear(ctx)
        ctx.getSharedPreferences("ipvio_live", 0).edit().clear().commit()
        setPlaylist(items())
    }
    @After fun tearDown() { IgnoredGroups.clear(ctx); LiveCats.use(LiveCats.parse(table.readText())) }

    // ───── the bug: International off, then the app starts again ─────

    @Test fun restart_withInternationalOff_keepsAllOtherLiveChannels() {
        val all = PlaylistStore.unfilteredChannels()
        val intl = world(all)
        assertTrue("the playlist has International channels", intl > 0)
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey("WORLD"), true)
        dropTable()
        // app start: the playlist is rebuilt in the background after IgnoredGroups.init (PlaylistStore.rebuild)
        IgnoredGroups.init(ctx)
        setPlaylist(all)
        val shown = PlaylistStore.channels
        assertEquals("only International is hidden", liveCount(all) - intl, liveCount(shown))
        assertTrue(liveCount(shown) > 0)
        assertEquals(0, world(shown))
    }

    @Test fun restart_withAnotherCountryOff_stillHidesIt() {
        val all = PlaylistStore.unfilteredChannels()
        val mx = all.count { it.kind == Kind.LIVE && LiveCats.info(it.group).country == "MX" }
        assertTrue(mx > 0)
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey("MX"), true)
        dropTable()
        IgnoredGroups.init(ctx)
        setPlaylist(all)
        assertEquals(liveCount(all) - mx, liveCount(PlaylistStore.channels))
    }

    @Test fun filterBeforeTheTable_hidesNothing_thenRebuildsWhenItLoads() {
        val all = PlaylistStore.unfilteredChannels()
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey("WORLD"), true)
        dropTable()
        setPlaylist(all)
        // without the table no channel may count as International (that hid everything)
        assertEquals(liveCount(all), liveCount(PlaylistStore.channels))
        LiveCats.use(LiveCats.parse(table.readText()))
        assertEquals(liveCount(all) - world(all), liveCount(PlaylistStore.channels))
    }

    @Test fun noTable_answerIsNotRemembered() {
        val g = "|NA| USA NEWS"
        dropTable()
        assertEquals("WORLD", LiveCats.info(g).country)
        LiveCats.use(LiveCats.parse(table.readText()))
        assertEquals("US", LiveCats.info(g).country)
    }

    // ───── the switch itself, on every screen ─────

    private fun walk(prep: () -> Unit) {
        val tab = mutableIntStateOf(MenuLogic.SETTINGS)
        SettingsNav.openPage = 7
        rule.setContent {
            val states = remember { List(MenuLogic.COUNT) { LazyListState() } }
            HomeScreen(tab.intValue, { tab.intValue = it }, states, {}, {}, { _, _ -> }, {}, {}, {})
        }
        pass(1500)
        prep()
        pass(2000)
        for (t in listOf(3, 0, 1, 2, MenuLogic.SPORT, MenuLogic.NEWS, 3, MenuLogic.SETTINGS)) { rule.runOnIdle { tab.intValue = t }; pass(1500) }
    }
    private fun clickSwitch(name: String) {
        val n = rule.onAllNodesWithText(name).onFirst()
        n.performScrollTo(); rule.waitForIdle()
        n.performClick(); rule.waitForIdle()
    }

    @Test fun switchOff_inSettings_everyScreenStillOpens() {
        val all = PlaylistStore.unfilteredChannels()
        walk { clickSwitch("International") }
        assertTrue(IgnoredGroups.has(IgnoredGroups.countryKey("WORLD")))
        assertEquals(liveCount(all) - world(all), liveCount(PlaylistStore.channels))
    }

    @Test fun switchOff_whileInternationalIsTheSavedLiveCategory() {
        val g = PlaylistStore.unfilteredChannels().first { it.kind == Kind.LIVE && LiveCats.info(it.group).country == "WORLD" }.group
        LiveMemory.setSel(ctx, g)
        walk { clickSwitch("International") }
        assertEquals(0, world(PlaylistStore.channels))
    }

    @Test fun internationalTheOnlyCountryLeft_thenOff() {
        val ids = CountryHide.countries(PlaylistStore.unfilteredChannels()).map { it.first.id }.filter { it != "WORLD" }
        walk {
            IgnoredGroups.setMany(ctx, ids.map { IgnoredGroups.countryKey(it) }, true)
            pass(1500)
            clickSwitch("International")
        }
        // Adult live stays: Hide adult / PIN is the switch, not the country list (2.0.12).
        val liveLeft = PlaylistStore.channels.filter { it.kind == Kind.LIVE }
        assertTrue("non-adult Live TV is gone", liveLeft.all { AdultContent.isAdult(it) })
        assertTrue(PlaylistStore.channels.isNotEmpty())    // movies, series, and any adult live stay
    }
}
