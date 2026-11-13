package com.ipvio.stream

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.test.core.app.ApplicationProvider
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
 * MR TV 2 (2.0.7): hiding single Live TV channels. Hold OK / Menu → "Hide channel" → "Hide this channel?" with No focused;
 * a hidden channel leaves All channels, the guide and search, stays dimmed in its category (where it can be unhidden),
 * and is listed in Settings with Unhide / Unhide all. Stored per device.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class HiddenChannels207Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun ch(id: Int, name: String, group: String) = Item("h$id", Kind.LIVE, name, null, "http://test.invalid/ch$id.m3u8", null, group, tvgId = "c$id")
    private val sports = listOf("US: ESPN", "US: ESPN 2", "US: FS1").mapIndexed { i, n -> ch(100 + i, n, "USA General Sports") }
    private val news = listOf("US: CNN", "US: FOX News", "US: MSNBC").mapIndexed { i, n -> ch(200 + i, n, "USA News") }
    private val live = sports + news
    private val groups = linkedMapOf("USA General Sports" to sports, "USA News" to news)
    private var inputMode: androidx.compose.ui.input.InputModeManager? = null

    @Before fun setUp() {
        MobilePrefs.mobile = false
        ctx.getSharedPreferences("mrtv_hidden_channels", 0).edit().clear().commit()
        HiddenChannels.resetForTest(); HiddenChannels.init(ctx)
        Library.favs.clear(); Library.init(ctx)
    }

    private fun texts(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
        (if (n.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text)) n.config[androidx.compose.ui.semantics.SemanticsProperties.Text] else emptyList()).map { it.text }
    private fun row(name: String) = rule.onAllNodes(SemanticsMatcher("row '$name'") {
        texts(it).firstOrNull() == name && it.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    }).onFirst()
    private fun chanCount(name: String) = rule.onAllNodes(SemanticsMatcher("channel '$name'") { val t = texts(it); t.size >= 3 && name in t && it.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick) }).fetchSemanticsNodes().size
    private fun chan(name: String) = rule.onAllNodes(SemanticsMatcher("channel '$name'") { val t = texts(it); t.size >= 3 && name in t && it.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick) }).onFirst()

    private fun shot(name: String) {
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/screens-2.0.7").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ───── logic ─────

    @Test fun visible_dropsOnlyHidden_andPersistsPerDevice() {
        assertSame(live, HiddenChannels.visible(live))           // nothing hidden: the same list, no copy
        HiddenChannels.hide(ctx, listOf(news[0]))
        assertEquals(live.size - 1, HiddenChannels.visible(live).size)
        assertFalse(HiddenChannels.visible(live).any { it.id == "h200" })
        // "restart": read back from the device storage
        HiddenChannels.resetForTest(); HiddenChannels.init(ctx)
        assertTrue(HiddenChannels.isHidden("h200"))
        assertEquals("US: CNN", HiddenChannels.entries().single().title)
        assertEquals("USA News", HiddenChannels.entries().single().group)
        // not tied to a profile: stored in the device preferences
        assertTrue(ctx.getSharedPreferences("mrtv_hidden_channels", 0).getString("ch", "")!!.contains("h200"))
        HiddenChannels.unhide(ctx, listOf("h200"))
        assertTrue(HiddenChannels.isEmpty)
        HiddenChannels.resetForTest(); HiddenChannels.init(ctx)
        assertTrue(HiddenChannels.isEmpty)
    }

    @Test fun bundledRow_hidesAllVariants_unhideAll() {
        HiddenChannels.hide(ctx, listOf(sports[0], sports[1]))
        HiddenChannels.hide(ctx, listOf(sports[0]))               // twice: no duplicate
        assertEquals(2, HiddenChannels.size)
        HiddenChannels.unhideAll(ctx)
        assertTrue(HiddenChannels.isEmpty)
    }

    @Test fun decode_toleratesBrokenData() {
        assertTrue(HiddenChannels.decode("not json").isEmpty())
        assertTrue(HiddenChannels.decode(null).isEmpty())
        val e = HiddenChannels.decode(HiddenChannels.encode(listOf(HiddenChannels.Entry("a|1", "Name \"x\"", "G"))))
        assertEquals("Name \"x\"", e["a|1"]!!.title)
    }

    @Test fun guide_allChannelsWithoutHidden_categoryKeepsIt() {
        HiddenChannels.hide(ctx, listOf(news[1]))
        val cats = guideCategories(HiddenChannels.visible(live), live)   // opened from "All channels"
        val all = cats.first { it.name == "Alle Sender" }
        assertFalse(all.items.any { it.id == "h201" })
        assertTrue(cats.first { it.name == "USA News" }.items.any { it.id == "h201" })
        // the "current list" entry does not appear only because one channel is hidden
        assertNull(cats.firstOrNull { it.name == "Aktuelle Liste" })
    }

    // ───── Live TV (remote) ─────

    private fun show() {
        LiveMemory.setSel(ctx, "ALL")
        rule.setContent {
            inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
            LiveTab(live, groups, emptyList(), onOpen = {})
        }
        rule.waitForIdle()
        rule.runOnIdle { inputMode!!.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
    }

    /** Like the remote: category row focused, Right into the channels, Down to [name], then the Menu key. */
    private fun menuOn(cat: String, name: String) {
        rule.onNodeWithTag("live-cats").performScrollToNode(hasText(cat)); rule.waitForIdle()
        row(cat).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        var n = 0
        while (rule.onAllNodes(isFocused() and hasText(name)).fetchSemanticsNodes().isEmpty() && n++ < 6) {
            rule.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
            rule.waitForIdle()
        }
        chan(name).assertIsFocused()
        rule.onNode(isFocused()).performKeyInput { pressKey(Key.Menu) }
        rule.waitForIdle()
    }

    private var CAT = "All channels"

    @OptIn(ExperimentalTestApi::class)
    @Test fun hideFromAll_noIsFocused_yesHides_categoryShowsDimmed_unhideThere() {
        show()
        assertEquals(1, chanCount("US: ESPN 2"))
        menuOn(CAT, "US: ESPN 2")
        rule.onNodeWithText("Hide channel").performClick()
        rule.waitForIdle(); rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        rule.onNodeWithText("Hide this channel?").assertExists()
        // (the focus on "No" is checked in noIsFocused_okSaysNo: Robolectric gives a dialog window no focus)
        rule.onNodeWithTag("hide-no").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Hide this channel?").assertCountEquals(0)
        assertFalse(HiddenChannels.isHidden("h101"))
        assertEquals(1, chanCount("US: ESPN 2"))
        // again, "Yes"
        menuOn(CAT, "US: ESPN 2")
        rule.onNodeWithText("Hide channel").performClick()
        rule.waitForIdle(); rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        rule.onNodeWithTag("hide-yes").performClick()
        rule.waitForIdle(); rule.mainClock.advanceTimeBy(1200); rule.waitForIdle()
        assertTrue(HiddenChannels.isHidden("h101"))
        assertEquals("gone from All channels", 0, chanCount("US: ESPN 2"))
        // the focus did not get lost: it is on a neighbouring channel
        assertTrue(rule.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty())
        assertEquals(1, chanCount("US: FS1"))
        // its own category: still there, dimmed, with the mark
        rule.onNodeWithTag("live-cats").performScrollToNode(hasText("General Sports")); rule.waitForIdle()
        row("General Sports").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals(1, chanCount("US: ESPN 2"))
        rule.onAllNodesWithTag("hidden-channel").assertCountEquals(1)
        rule.onNodeWithText("Hidden").assertExists()
        shot("hidden-channel-in-category")
        // long OK there offers Unhide (no question)
        CAT = "General Sports"
        menuOn(CAT, "US: ESPN 2")
        rule.onAllNodesWithText("Hide channel").assertCountEquals(0)
        rule.onNodeWithText("Unhide channel").performClick()
        rule.waitForIdle()
        assertFalse(HiddenChannels.isHidden("h101"))
        rule.onAllNodesWithTag("hidden-channel").assertCountEquals(0)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun noIsFocused_okSaysNo() {
        var no = 0; var yes = 0
        rule.setContent {
            inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(Bg)) { HideChannelCard("US: ESPN 2", { no++ }, { yes++ }) }
        }
        rule.runOnIdle { inputMode!!.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
        rule.waitForIdle(); rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        rule.onNodeWithTag("hide-no").assertIsFocused()             // a stray OK never hides
        shot("hide-channel-dialog")
        rule.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertEquals(1, no); assertEquals(0, yes)
        // Left reaches "Yes" on purpose
        rule.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionLeft) }
        rule.waitForIdle()
        rule.onNodeWithTag("hide-yes").assertIsFocused()
        rule.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertEquals(1, yes)
    }

    @Test fun liveSearch_doesNotFindHidden() {
        HiddenChannels.hide(ctx, listOf(news[2]))
        val found = ChannelSearch.filter(HiddenChannels.visible(live), "msnbc")
        assertTrue(found.isEmpty())
        assertEquals(1, ChannelSearch.filter(live, "msnbc").size)
    }

    // ───── Settings ─────

    @Test fun settings_listsHidden_unhideOne_thenAll() {
        HiddenChannels.hide(ctx, listOf(news[0])); HiddenChannels.hide(ctx, listOf(sports[2]))
        SettingsNav.openPage = 7
        rule.setContent { SettingsHub({}, {}) }
        rule.waitForIdle(); rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        runCatching { rule.onAllNodesWithText("Hidden channels").onFirst().performScrollTo(); rule.waitForIdle() }
        shot("settings-hidden-channels")
        rule.onAllNodesWithTag("hidden-ch-row").assertCountEquals(2)
        rule.onAllNodesWithTag("unhide-ch")[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitForIdle()
        assertFalse(HiddenChannels.isHidden("h200"))
        assertTrue(HiddenChannels.isHidden("h102"))
        rule.onAllNodesWithTag("hidden-ch-row").assertCountEquals(1)
        rule.onNodeWithTag("unhide-all").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue(HiddenChannels.isEmpty)
        rule.onAllNodesWithTag("hidden-ch-row").assertCountEquals(0)
    }
}
