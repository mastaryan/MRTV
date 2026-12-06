package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

/**
 * 2.0.16 fix: the matcher runs on a worker thread, but the Compose version states it bumps must only be
 * written on the main thread (otherwise "Reading a state that was created after the snapshot was taken").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SportStateThread2016Test {
    @Test fun workerThreadBumpsArePostedToTheMainThread() {
        SportWatch.init()
        val m0 = SportWatch.matchVersion
        val v0 = SportWatch.version
        val t = Thread {
            SportWatch.matchAll(emptyList(), emptyList())
            SportWatch.noteAssignment()
            SportWatch.setSlots(emptyList())
        }
        t.start(); t.join()
        // Nothing was written from the worker thread
        assertEquals(m0, SportWatch.matchVersion)
        assertEquals(v0, SportWatch.version)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(m0 + 2, SportWatch.matchVersion)
        assertEquals(v0 + 1, SportWatch.version)
    }

    @Test fun mainThreadBumpsApplyAtOnce() {
        val m0 = SportWatch.matchVersion
        SportWatch.noteAssignment()
        assertEquals(m0 + 1, SportWatch.matchVersion)
    }
}
