package com.ipvio.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** MR TV 2 (2.0.7): on-demand buffer plan by memory tier. */
class VodBufferTest {
    private val mb = 1024L * 1024L

    @Test fun maxTargetIs60sOnBigDevices_lessOnSmall() {
        assertEquals(60_000, VodBuffer.plan(2, 0, 512 * mb).maxMs)
        assertEquals(50_000, VodBuffer.plan(1, 0, 512 * mb).maxMs)
        assertEquals(30_000, VodBuffer.plan(0, 0, 256 * mb).maxMs)
        // levels never exceed the ceiling
        for (t in 0..2) for (l in 0..2) {
            val p = VodBuffer.plan(t, l, 512 * mb)
            assertTrue(p.minMs <= p.maxMs)
            assertTrue(p.backMs > 0)
            assertTrue(p.rebufferMs >= p.startMs)
        }
    }

    @Test fun byteLimitIsHeapShareAndCapped() {
        // 1 GB stick, 256 MB heap: 12 % = ~30 MB, under the 32 MB ceiling
        val low = VodBuffer.byteLimit(0, 256 * mb)
        assertTrue(low in (25 * mb).toInt()..(32 * mb).toInt())
        // tiny heap still gets the floor
        assertEquals((12 * mb).toInt(), VodBuffer.byteLimit(0, 48 * mb))
        // huge heap is capped
        assertEquals((128 * mb).toInt(), VodBuffer.byteLimit(2, 4096 * mb))
        assertEquals((80 * mb).toInt(), VodBuffer.byteLimit(1, 4096 * mb))
        // never more than about a quarter of the heap on a normal device
        assertTrue(VodBuffer.byteLimit(2, 512 * mb) <= 512 * mb / 4)
    }

    @Test fun skipsAreExact_longJumpsSnap() {
        assertTrue(VodBuffer.exactSeek(100_000, 110_000))
        assertTrue(VodBuffer.exactSeek(100_000, 90_000))
        assertTrue(VodBuffer.exactSeek(0, 60_000))
        assertFalse(VodBuffer.exactSeek(0, 600_000))
    }
}
