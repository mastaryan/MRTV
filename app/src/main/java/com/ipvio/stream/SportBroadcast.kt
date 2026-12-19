package com.ipvio.stream

/**
 * Maps a game's TV broadcast (CBS, SEC Network, ESPN2, …) to channels in the playlist,
 * including regional affiliates and prefixed/suffixed names ("SP - SEC NETWORK HD",
 * "USA CBS New York", "CBS (WCBS) New York").
 */
object SportBroadcast {
    /** Network key → channels, built once per playlist so rows never scan 20,000 names. */
    @Volatile private var idxSig = 0
    @Volatile private var idxBuilt = false
    @Volatile private var byNet: Map<String, List<Item>> = emptyMap()

    fun prewarm(live: List<Item>) { index(live) }

    fun clear() { byNet = emptyMap(); idxSig = 0; idxBuilt = false; memo.clear() }

    internal fun size(): Int = byNet.size

    @Synchronized fun index(live: List<Item>): Map<String, List<Item>> {
        val sig = System.identityHashCode(live) * 31 + live.size
        if (sig == idxSig && idxBuilt) return byNet
        val m = HashMap<String, ArrayList<Item>>()
        for (ch in live) for (k in channelKeys(ch)) m.getOrPut(k) { ArrayList() }.add(ch)
        byNet = m
        idxSig = sig
        idxBuilt = true
        return m
    }

    private fun hitsFor(want: Set<String>, live: List<Item>): List<Item> {
        if (want.isEmpty()) return emptyList()
        val idx = index(live)
        val out = ArrayList<Item>()
        val seen = HashSet<String>()
        for (k in want) for (ch in idx[k].orEmpty()) if (seen.add(ch.id)) out.add(ch)
        return out
    }

    private val QUALITY = Regex("""\b(hd|fhd|uhd|sd|lq|hq|4k|8k|hevc|h265|1080p|720p)\b""", RegexOption.IGNORE_CASE)
    private val PREFIX = Regex("""^(sp|usa|us|na|uk|ca|en)\s*[-:|]\s*""", RegexOption.IGNORE_CASE)
    private val CALLSIGN = Regex("""\(([A-Za-z0-9]{3,5})\)""")
    private val TAG = Regex("""^\|\s*[A-Za-z]{2,4}\s*\|\s*""")
    private val PUNCT = Regex("""[|/_,.:()+\-]+""")
    private val SPACES = Regex("\\s+")

    /** Canonical key -> tokens that identify that network in a channel or broadcast name. */
    private val NETWORKS: List<Pair<String, Set<String>>> = listOf(
        "SECN" to setOf("secn", "sec network", "sec net", "s e c network"),
        "ACCN" to setOf("accn", "acc network", "acc net"),
        "BTN" to setOf("btn", "big ten network", "big ten net", "big10 network"),
        "LHN" to setOf("lhn", "longhorn network", "longhorn net"),
        "ESPNU" to setOf("espnu", "espn u"),
        "ESPN2" to setOf("espn2", "espn 2"),
        "ESPN" to setOf("espn", "espn plus", "espn+"),
        "CBSSN" to setOf("cbssn", "cbs sports network", "cbs sports net", "cbs sports"),
        "CBS" to setOf("cbs"),
        "NBC" to setOf("nbc", "peacock", "nbc sports"),
        "ABC" to setOf("abc"),
        "FS1" to setOf("fs1", "fox sports 1", "fox sports one"),
        "FS2" to setOf("fs2", "fox sports 2", "fox sports two"),
        "FOX" to setOf("fox", "fox sports"),
        "NFLN" to setOf("nfln", "nfl network", "nfl net"),
        "NBA TV" to setOf("nba tv", "nbatv"),
        "MLB N" to setOf("mlb network", "mlb net", "mlbn"),
        "NHL N" to setOf("nhl network", "nhl net", "nhln"),
        "CW" to setOf("cw", "the cw", "cw network")
    )

    /** Reference implementation (regex based) kept for tests: [normalize] must return exactly the same text. */
    internal fun normalizeRegex(s: String): String {
        var t = s.replace(' ', ' ').trim()
        t = TAG.replaceFirst(t, "").trim()
        t = PREFIX.replaceFirst(t, "").trim()
        t = CALLSIGN.replace(t, " ")
        t = QUALITY.replace(t, " ")
        t = PUNCT.replace(t, " ").let { SPACES.replace(it, " ") }.trim()
        return SportData.norm(t)
    }

