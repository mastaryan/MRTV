package com.ipvio.stream

/**
 * Compact, one-time index of TV-guide sports programmes for game-to-channel matching.
 * Rows never walk the guide or the 20,000-channel list; [matchAll] looks up from this index.
 * 2.0.18: tracks [contentVersion] (bumps only when indexed content actually changes) and builds a
 * lightweight token inverted index so team-game lookups avoid scanning all 4,000 records per game.
 */
object SportEpgIndex {
    class Rec(val ch: Item, val start: Long, val end: Long, val title: String, val norm: String)

    @Volatile private var sig = 0
    @Volatile private var built = false
    @Volatile private var contentHash = 0
    @Volatile var contentVersion = 0
        private set
    @Volatile private var recs: Array<Rec> = emptyArray()
    @Volatile private var byToken: Map<String, IntArray> = emptyMap()

    private const val MAX_RECS = 4000
    private const val MAX_RECS_LOW = 1500
    /** Title plus a short prefix of the description; long guide blurbs are not kept. */
    const val NORM_CHARS = 180

    fun maxRecs(tier: Int = Mem.knownTier()): Int = if (tier == 0) MAX_RECS_LOW else MAX_RECS

    fun size(): Int = recs.size

    // 2.0.18: channel classification remembered per channel (regex checks were re-run on every prewarm)
    private class Cls(val sport: Boolean?, val event: Boolean?)
    private val clsMemo = java.util.concurrent.ConcurrentHashMap<String, Cls>()
    private fun clsKey(ch: Item) = ch.id + "\u0000" + ch.title + "\u0000" + ch.group
    private fun sportChannelMemo(ch: Item): Boolean {
        val k = clsKey(ch)
        clsMemo[k]?.sport?.let { return it }
        if (clsMemo.size > 40_000) clsMemo.clear()
        val v = SportLogic.isSportChannel(ch)
        clsMemo.compute(k) { _, o -> Cls(v, o?.event) }
        return v
    }
    fun clear() {
        recs = emptyArray()
        byToken = emptyMap()
        sig = 0
        built = false
        contentHash = 0
        contentVersion++
    }

    fun prewarm(live: List<Item>, progs: (Item) -> List<EpgEntry>, nowSec: Long) {
        val s = System.identityHashCode(live) * 31 + live.size * 31 + (nowSec / 300L).toInt()
        if (s == sig && built) return
        val out = ArrayList<Rec>(256)
        val seen = HashSet<String>()
        var hash = 1
        loop@ for (ch in live) {
            val sportCh = sportChannelMemo(ch)
            val list = progs(ch)
            if (list.isEmpty()) continue
            for (e in list) {
                if (e.end <= nowSec - 3600 || e.start > nowSec + 36 * 3600) continue
                if (!sportCh && !SportLogic.isSportEvent(e.title) && !gameLine(e.title)) continue
                val key = ch.id + "|" + e.start + "|" + e.title
                if (!seen.add(key)) continue
                val norm = SportData.normCached(clip(e.title, e.desc))
                out.add(Rec(ch, e.start, e.end, e.title, norm))
                hash = hash * 31 + key.hashCode()
                if (out.size >= maxRecs() || (out.size % 250 == 0 && Mem.heapTight(0.70))) break@loop
            }
        }
        val arr = out.toTypedArray()
        val changed = arr.size != recs.size || hash != contentHash
        if (changed) {
            val tmp = HashMap<String, ArrayList<Int>>(minOf(arr.size * 4, 4096))
            for (idx in arr.indices) {
                val n = arr[idx].norm
                if (n.isEmpty()) continue
                val added = HashSet<String>()
                var start = 0
                val len = n.length
                while (start < len) {
                    while (start < len && n[start] == ' ') start++
                    var end = start
                    while (end < len && n[end] != ' ') end++
                    if (end - start >= 3) {
                        val tok = n.substring(start, end)
                        if (added.add(tok)) tmp.getOrPut(tok) { ArrayList(4) }.add(idx)
                    }
                    start = end
                }
            }
            val map = HashMap<String, IntArray>(tmp.size)
            for ((k, v) in tmp) map[k] = v.toIntArray()
            recs = arr
            byToken = map
            contentHash = hash
            contentVersion++
        }
        sig = s
        built = true
    }

    internal fun clip(title: String, desc: String): String {
        val raw = if (desc.isBlank()) title else title + " " + desc
        return if (raw.length <= NORM_CHARS) raw else raw.substring(0, NORM_CHARS)
    }

    private fun gameLine(title: String): Boolean {
        val n = " " + SportData.normCached(title) + " "
        return " vs " in n || " v " in n || " at " in n || " x " in n || '@' in title
    }

    private fun candidateIndices(g: SportData.Game, tokMap: Map<String, IntArray>): IntArray? {
        if (g.solo || SportData.kindOf(g) != SportData.KIND_TEAM || tokMap.isEmpty()) return null
        fun collect(keys: List<String>): HashSet<Int> {
            val set = HashSet<Int>()
            for (k in keys) {
                val words = k.split(' ').filter { it.length >= 3 }
                if (words.isEmpty()) continue
                var best: IntArray? = null
                for (w in words) {
                    val arr = tokMap[w]
                    if (arr == null) { best = IntArray(0); break }
                    if (best == null || arr.size < best.size) best = arr
                }
                if (best != null) for (i in best) set.add(i)
            }
            return set
        }
        val home = collect(SportData.matchKeysCached(g, g.home))
        if (home.isEmpty()) return IntArray(0)
        val away = collect(SportData.matchKeysCached(g, g.away))
        if (away.isEmpty()) return IntArray(0)
        val out = ArrayList<Int>(minOf(home.size, away.size))
        val small = if (home.size <= away.size) home else away
        val big = if (home.size <= away.size) away else home
        for (i in small) if (i in big) out.add(i)
        return out.toIntArray()
    }

    fun hits(g: SportData.Game, windowSec: Long = 3 * 3600): List<Rec> {
        val all = recs
        if (all.isEmpty()) return emptyList()
        val out = ArrayList<Rec>()
        val seenCh = HashSet<String>()
        val multiDay = g.end > g.start
        val liveGame = g.state == 1
        val cand = candidateIndices(g, byToken)
        fun check(r: Rec) {
            val timeOk = (liveGame && r.start <= (if (g.end > g.start) g.end else g.start + 4 * 3600) && r.end > g.start - 600) ||
                kotlin.math.abs(r.start - g.start) <= windowSec ||
                (multiDay && r.start in g.start..g.end && g.state != 2)
            if (r.ch.id in seenCh) return
            if (timeOk && SportWatch.showMatches(g, r.norm.ifEmpty { r.title })) { seenCh.add(r.ch.id); out.add(r) }
        }
        if (cand != null) {
            for (idx in cand) if (idx in all.indices) check(all[idx])
        } else {
            for (r in all) check(r)
        }
        return out
    }
}
