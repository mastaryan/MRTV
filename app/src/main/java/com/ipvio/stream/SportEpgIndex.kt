package com.ipvio.stream

/**
 * Compact, one-time index of TV-guide sports programmes for game-to-channel matching.
 * Rows never walk the guide or the 20,000-channel list; [matchAll] looks up from this list.
 * Only sports-relevant programmes in the stored guide window are kept, and build stops if the heap is tight.
 */
object SportEpgIndex {
    class Rec(val ch: Item, val start: Long, val end: Long, val title: String, val norm: String)

    @Volatile private var sig = 0
    @Volatile private var recs: Array<Rec> = emptyArray()

    private const val MAX_RECS = 4000
    private const val MAX_RECS_LOW = 1500
    /** Title plus a short prefix of the description; long guide blurbs are not kept. */
    const val NORM_CHARS = 180

    fun maxRecs(tier: Int = Mem.knownTier()): Int = if (tier == 0) MAX_RECS_LOW else MAX_RECS

    fun size(): Int = recs.size

    fun clear() { recs = emptyArray(); sig = 0 }

    fun prewarm(live: List<Item>, progs: (Item) -> List<EpgEntry>, nowSec: Long) {
        val s = System.identityHashCode(live) * 31 + live.size * 31 + nowSec.toInt() / 60
        if (s == sig && recs.isNotEmpty()) return
        val out = ArrayList<Rec>(256)
        val seen = HashSet<String>()
        loop@ for (ch in live) {
            val list = progs(ch)
            if (list.isEmpty()) continue
            val sportCh = SportLogic.isSportChannel(ch)
            for (e in list) {
                if (e.end <= nowSec - 3600 || e.start > nowSec + 36 * 3600) continue
                if (!sportCh && !SportLogic.isSportEvent(e.title) && !gameLine(e.title)) continue
                val key = ch.id + "|" + e.start + "|" + e.title
                if (!seen.add(key)) continue
                out.add(Rec(ch, e.start, e.end, e.title, SportData.normCached(clip(e.title, e.desc))))
                if (out.size >= maxRecs() || (out.size % 250 == 0 && Mem.heapTight(0.70))) break@loop
            }
        }
        recs = out.toTypedArray()
        sig = s
    }

    internal fun clip(title: String, desc: String): String {
        val raw = if (desc.isBlank()) title else title + " " + desc
        return if (raw.length <= NORM_CHARS) raw else raw.substring(0, NORM_CHARS)
    }

    private fun gameLine(title: String): Boolean {
        val n = " " + SportData.normCached(title) + " "
        return " vs " in n || " v " in n || " at " in n || " x " in n || '@' in title
    }

    /**
     * Guide hits for [g] in its time window. Network agreement is scored by the caller.
     * Empty when the guide is missing or this game is not listed.
     */
    fun hits(g: SportData.Game, windowSec: Long = 3 * 3600): List<Rec> {
        val all = recs
        if (all.isEmpty()) return emptyList()
        val out = ArrayList<Rec>()
        val multiDay = g.end > g.start
        val liveGame = g.state == 1
        for (r in all) {
            val timeOk = (liveGame && r.start <= (if (g.end > g.start) g.end else g.start + 4 * 3600) && r.end > g.start - 600) ||
                kotlin.math.abs(r.start - g.start) <= windowSec ||
                (multiDay && r.start in g.start..g.end && g.state != 2)
            if (timeOk && SportWatch.showMatches(g, r.norm.ifEmpty { r.title })) out.add(r)
        }
        return out
    }
}
