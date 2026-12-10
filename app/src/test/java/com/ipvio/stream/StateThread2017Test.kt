package com.ipvio.stream

import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * 2.0.17 fix (same bug class as SportStateThread2016Test): Live TV read Xmltv.channelCount while the guide loader (a worker
 * thread) created/updated the state ("Reading a state that was created after the snapshot was taken"). Singleton states are
 * now created on the main thread at app start and background loaders publish on the main thread.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class StateThread2017Test {
    private fun inWorker(block: () -> Unit) {
        var err: Throwable? = null
        val t = Thread { try { block() } catch (e: Throwable) { err = e } }
        t.start(); t.join()
        err?.let { throw it }
    }

    @Test fun guideStatesAreOnlyWrittenOnTheMainThread() {
        StateWarmup.init()
        val n0 = Xmltv.channelCount
        inWorker {
            // what the guide loader does when it is done
            val m = Xmltv::class.java.getDeclaredMethod("setChannelCount", Int::class.javaPrimitiveType)
            m.isAccessible = true
            m.invoke(Xmltv, n0 + 5)
            // the worker sees its own value at once, the screen's state is not touched from here
            assertEquals(n0 + 5, Xmltv.channelCount)
        }
        // main thread (the composition) still reads the old state value until the post ran
        assertEquals(n0, Xmltv.channelCount)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(n0 + 5, Xmltv.channelCount)
        Xmltv::class.java.getDeclaredMethod("setChannelCount", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(Xmltv, n0)
    }

    @Test fun liveFlagsPrewarmOnAWorkerBumpsTheVersionOnTheMainThread() {
        StateWarmup.init()
        val v0 = LiveFlags.version
        inWorker { LiveFlags.prewarm(emptyList(), null, System.currentTimeMillis() / 1000 + 12345) }
        assertEquals(v0, LiveFlags.version)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(v0 + 1, LiveFlags.version)
    }

    @Test fun mainThreadWritesApplyAtOnce() {
        val v0 = LiveFlags.version
        LiveFlags.clear()
        assertEquals(v0 + 1, LiveFlags.version)
    }

    @Test fun everySingletonWithComposeStateIsCreatedAtAppStart() {
        // every `object` that owns Compose state (mutableStateOf & co.) must be listed in StateWarmup (MainThread.kt)
        val listed = Regex("""\{ ([\w.]+) },""").findAll(File("src/main/java/com/ipvio/stream/MainThread.kt").readText())
            .map { it.groupValues[1].substringAfterLast('.') }.toSet()
        val stateRe = Regex("""mutable(State|IntState|LongState|FloatState|DoubleState)Of|mutableStateListOf|mutableStateMapOf""")
        val missing = ArrayList<String>()
        File("src/main/java/com/ipvio/stream").walkTopDown().filter { it.extension == "kt" && !it.name.startsWith("Dict") }.forEach { f ->
            var cur: String? = null
            for (l in f.readLines()) {
                if (l.isNotEmpty() && !l[0].isWhitespace() && !l.startsWith("}") && !l.startsWith(")") && !l.startsWith("/") && !l.startsWith("*") && !l.startsWith("@")) {
                    cur = Regex("""^(?:private |internal |data |sealed |abstract |open |enum )*object (\w+)""").find(l)?.groupValues?.get(1)
                }
                if (cur != null && l.startsWith("    ") && !l.startsWith("     ") && stateRe.containsMatchIn(l) && !l.contains("remember") &&
                    Regex("""^\s{4}(?:@\w+(?:\(.*\))? )*(?:private |internal |lateinit |@Volatile )*(?:var|val) """).containsMatchIn(l) && cur !in listed)
                    missing.add(f.name + ":" + cur)
            }
        }
        assertTrue("objects with Compose state missing in StateWarmup: $missing", missing.distinct().isEmpty())
    }

    @Test fun warmupCreatesEveryObjectWithoutError() {
        for (o in StateWarmup.objects) assertNotNull(o())
    }

    @Test fun xmltvNoLongerDeclaresPlainStateFields() {
        val src = File("src/main/java/com/ipvio/stream/Epg.kt").readText()
        val a = src.indexOf("object Xmltv {")
        val body = src.substring(a, src.indexOf("private val progs", a))
        assertFalse(body.contains("by mutableStateOf"))
    }
}