    // 2.0.18: same result as the regex version, plain character loops. Android 7.1 ART regex made the
    // broadcast index take 15 s on a Fire Stick 4K (4,365 channels x title + group x 6 regexes).
    fun normalize(s: String): String {
        for (c in s) if (c.code >= 128) return normalizeRegex(s)
        val n = s.length
        // Kotlin trim(): chars <= ' '
        var st = 0; var en = n
        while (st < en && s[st] <= ' ') st++
        while (en > st && s[en - 1] <= ' ') en--
        // TAG: ^\|\s*[A-Za-z]{2,4}\s*\|\s*
        if (st < en && s[st] == '|') {
            var i = st + 1
            while (i < en && isRxSpace(s[i])) i++
            var j = i
            while (j < en && isLetter(s[j])) j++
            if (j - i in 2..4) {
                var k = j
                while (k < en && isRxSpace(s[k])) k++
                if (k < en && s[k] == '|') {
                    k++
                    while (k < en && isRxSpace(s[k])) k++
                    st = k
                    while (st < en && s[st] <= ' ') st++
                }
            }
        }
        // PREFIX: ^(sp|usa|us|na|uk|ca|en)\s*[-:|]\s*
        run {
            var j = st
            while (j < en && isLetter(s[j])) j++
            val w = s.substring(st, j).lowercase()
            if (j > st && (w == "sp" || w == "usa" || w == "us" || w == "na" || w == "uk" || w == "ca" || w == "en")) {
                var k = j
                while (k < en && isRxSpace(s[k])) k++
                if (k < en && (s[k] == '-' || s[k] == ':' || s[k] == '|')) {
                    k++
                    while (k < en && isRxSpace(s[k])) k++
                    st = k
                    while (st < en && s[st] <= ' ') st++
                }
            }
        }
        val out = StringBuilder(en - st + 1)
        var i = st
        while (i < en) {
            val c = s[i]
            // CALLSIGN: \(([A-Za-z0-9]{3,5})\) -> " "
            if (c == '(') {
                var j = i + 1
                while (j < en && isAlnum(s[j])) j++
                if (j - i - 1 in 3..5 && j < en && s[j] == ')') { out.append(' '); i = j + 1; continue }
            }
            // QUALITY word with  on both sides -> " "
            if (isWord(c) && (i == st || !isWord(s[i - 1]))) {
                var j = i
                while (j < en && isWord(s[j])) j++
                if ((j == en || !isWord(s[j])) && isQuality(s, i, j)) { out.append(' '); i = j; continue }
                out.append(s, i, j); i = j; continue
            }
            // PUNCT -> " "
            if (isPunct(c)) out.append(' ') else out.append(c)
            i++
        }
        // SportData.norm for ASCII: lowercase, non-alphanumerics to spaces, collapse, trim
        val res = StringBuilder(out.length)
        var sp = true
        for (k in 0 until out.length) {
            val c = out[k]
            val l = if (c in 'A'..'Z') c + 32 else c
            if (l in 'a'..'z' || l in '0'..'9') { res.append(l); sp = false } else if (!sp) { res.append(' '); sp = true }
        }
        if (res.isNotEmpty() && res[res.length - 1] == ' ') res.setLength(res.length - 1)
        return res.toString()
    }

    private fun isRxSpace(c: Char) = c == ' ' || (c >= '\t' && c <= '\r')
    private fun isLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
    private fun isAlnum(c: Char) = isLetter(c) || c in '0'..'9'
    private fun isWord(c: Char) = isAlnum(c) || c == '_'
    private fun isPunct(c: Char) = c == '|' || c == '/' || c == '_' || c == ',' || c == '.' || c == ':' || c == '(' || c == ')' || c == '+' || c == '-'
    private fun isQuality(s: String, a: Int, b: Int): Boolean {
        val w = s.substring(a, b).lowercase()
        return w == "hd" || w == "fhd" || w == "uhd" || w == "sd" || w == "lq" || w == "hq" || w == "4k" || w == "8k" ||
            w == "hevc" || w == "h265" || w == "1080p" || w == "720p"
    }

    const val DEPORTES = "ESPN DEPORTES"

