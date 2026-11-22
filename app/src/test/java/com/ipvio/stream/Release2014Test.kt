package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** MR TV 2 (2.0.14): Sports channel match cache, Live TV adult list once per playlist, no ESPN leaders download. */
class Release2014Test {
    @Test fun versionIs2014() {
        val src = File("build.gradle.kts").readText()
        assertTrue(src.contains("versionCode = 15"))
        assertTrue(src.contains("versionName = \"2.0.14\""))
    }
}
