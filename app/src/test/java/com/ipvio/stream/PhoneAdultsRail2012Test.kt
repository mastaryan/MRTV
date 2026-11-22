package com.ipvio.stream

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
 * The real phone path is App → AppContent → HomeScreen (Sidebar + LiveTab when Live TV is selected).
 * Earlier tests only mounted Sidebar and LiveTab on a tall portrait window with Hide off and a PIN
 * already set, so they missed both: Adults disappearing when Hide is on / no PIN, and the 18+ item
 * being pushed off a short Fold cover in landscape.
 *
 * Cover and inner landscape sizes are the Galaxy Z Fold 7's approximate dp sizes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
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

    private fun pass(ms: Long) {
        var t = 0L
        while (t < ms) {
            Thread.sleep(50)
            rule.mainClock.advanceTimeBy(100)
            rule.waitForIdle()
            t += 100
        }
    }

    private fun initStores() {
        MobilePrefs.mobile = true
        LiveCats.resetForTest()
        if (table.exists()) LiveCats.use(LiveCats.parse(table.readText()))
        File(ctx.filesDir, LiveCats.ASSET).writeText(table.readText())
        General.init(ctx)
        AppSettings.init(ctx)
        SidebarPrefs.init(ctx)
        Library.init(ctx)
        History.init(ctx)
        ChannelLists.init(ctx)
        DeadLinks.init(ctx)
        HiddenCats.resetForTest(); HiddenCats.init(ctx)
        IgnoredGroups.init(ctx); IgnoredGroups.clear(ctx)
        Parental.init(ctx)
        LiveMemory.setSel(ctx, "ALL")
        setPlaylist(playlist())
    }

    @Before fun setUp() { initStores() }

    @After fun tearDown() {
        MobilePrefs.mobile = false
        PlaylistStore.clearForTest()
        PlaylistStore.lists.clear()
        IgnoredGroups.clear(ctx)
        HiddenCats.resetForTest()
        Parental.clearPin(ctx)
        Parental.setHide(ctx, false)
        AppSettings.menuHidden.remove(MenuLogic.ADULTS)
        AdultGate.clear()
        LiveCats.resetForTest()
        if (table.exists()) LiveCats.use(LiveCats.parse(table.readText()))
    }

    @Test fun railIds_putsAdultsUnderFavorites_evenIfMenuHiddenIt() {
        val hidden = listOf(MenuLogic.SEARCH, MenuLogic.EPG, MenuLogic.ADULTS)
        val ids = MenuLogic.railIds(MenuLogic.DEFAULT_ORDER, hidden)
        assertTrue(MenuLogic.ADULTS in ids)
        assertEquals("18+ sits under Favorites (heart)", MenuLogic.FAVS, ids[ids.indexOf(MenuLogic.ADULTS) - 1])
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

    @Test fun leftoverPrefs_hideOnNoPin_stillShowsRowAndRail() {
        leftoverPrefs(hide = true, pin = false)
        assertTrue(Parental.hideAdult)
        assertFalse(Parental.pinSet)
        assertEquals(0, AdultsLogic.adultLive(PlaylistStore.channels).size)
        assertTrue(AdultsLogic.showLiveRow(AdultsLogic.hasAdultLive(PlaylistStore.unfilteredChannels())))
        assertTrue(MenuLogic.ADULTS in MenuLogic.railIds(AppSettings.menuOrder.toList(), AppSettings.menuHidden.toList()))
        assertEquals(187, AdultsLogic.adultLiveForNav(PlaylistStore.channels, PlaylistStore.unfilteredChannels()).size)
    }

    private fun clickPin(digits: String) {
        for (d in digits) {
            rule.onNode(hasTextExactly(d.toString())).performClick()
            rule.waitForIdle()
        }
    }

    private fun leftoverPrefs(hide: Boolean, pin: Boolean) {
        Parental.clearPin(ctx)
        Parental.setHide(ctx, hide)
        if (pin) Parental.setPin(ctx, "1234")
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey("WORLD"), true)
        IgnoredGroups.set(ctx, IgnoredGroups.countryKey("XX"), true)
        HiddenCats.hide(ctx, adultGroup)
        if (MenuLogic.ADULTS !in AppSettings.menuHidden) AppSettings.menuHidden.add(MenuLogic.ADULTS)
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

    @Composable
    private fun PhoneFrame(content: @Composable () -> Unit) {
        val cfg = LocalConfiguration.current
        val base = LocalDensity.current
        val f = ThemeMath.uiFactor(Look.uiScale, cfg.screenWidthDp, cfg.screenHeightDp)
        val tf = General.textFactor()
        CompositionLocalProvider(LocalDensity provides Density(base.density * f, base.fontScale * tf)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val dk = maxWidth.value / Design.WIDTH
                if (Design.k != dk) Design.k = dk
                content()
            }
        }
    }

    private fun showHome(startTab: Int = MenuLogic.LIVE, hostGate: Boolean = true) {
        val tab = mutableIntStateOf(startTab)
        rule.setContent {
            PhoneFrame {
                Box(Modifier.fillMaxSize().testTag("phone-home")) {
                    val states = remember { List(MenuLogic.COUNT) { LazyListState() } }
                    HomeScreen(
                        tab.intValue, { id -> AdultGate.request { tab.intValue = id; Unit } }, states,
                        {}, {}, { _, _ -> }, {}, {}, {}
                    )
                    if (hostGate && AdultGate.pending != null) {
                        AdultEnableGate(
                            onEnabled = { val go = AdultGate.pending; AdultGate.clear(); go?.invoke() },
                            onCancel = { AdultGate.clear() }
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        pass(2000)
    }

    private fun assertRailAndAdultsRow() {
        rule.onNodeWithTag("nav-adults").assertExists()
        rule.onNodeWithTag("nav-adults").assertIsDisplayed()

        rule.onNodeWithTag("live-cats").assertExists()
        rule.onNodeWithTag("live-cats").performScrollToNode(hasTestTag("live-cat-adults"))
        rule.waitForIdle()
        rule.onNodeWithTag("live-cat-adults").assertExists()
        rule.onNodeWithTag("live-cat-adults").assertIsDisplayed()
        val texts = textsOf(rule.onNodeWithTag("live-cat-adults").fetchSemanticsNode())
        assertTrue("Adults row texts $texts should include the 187 count", texts.any { it.contains("187") })
        assertTrue(
            "Adults row texts $texts should name Adults",
            texts.any { it.contains("Adult", ignoreCase = true) || it.contains("Erwachsene", ignoreCase = true) }
        )
    }

    @Test
    @Config(qualifiers = "w984dp-h421dp-land-410dpi")
    fun foldCoverLand_homeScreen_shows18PlusAndAdultsRow_freshInstall() {
        leftoverPrefs(hide = true, pin = false)
        assertEquals(187, AdultsLogic.adultLive(PlaylistStore.unfilteredChannels()).size)
        showHome()
        assertRailAndAdultsRow()
    }

    @Test
    @Config(qualifiers = "w950dp-h856dp-land-374dpi")
    fun foldInnerLand_homeScreen_shows18PlusAndAdultsRow_freshInstall() {
        leftoverPrefs(hide = true, pin = false)
        showHome()
        assertRailAndAdultsRow()
    }

    @Test
    @Config(qualifiers = "w984dp-h421dp-land-410dpi")
    fun foldCoverLand_upgradePrefs_hideOffWithPin_stillShowsBoth() {
        leftoverPrefs(hide = false, pin = true)
        showHome()
        assertRailAndAdultsRow()
    }

    @Test
    @Config(qualifiers = "w950dp-h856dp-land-374dpi")
    fun foldInnerLand_upgradePrefs_hideOffWithPin_stillShowsBoth() {
        leftoverPrefs(hide = false, pin = true)
        showHome()
        assertRailAndAdultsRow()
    }

    @Test
    @Config(qualifiers = "w984dp-h421dp-land-410dpi")
    fun foldCoverLand_tap18PlusWhileOff_asksToSetPin_thenOpensAdults() {
        leftoverPrefs(hide = true, pin = false)
        showHome()
        rule.onNodeWithTag("nav-adults").assertIsDisplayed()
        rule.onNodeWithTag("nav-adults").performClick()
        rule.waitForIdle()
        pass(500)
        rule.onNodeWithText(Lang.tr("Neue PIN festlegen")).assertExists()
        // confirm path: enter 1 2 3 4 twice
        clickPin("1234")
        pass(300)
        rule.onNodeWithText(Lang.tr("PIN bestätigen")).assertExists()
        clickPin("1234")
        pass(800)
        assertFalse("a correct new PIN turns adults on", Parental.hideAdult)
        assertTrue(Parental.pinSet)
        assertTrue(AdultsLogic.adultLive(PlaylistStore.channels).isNotEmpty())
        rule.onNodeWithTag("adult-unlock-warn").assertExists()
        rule.onNodeWithText(Lang.tr("Inhalte für Erwachsene ausblenden"), substring = true).assertExists()
        rule.onNodeWithTag("adult-unlock-warn-ok").assertExists()
    }

    @Test fun clearPin_wipesStoredHash_andSetupFlowIsUsed() {
        leftoverPrefs(hide = true, pin = true)
        assertTrue(Parental.pinSet)
        val p = ctx.getSharedPreferences("ipvio_general", 0)
        assertFalse(p.getString("parental_hash", null).isNullOrEmpty())
        Parental.clearPin(ctx)
        assertFalse(Parental.pinSet)
        assertTrue(p.getString("parental_hash", null).isNullOrEmpty())
        assertTrue(p.getString("parental_salt", null).isNullOrEmpty())
        Parental.init(ctx)
        assertFalse("PIN must stay gone after a restart/init", Parental.pinSet)
        assertTrue("18+ then walks through setting a PIN up", AdultsLogic.needsUnlock(Parental.hideAdult) && !Parental.pinSet)
    }

    @Test
    @Config(qualifiers = "w950dp-h856dp-land-374dpi")
    fun foldInnerLand_tapAdultsRowWhileLocked_asksForPin() {
        leftoverPrefs(hide = true, pin = true)
        showHome()
        rule.onNodeWithTag("live-cats").performScrollToNode(hasTestTag("live-cat-adults"))
        rule.waitForIdle()
        rule.onNodeWithTag("live-cat-adults").performClick()
        rule.waitForIdle()
        pass(500)
        rule.onNodeWithText(Lang.tr("PIN eingeben")).assertExists()
        clickPin("1234")
        pass(800)
        assertFalse(Parental.hideAdult)
    }

    @Test fun parentalInit_newInstallHides_existingWithoutPinAlsoHides() {
        ctx.getSharedPreferences(Profiles.scopedName("ipvio_general", Profiles.active), 0)
            .edit().remove("parental_hide").remove("parental_hash").remove("parental_salt").commit()
        PlaylistStore.lists.clear()
        ctx.getSharedPreferences("ipvio", 0).edit().remove("lists").remove("lists_enc").remove("url").commit()
        Parental.init(ctx)
        assertTrue("new install: hidden", Parental.hideAdult)

        ctx.getSharedPreferences("ipvio_general", 0).edit().remove("parental_hide").putBoolean("parental_hide", false).commit()
        // an existing install already has a saved (dummy) playlist, but no PIN
        PlaylistStore.lists.clear()
        PlaylistStore.lists.add(PL("test", "http://example.invalid/playlist"))
        Parental.init(ctx)
        assertTrue("existing install without a PIN is made safe (hidden)", Parental.hideAdult)
        assertFalse(Parental.pinSet)
    }
}
