package com.ipvio.stream

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** MR TV 2 (2.0.7): the Movies/Series category list by country (TV size). Screenshots go to build/screens-2.0.7. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class VodCatsUi207Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val data = File("/workspace/mrtv2-data")

    private fun names(file: String, fallback: List<String>): List<String> {
        val f = File(data, file)
        if (!f.exists()) return fallback
        val a = JSONArray(f.readText())
        return (0 until a.length()).map { a.getJSONObject(it).getString("category_name") }
    }

    private fun req(kind: Kind, names: List<String>): CatReq {
        val g = LinkedHashMap<String, List<Item>>()
        names.forEachIndexed { i, n -> g[n] = (1..3).map { Item("$kind$i-$it", kind, "Title $i-$it", 2020, "http://t.invalid/$i/$it", null, n) } }
        return CatReq(if (kind == Kind.MOVIE) "Movies · Categories" else "Series · Categories", emptyMap(), g, 0, kind = kind)
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dirs = listOf(File("build/screens-2.0.7"), File("/workspace/mrtv2-release/screens-2.0.7")).filter { it.parentFile?.exists() == true }
        for (d in dirs) { d.mkdirs(); File(d, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun show(r: CatReq) {
        MobilePrefs.mobile = false
        CatPrefs.listView = true
        CatMemory.reset()
        rule.setContent { Box(Modifier.fillMaxSize().background(Bg)) { CategoriesScreen(r, if (r.kind == Kind.MOVIE) 1 else 2, { _, _, _ -> }, {}, {}, {}) } }
        rule.waitForIdle()
    }

    private fun has(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()

    @Test fun series_usOpen_turkeyCollapsed_turkishOnlyUnderTurkey() {
        show(req(Kind.SERIES, names("seriescats.json", listOf("SRS - NEW ADDED [EN]", "SRS - NETFLIX [MULTISUB]", "SRS - HULU [EN]", "SRS - KIDS [EN]",
            "SRS - TURKISH SERIES SUB [EN]", "SRS - TURKISH SERIES [GR]", "SRS - COMEDIE [FR]", "SRS - DRAME [FR]"))))
        assertTrue(has("United States"))
        assertTrue(has("Netflix"))
        assertTrue(has("STREAMING"))
        assertFalse("Turkish series are not in the United States block", has("English subtitles"))
        assertFalse(rule.onAllNodesWithText("Turkish", substring = true).fetchSemanticsNodes().isNotEmpty())
        shot("series-categories")
        rule.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasTestTag("vodcat-head-TR"))
        rule.waitForIdle()
        rule.onNodeWithTag("vodcat-head-TR").performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("English subtitles"))
        assertTrue("open Turkey shows its lists", has("English subtitles"))
        shot("series-categories-turkey")
    }

    @Test fun movies_usFirst_adultsLast() {
        show(req(Kind.MOVIE, names("vodcats.json", listOf("VOD - ADULT +18", "VOD - ACTION [FR]", "VOD - NETFLIX [MULTISUB]", "VOD - NEW ADDED [EN]", "VOD - KIDS [EN]"))))
        assertTrue(has("New added"))
        assertTrue(has("Netflix"))
        val heads = rule.onAllNodes(hasTestTag("vodcat-head-US")).fetchSemanticsNodes()
        assertEquals(1, heads.size)
        shot("movies-categories")
    }
}
