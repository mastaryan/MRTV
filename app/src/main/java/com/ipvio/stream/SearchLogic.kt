package com.ipvio.stream

/** Search index: title lowercased once and without accents so "Amelie" also finds "Amélie".
 *  [packed] drops punctuation and spaces so "swat" also finds "S.W.A.T." and "spiderman" finds "Spider-Man". */
class SearchIndex(val all: List<Item>) {
    val keys: Array<String> = Array(all.size) { norm(all[it].title) }
    private val stems: Array<List<String>> = Array(all.size) { tokens(keys[it]) }
    private val compact: Array<String> = Array(all.size) { stems[it].joinToString(" ") }
    private val packed: Array<String> = Array(all.size) { pack(keys[it]) }
    val byId: Map<String, Item> = all.associateBy { it.id }

    fun find(q: String): Triple<List<Item>, List<Item>, List<Item>> {
        val n = norm(q)
        val m = ArrayList<Item>(); val s = ArrayList<Item>(); val l = ArrayList<Item>()
        if (n.isEmpty() || tooShort(q)) return Triple(m, s, l)
        val nPacked = pack(n)
        val qt = tokens(n)
        for (i in all.indices) {
            if (hit(i, n, nPacked, qt)) {
                val it = all[i]
                when (it.kind) { Kind.MOVIE -> m.add(it); Kind.SERIES -> s.add(it); Kind.LIVE -> l.add(it) }
            }
        }
        // Few hits: forgive typos (movies and series, not channels)
        if (m.size + s.size < FUZZY_BELOW && n.length >= 4) {
            val k = maxErrors(n.length)
            val hits = ArrayList<Pair<Int, Int>>()
            for (i in all.indices) {
                val kind = all[i].kind
                if (kind == Kind.LIVE) continue
                val key = keys[i]
                if (key.length < n.length - k || hit(i, n, nPacked, qt)) continue
                // Packed typo distance uses the compacted length, or a dotted query would allow 2 errors on "swat" and hit "Grey's Anatomy"
                val dKey = approxDist(n, key)
                val dPacked = if (nPacked.length >= 4 && packed[i].isNotEmpty()) approxDist(nPacked, packed[i]) else Int.MAX_VALUE
                val d = when {
                    dKey <= k -> dKey
                    dPacked <= maxErrors(nPacked.length) -> dPacked
                    else -> continue
                }
                hits.add(d to i)
            }
            hits.sortedWith(compareBy({ it.first }, { keys[it.second].length })).take(FUZZY_MAX).forEach { (_, i) ->
                val it = all[i]
                if (it.kind == Kind.MOVIE) m.add(it) else s.add(it)
            }
        }
        return Triple(m, s, l)
    }

    /** Closest title matches when [find] is empty. Movies and series first; cheap one-pass scoring. */
    fun didYouMean(q: String, limit: Int = 8): List<Item> {
        val n = norm(q)
        val qt = tokens(n)
        val qCompact = if (qt.isNotEmpty()) qt.joinToString(" ") else n
        val qPacked = pack(n)
        if (qCompact.length < 2 && qPacked.length < 2) return emptyList()
        val hits = ArrayList<Triple<Int, Int, Int>>() // score, length, index
        for (i in all.indices) {
            val kind = all[i].kind
            if (kind == Kind.LIVE && hits.size >= limit * 3) continue
            val sc = suggestionScore(qt, stems[i], qCompact, compact[i], qPacked, packed[i]) ?: continue
            val bias = if (kind == Kind.LIVE) 20 else 0
            hits.add(Triple(sc + bias, compact[i].length, i))
        }
        return hits.sortedWith(compareBy({ it.first }, { it.second })).take(limit).map { all[it.third] }
    }

    private fun hit(i: Int, n: String, nPacked: String, qt: List<String>): Boolean =
        keys[i].contains(n) || (nPacked.isNotEmpty() && packed[i].contains(nPacked)) || (qt.isNotEmpty() && tokenMatch(qt, stems[i]))