    fun keysOf(text: String): Set<String> {
        val n = normalize(text)
        if (n.isEmpty()) return emptySet()
        val hit = LinkedHashSet<String>()
        for ((key, aliases) in NETWORKS) {
            if (aliases.any { alias -> n == alias || n.startsWith("$alias ") || n.endsWith(" $alias") || " $alias " in " $n " }) {
                hit.add(key)
            }
        }
        // 2.0.18 fix: ESPN Deportes is its own network (never plain ESPN / ESPN2 / ESPNU)
        if (" deportes " in " $n ") {
            hit.remove("ESPN"); hit.remove("ESPN2"); hit.remove("ESPNU")
            if (" espn deportes " in " $n ") hit.add(DEPORTES)
        }
        // 2.0.18 fix: streaming-only overflow feeds never count as the linear ACCN / SECN / BTN
        if (" accnx " in " $n ") hit.remove("ACCN")
        if (" secn plus " in " $n " || " sec network plus " in " $n ") hit.remove("SECN")
        if (" btn plus " in " $n " || " big ten network plus " in " $n ") hit.remove("BTN")
        if ("ESPN2" in hit || "ESPNU" in hit) hit.remove("ESPN")
        if ("FS1" in hit || "FS2" in hit) hit.remove("FOX")
        if ("CBSSN" in hit) hit.remove("CBS")
        // News / business / weather spin-offs ("CBS News", "FOX Business", "MSNBC", ...) never carry a game
        if (hit.isNotEmpty() && isNewsSpinoff(n)) hit.removeAll(SPINOFF_NETWORKS)
        return hit
    }

    private val SPINOFF_NETWORKS = setOf("CBS", "NBC", "ABC", "FOX", "CW", "TBS", "TNT", "USA")
    private val NEWS_WORDS = setOf("news", "noticias", "newsmax", "newsnation", "cnn", "hln", "bloomberg", "accuweather", "business", "weather", "soul", "cbsn", "msnbc", "cnbc", "livenow")
    /** [n] is normalized (lowercase words). */
    internal fun isNewsSpinoff(n: String): Boolean {
        var st = 0
        while (st < n.length) {
            while (st < n.length && n[st] == ' ') st++
            var en = st
            while (en < n.length && n[en] != ' ') en++
            if (en > st) {
                val w = n.substring(st, en)
                if (w in NEWS_WORDS) return true
            }
            st = en
        }
        return false
    }

    /** Broadcast strings from a game's TV field (comma/slash separated). */
    fun broadcastKeys(tv: String): Set<String> {
        if (tv.isBlank()) return emptySet()
        val keys = LinkedHashSet<String>()
        for (part in tv.split(',', '/', ';', '|')) keys.addAll(keysOf(part))
        return keys
    }

    // 2.0.18 fix: per-channel memo. Matching asks for a channel's networks/tier once per guide hit and per
    // sort comparison; recomputing the regex normalization each time made 200 games x 4,500 channels take seconds.
    private class Memo(val keys: Set<String>?, val tier: Int)
    private val memo = java.util.concurrent.ConcurrentHashMap<String, Memo>()
    private fun memoKey(ch: Item) = ch.id + "\u0000" + ch.title + "\u0000" + ch.group

    fun channelKeys(ch: Item): Set<String> {
        val k = memoKey(ch)
        memo[k]?.keys?.let { return it }
        val v = keysOf(ch.title) + keysOf(ch.group)
        if (memo.size > 40_000) memo.clear()
        memo.compute(k) { _, old -> Memo(v, old?.tier ?: -1) }
        return v
    }

    /**
     * Channels that carry this game's listed networks. [localHints] (market name, city, call sign)
     * are preferred when several affiliates match (My Locals).
     */
    fun channelsFor(tv: String, live: List<Item>, localHints: List<String> = emptyList()): List<Item> {
        val hits = hitsFor(broadcastKeys(tv), live)
        return preferLocal(hits, localHints)
    }

    fun preferLocal(chs: List<Item>, localHints: List<String>): List<Item> {
        if (chs.size <= 1 || localHints.isEmpty()) return chs
        val toks = localHints.map { SportData.norm(it) }.filter { it.length >= 3 }
        if (toks.isEmpty()) return chs
        val local = chs.filter { ch ->
            val n = SportData.normCached(ch.title + " " + CategoryLabel.displayName(ch.group))
            toks.any { SportData.has(n, it) || n.contains(it) }
        }
        if (local.isEmpty()) return chs
        return local + chs.filter { it.id !in local.map { c -> c.id }.toSet() }
    }

