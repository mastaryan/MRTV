package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** MR TV 2 (2.0.15): December backlog — sports matching, seasons, fantasy, auth timeout, search, memory. */
class Release2015Test {
    @Test fun versionIs2015() {
        val src = File("build.gradle.kts").readText()
        assertTrue(src.contains("versionCode = 16"))
        assertTrue(src.contains("versionName = \"2.0.15\""))
    }
}
