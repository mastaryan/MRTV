package com.ipvio.stream

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * MR TV 2 (2.0.7): crash reporting must be on in builds made with the webhook configured (crash.properties or the
 * MRTV_CRASH_WEBHOOK_* environment). Nothing here prints the URL or key.
 *
 * The two "live" tests really POST a clearly marked test report to the crash webhook. They run only when asked
 * (environment MRTV_CRASH_LIVE=1 or the file /tmp/mrtv-crash-live), never in a normal test run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CrashWebhook207Test {
    private val configured = File("../crash.properties").exists() || !System.getenv("MRTV_CRASH_WEBHOOK_URL").isNullOrBlank()
    private val live get() = Live.on

    /**
     * The live tests post to the REAL crash webhook, so they are off by default and opt-in only: env MRTV_CRASH_LIVE=1,
     * or the flag file /tmp/mrtv-crash-live, which is used up (deleted) by the run that reads it – a forgotten file
     * can never make later test runs post again. Normal test runs only check the scrambled BuildConfig values.
     */
    private object Live {
        val on: Boolean by lazy {
            System.getenv("MRTV_CRASH_LIVE") == "1" || File("/tmp/mrtv-crash-live").let { f -> f.exists() && f.delete() }
        }
    }

    @Test fun reporterIsOn_whenTheBuildHasTheWebhook() {
        assumeTrue("no crash webhook configured on this machine", configured)
        assertTrue("crash reporter must be enabled", CrashReporter.enabled)
        // scrambled in BuildConfig: the stored text is hex, not an address
        assertTrue(BuildConfig.CRASH_U.isNotEmpty() && BuildConfig.CRASH_U.all { it in "0123456789abcdef" })
        assertTrue(BuildConfig.CRASH_A.isNotEmpty())
        assertFalse(BuildConfig.CRASH_U.contains("http"))
    }

    @Test fun live_manualReport_isAccepted() {
        assumeTrue(configured && live)
        assertTrue("webhook accepted the manual test report",
            CrashReporter.sendManual("TEST ONLY – MR TV 2 2.0.7 release check of the crash webhook. Please ignore."))
    }

    @Test fun live_crash_isSavedThenUploadedAndDeleted() {
        assumeTrue(configured && live)
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> }      // the reporter hands over to this no-op afterwards
        CrashReporter.install(ctx, upload = false)
        val dir = File(ctx.filesDir, "crash")
        dir.listFiles()?.forEach { it.delete() }
        val t = Thread({}, "mrtv-test")
        Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(t, IllegalStateException("TEST ONLY – MR TV 2 2.0.7 crash pipeline check. Please ignore."))
        assertEquals("crash report written", 1, dir.listFiles()!!.count { it.name.endsWith(".json") })
        CrashReporter.uploadPending()
        assertEquals("accepted by the webhook and deleted", 0, dir.listFiles()!!.count { it.name.endsWith(".json") })
    }
}
