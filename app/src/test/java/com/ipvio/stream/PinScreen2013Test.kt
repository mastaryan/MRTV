package com.ipvio.stream

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 2.0.13 full-screen Enter PIN: side menu stays visible, pad is inset from the edges,
 * logo shows on a wide TV / phone landscape and collapses on a short/narrow window.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class PinScreen2013Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() {
        General.init(ctx)
        AppSettings.init(ctx)
        SidebarPrefs.init(ctx)
        Parental.init(ctx)
        Parental.setPin(ctx, "1234")
        Parental.setHide(ctx, true)
    }

    @After fun tearDown() {
        Parental.clearPin(ctx)
        Parental.setHide(ctx, false)
        AdultGate.clear()
    }

    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        val cfg = LocalConfiguration.current
        val base = LocalDensity.current
        val f = ThemeMath.uiFactor(Look.uiScale, cfg.screenWidthDp, cfg.screenHeightDp)
        CompositionLocalProvider(LocalDensity provides Density(base.density * f, base.fontScale * General.textFactor())) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val dk = maxWidth.value / Design.WIDTH
                if (Design.k != dk) Design.k = dk
                content()
            }
        }
    }

    private fun showPin(highlight: Boolean = true) {
        rule.setContent {
            Frame {
                BrandedPinScreen(
                    "PIN eingeben",
                    "Inhalte für Erwachsene sind mit einer PIN geschützt.",
                    null,
                    onSubmit = {},
                    onCancel = {},
                    showRail = true,
                    highlightAdults = highlight
                )
            }
        }
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dirs = listOf(
            File("/workspace/deliverables"),
            File("build/screens-2.0.13")
        )
        for (d in dirs) {
            d.mkdirs()
            File(d, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun assertPadInsetAndTitleVisible() {
        rule.onNodeWithTag("adult-pin-screen").assertIsDisplayed()
        rule.onNodeWithTag("nav-adults").assertIsDisplayed()
        val title = rule.onNodeWithText(Lang.tr("PIN eingeben")).fetchSemanticsNode()
        val b = title.boundsInRoot
        assertTrue("title left should clear the overscan / rail, was ${b.left}", b.left > 40f)
        assertTrue("title top should clear overscan, was ${b.top}", b.top > 16f)
        assertTrue("title must not be clipped on the left", b.left + 8f < b.right)
        rule.onNodeWithText("1").assertIsDisplayed()
        rule.onNodeWithText("5").assertIsDisplayed()
        val one = rule.onNodeWithText("1").fetchSemanticsNode().boundsInRoot
        assertTrue("key 1 should not sit on the left edge, was ${one.left}", one.left > 40f)
    }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-xhdpi")
    fun tv1920x1080_pinHasRailLogoAndInsets() {
        showPin()
        assertPadInsetAndTitleVisible()
        rule.onNodeWithTag("adult-pin-logo").assertIsDisplayed()
        shot("pin-tv-1920x1080")
    }

    @Test
    @Config(qualifiers = "w800dp-h400dp-land-xxhdpi")
    fun phoneLandscape_pinHasRailLogoAndInsets() {
        showPin()
        assertPadInsetAndTitleVisible()
        rule.onNodeWithTag("adult-pin-logo").assertIsDisplayed()
        shot("pin-phone-landscape")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi")
    fun phonePortraitNarrow_hidesLogoKeepsInsets() {
        showPin()
        assertPadInsetAndTitleVisible()
        rule.onNodeWithTag("adult-pin-logo").assertDoesNotExist()
    }
}
