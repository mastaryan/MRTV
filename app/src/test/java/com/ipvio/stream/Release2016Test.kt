package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** MR TV 2 (2.0.16): Android 7 Sports crash fixes (java.time desugaring, Compose state on the main thread). */
class Release2016Test {
    @Test fun versionIs2016() {
        val src = File("build.gradle.kts").readText()
        assertTrue(src.contains("versionCode = 17"))
        assertTrue(src.contains("versionName = \"2.0.16\""))
    }
}