    private val STREAMING_RE = Regex(
        """\b(espn\s*\+|espn\s+plus|espnplus|secn\s*\+|sec\s+network\s*\+|sec\s+network\s+plus|peacock|paramount\s*\+|paramount\s+plus|apple\s+tv\s*\+?|prime\s+video|amazon\s+prime|youtube\s+tv?|netflix|dazn|flosports)\b""",
        RegexOption.IGNORE_CASE
    )
    private val SPORT_SPECIFIC_KEYS = setOf("NFLN", "NBA TV", "MLB N", "NHL N", "SECN", "ACCN", "BTN", "LHN")
    private val SPORT_SPECIFIC_RE = Regex(
        """\b(nfl\s+network|nfln|nfl\s+redzone|red\s?zone|nba\s+tv|nbatv|nhl\s+network|nhln|mlb\s+network|mlbn|sec\s+network|secn|acc\s+network|accn|big\s+ten\s+network|btn|longhorn\s+network|lhn|golf\s+channel|tennis\s+channel)\b""",
        RegexOption.IGNORE_CASE
    )

    /** True when the channel itself is a streaming-only feed (ESPN+, Peacock, Prime Video, etc.). */
    /** True when a listed TV name (game's TV field) is a streaming-only service. */
    fun isStreamingText(text: String): Boolean {
        if (text.contains("espn+", ignoreCase = true) || text.contains("secn+", ignoreCase = true) ||
            text.contains("paramount+", ignoreCase = true) || text.contains("apple tv+", ignoreCase = true)) return true
        return STREAMING_RE.containsMatchIn(text)
    }

    fun isStreamingChannel(ch: Item): Boolean {
        val raw = ch.title + " " + CategoryLabel.displayName(ch.group)
        if (raw.contains("espn+", ignoreCase = true) || raw.contains("secn+", ignoreCase = true) ||
            raw.contains("paramount+", ignoreCase = true) || raw.contains("apple tv+", ignoreCase = true)) return true
        return STREAMING_RE.containsMatchIn(raw)
    }

    /**
     * Channel priority tier for every sport:
     * 0 = national linear broadcast (ESPN, CBS, NBC, FOX, ABC, TNT, TBS, FS1, TSN, ...),
     * 1 = sport-specific linear network (NFL Network, NBA TV, NHL Network, MLB Network, SEC Network, ...),
     * 2 = streaming-only feed (ESPN+, Peacock, Paramount+, Prime Video, ...).
     */
    fun channelTier(ch: Item): Int {
        val k = memoKey(ch)
        val hit = memo[k]?.tier ?: -1
        if (hit >= 0) return hit
        val v = computeTier(ch)
        if (memo.size > 40_000) memo.clear()
        memo.compute(k) { _, old -> Memo(old?.keys, v) }
        return v
    }

    private fun computeTier(ch: Item): Int {
        if (isStreamingChannel(ch)) return 2
        val keys = channelKeys(ch)
        if (keys.any { it in SPORT_SPECIFIC_KEYS } && keys.none { it !in SPORT_SPECIFIC_KEYS }) return 1
        val raw = ch.title + " " + CategoryLabel.displayName(ch.group)
        if (SPORT_SPECIFIC_RE.containsMatchIn(raw)) return 1
        return 0
    }

    /** NFL Network is a useful fallback for linear NFL games (skipped for streaming-only games like Prime Video). */
    fun extraNetworks(league: String, tv: String): Set<String> {
        val base = broadcastKeys(tv)
        val streamingOnly = tv.isNotBlank() && SportChannelMap.linearParts(tv).isEmpty()
        return when {
            league.equals("NFL", true) && !streamingOnly -> base + "NFLN"
            else -> base
        }
    }

    fun channelsForGame(league: String, tv: String, live: List<Item>, localHints: List<String> = emptyList()): List<Item> {
        val hits = hitsFor(extraNetworks(league, tv), live)
        val local = preferLocal(hits, localHints)
        // Sort by a tier computed once per channel (decorate), not on every comparison
        // Hundreds of out-of-market affiliates never need sorting: keep the national feeds, the user's local
        // affiliates and a few others (same limit SportWatch applies to the final list)
        var others = 0
        val slim = if (local.size <= 8) local else local.filter { ch ->
            if (!SportWatch.isAffiliateChannel(ch) || SportWatch.isLocalHintChannel(ch)) true else { others++; others <= 3 }
        }
        // One entry per distinct channel name (providers repeat the same feed many times), capped
        val seenNames = HashSet<String>()
        val uniq = slim.filter { seenNames.add(it.title.trim().lowercase() + "|" + it.group) }
        val capped = if (uniq.size > 40) uniq.sortedBy { if (SportWatch.isLocalHintChannel(it)) 0 else 1 }.take(40) else uniq
        return capped.map { it to channelTier(it) }.sortedBy { it.second }.map { it.first }
    }
}