    companion object {
        const val FUZZY_BELOW = 3
        const val FUZZY_MAX = 40
        const val MIN_QUERY = 2

        /** A query with fewer than two letters or digits is ignored (avoids a wall of "s" hits). */
        fun tooShort(q: String): Boolean = pack(norm(q)).length < MIN_QUERY

        /** Allowed typos per search length: 4–5 characters = 1, from 6 = 2. */
        fun maxErrors(len: Int): Int = if (len >= 6) 2 else 1

        private val STOP = setOf("the", "of", "a", "an", "and", "to", "for")
        private val SPLIT = Regex("[^a-z0-9]+")

        /** Letters and digits only, so "S.W.A.T." and "swat" both become "swat". */
        fun pack(normed: String): String = if (normed.isEmpty()) "" else SPLIT.replace(normed, "")

        /** Drop small words and a trailing 's' so "house of dragons" matches "House of the Dragon". */
        fun stem(w: String): String =
            if (w.length >= 5 && w.endsWith("s") && !w.endsWith("ss")) w.dropLast(1) else w

        fun tokens(normed: String): List<String> {
            if (normed.isEmpty()) return emptyList()
            val out = ArrayList<String>()
            for (p in normed.split(SPLIT)) {
                if (p.isEmpty() || p in STOP) continue
                out.add(stem(p))
            }
            return out
        }

        fun tokenMatch(query: List<String>, title: List<String>): Boolean {
            if (query.isEmpty() || title.isEmpty()) return false
            return query.all { qt -> title.any { tt -> tokEq(qt, tt) } }
        }

        private fun tokEq(a: String, b: String): Boolean {
            if (a == b) return true
            val short = if (a.length <= b.length) a else b
            val long = if (a.length <= b.length) b else a
            return short.length >= 4 && long.startsWith(short)
        }

        private fun suggestionScore(qt: List<String>, title: List<String>, qCompact: String, tCompact: String, qPacked: String, tPacked: String): Int? {
            if (tCompact.isEmpty() && tPacked.isEmpty()) return null
            if (qPacked.isNotEmpty() && tPacked.contains(qPacked)) return 0
            val overlap = if (qt.isEmpty()) 0 else qt.count { q -> title.any { tokEq(q, it) } }
            if (overlap == 0) {
                if (qCompact.length < 4) return null
                val d = approxDist(qCompact, tCompact)
                return if (d <= maxErrors(qCompact.length) + 1) d + 10 else null
            }
            val d = if (overlap == qt.size) 0 else approxDist(qCompact, tCompact)
            return d - overlap * 3
        }

        /** Smallest distance (insert/delete/replace) between [p] and any place in [t] (Sellers algorithm). */
        fun approxDist(p: String, t: String): Int {
            val m = p.length
            if (m == 0) return 0
            val col = IntArray(m + 1) { it }
            var best = m
            for (c in t) {
                var diag = col[0]
                col[0] = 0
                for (i in 1..m) {
                    val up = col[i]
                    col[i] = minOf(col[i] + 1, col[i - 1] + 1, diag + (if (p[i - 1] == c) 0 else 1))
                    diag = up
                }
                if (col[m] < best) best = col[m]
            }
            return best
        }

        private val MARKS = Regex("""\p{Mn}+""")
        fun norm(t: String): String =
            java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD).replace(MARKS, "").replace("ß", "ss")
    }
}

/**
 * Word suggestions for the search: all words (3+ letters) of the titles, sorted, with how often they occur.
 * [suggest] returns the most common words that start with what is typed so far.
 */
class WordSuggest(items: List<Item>) {
    private val words: Array<String>
    private val counts: IntArray

    init {
        val m = HashMap<String, Int>()
        for (it in items) for (w in wordsOf(it.title)) m[w] = (m[w] ?: 0) + 1
                val keys = m.keys.sorted()
        words = keys.toTypedArray()
        counts = IntArray(keys.size) { m[keys[it]] ?: 0 }
    }

    /** Up to [n] words starting with [prefix] (at least 2 characters), most common first; the exact word itself is left out. */
    fun suggest(prefix: String, n: Int = 6): List<String> {
        val p = prefix.lowercase(java.util.Locale.ROOT)
        if (p.length < 2) return emptyList()
        var lo = 0; var hi = words.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (words[mid] < p) lo = mid + 1 else hi = mid }
        val hits = ArrayList<Int>()
        var i = lo
        while (i < words.size && words[i].startsWith(p)) { if (words[i] != p) hits.add(i); i++ }
        return hits.sortedByDescending { counts[it] }.take(n).map { words[it] }
    }

    companion object {
        private val SEP = Regex("[^\\p{L}\\p{N}]+")

        /** Words used as suggestion chips: ordinary 3+ letter tokens, plus a packed form of dotted titles (S.W.A.T. → swat). */
        fun wordsOf(title: String): List<String> {
            val parts = title.lowercase(java.util.Locale.ROOT).split(SEP).filter { it.isNotEmpty() }
            val out = ArrayList<String>()
            for (w in parts) if (w.length >= 3 && !w.all { it.isDigit() }) out.add(w)
            val packed = SearchIndex.pack(SearchIndex.norm(title))
            if (packed.length >= 3 && !packed.all { it.isDigit() } && parts.isNotEmpty() && parts.all { it.length <= 1 }) {
                if (packed !in out) out.add(packed)
            }
            return out
        }

        /** Replaces the last word of [query] with [word] and adds a space. */
        fun apply(query: String, word: String): String {
            val cut = query.trimEnd().lastIndexOf(' ')
            val head = if (cut >= 0) query.substring(0, cut + 1) else ""
            return (head + word + " ").take(60)
        }

        /** The word being typed (after the last space), empty if the query ends with a space. */
        fun lastWord(query: String): String = if (query.endsWith(" ")) "" else query.substringAfterLast(' ')
    }
}
