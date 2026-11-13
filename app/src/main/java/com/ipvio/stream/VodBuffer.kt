package com.ipvio.stream

/**
 * MR TV 2 (2.0.7): buffer for movies and series (on demand). Live TV keeps [Mem.bufferPlan] unchanged.
 *
 * Movies and series can read ahead much further than live TV: the goal is up to about 60 s in the buffer plus a back
 * buffer, so a short skip back (10 s by default) plays from memory instead of reloading. The player's buffer lives in
 * the Java heap, so the byte limit is always a share of the app's own heap ([Runtime.maxMemory]) and depends on the
 * memory tier of the device (see [Mem.tier]): low-memory boxes get a smaller share and a smaller hard ceiling.
 * The byte limit wins over the time target (prioritizeTimeOverSizeThresholds = false), so a 4K movie simply buffers
 * fewer seconds instead of running the app out of memory.
 */
object VodBuffer {
    private const val MB = 1024L * 1024L

    /** Result: min ms, max ms, start ms, rebuffer ms, byte limit, back buffer ms. */
    data class Plan(val minMs: Int, val maxMs: Int, val startMs: Int, val rebufferMs: Int, val bytes: Int, val backMs: Int)

    /** Share of the app heap the buffer (forward + back) may use, and its hard ceiling, per memory tier. */
    fun heapShare(tier: Int): Double = when (tier) { 0 -> 0.12; 1 -> 0.18; else -> 0.22 }
    fun ceilingBytes(tier: Int): Long = when (tier) { 0 -> 32 * MB; 1 -> 80 * MB; else -> 128 * MB }
    /** Never less than this (a 1 GB box with a small heap still needs a few seconds of an HD stream). */
    fun floorBytes(tier: Int): Long = when (tier) { 0 -> 12 * MB; 1 -> 20 * MB; else -> 24 * MB }

    fun byteLimit(tier: Int, maxHeapBytes: Long): Int {
        val share = (maxHeapBytes.coerceAtLeast(0L) * heapShare(tier)).toLong()
        return share.coerceAtMost(ceilingBytes(tier)).coerceAtLeast(floorBytes(tier)).toInt()
    }

    /**
     * [level] = buffer level from the user setting / learned stalls ([BufferLogic.level], 0..2). Higher levels keep more
     * in the buffer before playing on after a stall and fill closer to the maximum, but never raise the 60 s ceiling
     * (the byte limit is what protects memory, the time target only says how far ahead to read).
     */
    fun plan(tier: Int, level: Int, maxHeapBytes: Long): Plan {
        val t = tier.coerceIn(0, 2)
        val l = level.coerceIn(0, 2)
        val maxMs = when (t) { 0 -> 30_000; 1 -> 50_000; else -> 60_000 }
        val minBase = when (t) { 0 -> 15_000; 1 -> 25_000; else -> 35_000 }
        val minMs = (minBase + l * 10_000).coerceAtMost(maxMs)
        val startMs = 2_000 + l * 1_000
        val rebufferMs = 5_000 + l * 3_000
        val backMs = when (t) { 0 -> 10_000; 1 -> 20_000; else -> 30_000 }
        return Plan(minMs, maxMs, startMs, rebufferMs, byteLimit(t, maxHeapBytes), backMs)
    }

    /**
     * Seek precision: steps up to [exactUpToMs] land exactly (10 s skip must really move 10 s). Long jumps (held key,
     * number keys, timeline) go to the nearest key frame, which starts playing much sooner on TV sticks.
     */
    const val exactUpToMs = 60_000L
    fun exactSeek(fromMs: Long, toMs: Long): Boolean = kotlin.math.abs(toMs - fromMs) <= exactUpToMs
}
