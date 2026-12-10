package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** MR TV 2 (2.0.17): Compose state on the main thread everywhere, signed remote server-address file. */
class Release2017Test {
    @Test fun versionIs2017() {
        val src = File("build.gradle.kts").readText()
        assertTrue(src.contains("versionCode = 18"))
        assertTrue(src.contains("versionName = \"2.0.17\""))
    }

    @Test fun noPrivateKeyOrAddressInTheRepository() {
        val root = File("..")
        val bad = root.walkTopDown().onEnter { it.name != "build" && it.name != ".git" && it.name != ".gradle" }
            .filter { it.isFile && (it.name.endsWith(".pem") || it.name.contains("signing")) }.toList()
        assertTrue(bad.map { it.path }.toString(), bad.isEmpty())
        assertTrue(File("../.gitignore").readText().contains("*.pem"))
    }
}
