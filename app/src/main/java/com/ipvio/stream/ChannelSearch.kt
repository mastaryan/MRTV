package com.ipvio.stream

/** Name search over live channels for the Live TV list (pure logic, no Android). */
object ChannelSearch {
    const val MAX_RESULTS = 300
    private val MARKS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val NONWORD = Regex("[^a-z0-9\\p{L}]+")

    /** Lower-case, strip accents and punctuation so "Das Erste HD" matches "das erste". */
    fun norm(t: String): String {
        normCache[t]?.let { return it }
        val r = normNow(t)
        if (normCache.size > cap()) normCache.clear()
        normCache[t] = r
        return r
    }

    // Normalized channel names and categories: computed once instead of for every channel on every typed letter
    private val normCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Fewer kept names on a 1 GB Fire Stick than on a box with spare RAM. */
    internal fun cap(tier: Int = Mem.knownTier()): Int = when (tier) { 0 -> 8_000; 1 -> 20_000; else -> 40_000 }

    fun clearCache() { normCache.clear() }
    internal fun cacheSize(): Int = normCache.size

    private fun normNow(t: String): String =
        java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(MARKS, "").replace("ß", "ss")
            .replace(NONWORD, " ").trim()

    /** Letters and digits only, so a normalized "s w a t" becomes "swat". */
    fun packed(normed: String): String = if (normed.isEmpty()) "" else normed.replace(" ", "")

    /** Every query word is in [haystackNorm], or the compacted forms match ("swat" ~ "s w a t"). */
    fun matches(haystackNorm: String, words: List<String>, qPacked: String): Boolean {
        if (words.isNotEmpty() && words.all { it in haystackNorm }) return true
        return qPacked.length >= 2 && qPacked in packed(haystackNorm)
    }

    /**
     * Channels whose name (or category) contains every word of [query]. Name matches come first
     * (starts with the query, then word start, then anywhere), category-only matches last.
     * Compacted names also match, so "swat" finds "S.W.A.T.".
     */
    fun filter(channels: List<Item>, query: String): List<Item> {
        val q = norm(query)
        val qPacked = packed(q)
        if (q.isEmpty() || qPacked.length < 2) return emptyList()
        val words = q.split(' ').filter { it.isNotEmpty() }
        val scored = ArrayList<Pair<Int, Item>>()
        for (c in channels) {
            if (HiddenFeeds.hidden(c.id)) continue
            val name = norm(c.title)
            val namePacked = packed(name)
            val group = norm(c.group)
            val groupPacked = packed(group)
            val packedHit = qPacked.length >= 2 && qPacked in namePacked
            val packedGroupHit = qPacked.length >= 2 && qPacked in groupPacked
            val rank = when {
                words.all { it in name } -> if (name.startsWith(q)) 0 else if (name.contains(" $q")) 1 else 2
                packedHit -> if (namePacked.startsWith(qPacked)) 0 else 2
                words.all { it in name || it in group } || packedGroupHit -> 3
                else -> continue
            }
            scored.add(rank to c)
        }
        return scored.sortedWith(compareBy({ it.first }, { it.second.title.length })).take(MAX_RESULTS).map { it.second }
    }
}
