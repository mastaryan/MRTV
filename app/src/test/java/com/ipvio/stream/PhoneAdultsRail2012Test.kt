package com.ipvio.stream

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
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
 * Ryan's Z Fold 7 inner-screen report on db0c7e3: the phone rail (same Sidebar composable
 * used when MobilePrefs.mobile is on) had no 18+ item, and the phone Live TV category list
 * (LiveTab, narrow or side-by-side) had no Adults row. This renders those actual composables
 * in phone mode with Hide=No, a PIN, and leftover prefs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w750dp-h832dp-port-420dpi")
class PhoneAdultsRail2012Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val table = File("src/main/assets/mrtv2-categories.json")
    private val adultGroup = "|XX| ADULTS"

    private fun ch(id: String, title: String, group: String) =
        Item(id, Kind.LIVE, title, null, "http://t.invalid/$id.ts", null, group)

    private fun playlist(): List<Item> {
        val out = ArrayList<Item>(220)
        repeat(13) { i -> out.add(ch("xxx$i", "XX: ALBA XXX ${i + 1}", adultGroup)) }
        for (i in 1..174) out.add(ch("ad$i", "XX: Adult Channel $i", adultGroup))
        val us = listOf("|NA| USA GENERAL", "|NA| USA ABC", "|NA| USA WNBA")
        us.forEachIndexed { g, group ->
            repeat(3) { i -> out.add(ch("us$g-$i", "${group.substringAfterLast(' ')} $i", group)) }
        }
        return out
    }

    private fun setPlaylist(items: List<Item>) {
        val m = PlaylistStore::class.java.getDeclaredMethod("setItems", List::class.java, List::class.java)
        m.isAccessible = true
        m.invoke(PlaylistStore, items, null)
    }

    @Before fun setUp() {
        MobilePrefs.mobile = true
        LiveCats.resetForTest()
        if (table.exists()) LiveCats.use(LiveCats.parse(table.readText()))
        Parental.init(ctx); Parental.clearPin(ctx); Parental.setHide(ctx, false)
        Parental.setPin(ctx, "1234")
        IgnoredGroups.init(ctx); IgnoredGroups.clear(ctx)
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey("WORLD"), true)
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey("XX"), true)
        HiddenCats.resetForTest(); HiddenCats.init(ctx)
        HiddenCats.hide(ctx, adultGroup)
        AppSettings.init(ctx)
        if (MenuLogic.ADULTS !in AppSettings.menuHidden) AppSettings.menuHidden.add(MenuLogic.ADULTS)
        Library.init(ctx)
        LiveMemory.setSel(ctx, "ALL")
        setPlaylist(playlist())
    }

    @After fun tearDown() {
        MobilePrefs.mobile = false
        PlaylistStore.clearForTest()
        IgnoredGroups.clear(ctx)
        HiddenCats.resetForTest()
        Parental.clearPin(ctx); Parental.setHide(ctx, false)
        AppSettings.menuHidden.remove(MenuLogic.ADULTS)
        LiveCats.resetForTest()
        if (table.exists()) LiveCats.use(LiveCats.parse(table.readText()))
    }

    @Test fun railIds_putsAdultsUnderLiveTv_evenIfMenuHiddenIt() {
        val hidden = listOf(MenuLogic.SEARCH, MenuLogic.EPG, MenuLogic.ADULTS)
        val ids = MenuLogic.railIds(MenuLogic.DEFAULT_ORDER, hidden, showAdults = true)
        assertTrue(MenuLogic.ADULTS in ids)
        assertEquals("18+ sits under Live TV", MenuLogic.LIVE, ids[ids.indexOf(MenuLogic.ADULTS) - 1])
        assertTrue(MenuLogic.ADULTS !in MenuLogic.railIds(MenuLogic.DEFAULT_ORDER, hidden, showAdults = false))
    }

    @Test fun categoryKeys_endsWithTopLevelAdults() {
        val keys = LiveNavKeys.categoryKeys(
            showPlaylistPicker = false, localsOn = false, savedMarketKeys = emptyList(),
            hasRecordings = false, listKeys = emptyList(), favCats = emptyList(),
            sectionKeys = listOf("|NA| USA GENERAL", "|NA| USA WNBA", adultGroup, "H:ADULT"),
            showAdults = true, showHidden = false
        )
        assertEquals(AdultsLogic.KEY, keys.last())
        assertEquals(1, keys.count { it == AdultsLogic.KEY })
        assertTrue(keys.none { it != AdultsLogic.KEY && AdultsLogic.isAdultSectionKey(it) })
        assertTrue("WNBA" in keys.last { it.contains("WNBA", ignoreCase = true) })
    }


    private fun textsOf(n: androidx.compose.ui.semantics.SemanticsNode): List<String> {
        val out = ArrayList<String>()
        fun walk(node: androidx.compose.ui.semantics.SemanticsNode) {
            val cfg = node.config
            if (cfg.contains(androidx.compose.ui.semantics.SemanticsProperties.Text))
                out.addAll(cfg[androidx.compose.ui.semantics.SemanticsProperties.Text].map { it.text })
            node.children.forEach(::walk)
        }
        walk(n)
        return out
    }

    private fun showPhone() {
        val items = PlaylistStore.channels
        val groups = items.filter { it.kind == Kind.LIVE }.groupBy { it.group }
        val sideFocus = FocusRequester()
        rule.setContent {
            val cfg = LocalConfiguration.current
            val base = LocalDensity.current
            val f = ThemeMath.uiFactor(Look.uiScale, cfg.screenWidthDp, cfg.screenHeightDp)
            CompositionLocalProvider(LocalDensity provides Density(base.density * f, base.fontScale)) {
                androidx.compose.foundation.layout.Row(Modifier) {
                    Sidebar(MenuLogic.LIVE, {}, Modifier, sideFocus) {}
                    LiveTab(items, groups, emptyList(), onOpen = {})
                }
            }
        }
        rule.waitForIdle()
    }

    @Test fun phoneRail_shows18PlusUnderLiveTv_andLiveListShowsAdultsRow() {
        assertFalse(Parental.hideAdult)
        assertTrue(Parental.pinSet)
        assertEquals(187, AdultsLogic.adultLive(PlaylistStore.channels).size)
        showPhone()

        rule.onNodeWithTag("nav-adults").assertExists()
        rule.onNodeWithTag("nav-adults").assertIsDisplayed()

        rule.onNodeWithTag("live-cats").performScrollToNode(hasTestTag("live-cat-adults"))
        rule.waitForIdle()
        rule.onNodeWithTag("live-cat-adults").assertExists()
        rule.onNodeWithTag("live-cat-adults").assertIsDisplayed()
        val texts = textsOf(rule.onNodeWithTag("live-cat-adults").fetchSemanticsNode())
        assertTrue("Adults row texts $texts should include the 187 count", texts.any { it.contains("187") })
        assertTrue("Adults row texts $texts should name Adults", texts.any { it.contains("Adult", ignoreCase = true) || it.contains("Erwachsene", ignoreCase = true) })
    }
}
