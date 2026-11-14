package com.ipvio.stream

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 2.0.8: renders every Live TV sport category icon at TV size (17 dp, as in the list) and enlarged; preview PNG for review. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class SportCatIconPreview208Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val samples = listOf(
        SportCatKind.FOOTBALL to "USA | NFL", SportCatKind.BASKETBALL to "NBA TV", SportCatKind.HOCKEY to "ESPN+ NHL",
        SportCatKind.BASEBALL to "MLB Extra Innings", SportCatKind.SOCCER to "Premier League", SportCatKind.GOLF to "PGA Tour",
        SportCatKind.TENNIS to "Tennis", SportCatKind.FIGHT to "UFC / Boxing", SportCatKind.RACING to "F1 / NASCAR", SportCatKind.OTHER to "Sports 24/7"
    )

    @Test fun rendersAllSportIcons() {
        rule.setContent {
            Column(Modifier.fillMaxSize().background(Bg).padding(16.dp)) {
                Text("Live TV sport category icons (2.0.8) · 17 dp as in the list, and 40 dp", raw = true, color = Color.White, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                for (half in samples.chunked(5)) Row(Modifier.fillMaxWidth()) {
                    for ((kind, name) in half) Column(Modifier.weight(1f).padding(6.dp).background(Color(0xFF1C1D24)).padding(10.dp), horizontalAlignment = Alignment.Start) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CatTopicIcon("sports", name = name)
                            Spacer(Modifier.width(10.dp))
                            Text(name, raw = true, color = Color.White, fontSize = 15.sp)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SportCatIcon(kind, Color.White, 40.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(kind, raw = true, color = Color(0xFF9A9BA6), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        assertTrue(bmp.width > 0)
        val dir = File("/workspace/notes/mockups")
        if (dir.isDirectory) File(dir, "sport-icons.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
