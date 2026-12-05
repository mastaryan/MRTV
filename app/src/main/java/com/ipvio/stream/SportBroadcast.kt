package com.ipvio.stream

/**
 * Maps a game's TV broadcast (CBS, SEC Network, ESPN2, …) to channels in the playlist,
 * including regional affiliates and prefixed/suffixed names ("SP - SEC NETWORK HD",
 * "USA CBS New York", "CBS (WCBS) New York").
 */
object SportBroadcast {
    /** Network key → channels, built once per playlist so rows never scan 20,000 names. */
    @Volatile private var idxSig = 0
    @Volatile private var byNet: Map<String, List<Item>> = emptyMap()

    fun prewarm(live: List<Item>) { index(live) }

    fun clear() { byNet = emptyMap(); idxSig = 0 }

    internal fun size(): Int = byNet.size

    @Synchronized fun index(live: List<Item>): Map<String, List<Item>> {
        val sig = System.identityHashCode(live) * 31 + live.size
        if (sig == idxSig && byNet.isNotEmpty()) return byNet
        val m = HashMap<String, ArrayList<Item>>()
        for (ch in live) for (k in channelKeys(ch)) m.getOrPut(k) { ArrayList() }.add(ch)
        byNet = m
        idxSig = sig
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
        "NHL N" to setOf("nhl network", "nhl net", "nhln")
    )

    fun normalize(s: String): String {
        var t = s.replace('\u00a0', ' ').trim()
        t = TAG.replaceFirst(t, "").trim()
        t = PREFIX.replaceFirst(t, "").trim()
        t = CALLSIGN.replace(t, " ")
        t = QUALITY.replace(t, " ")
        t = PUNCT.replace(t, " ").let { SPACES.replace(it, " ") }.trim()
        return SportData.norm(t)
    }

    fun keysOf(text: String): Set<String> {
        val n = normalize(text)
        if (n.isEmpty()) return emptySet()
        val hit = LinkedHashSet<String>()
        for ((key, aliases) in NETWORKS) {
            if (aliases.any { alias -> n == alias || n.startsWith("$alias ") || n.endsWith(" $alias") || " $alias " in " $n " }) {
                hit.add(key)
            }
        }
        if ("ESPN2" in hit || "ESPNU" in hit) hit.remove("ESPN")
        if ("FS1" in hit || "FS2" in hit) hit.remove("FOX")
        if ("CBSSN" in hit) hit.remove("CBS")
        return hit
    }

    /** Broadcast strings from a game's TV field (comma/slash separated). */
    fun broadcastKeys(tv: String): Set<String> {
        if (tv.isBlank()) return emptySet()
        val keys = LinkedHashSet<String>()
        for (part in tv.split(',', '/', ';', '|')) keys.addAll(keysOf(part))
        return keys
    }

    fun channelKeys(ch: Item): Set<String> = keysOf(ch.title) + keysOf(ch.group)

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

    /** NFL Network is a useful fallback for any NFL game. */
    fun extraNetworks(league: String, tv: String): Set<String> {
        val base = broadcastKeys(tv)
        return when {
            league.equals("NFL", true) -> base + "NFLN"
            else -> base
        }
    }

    fun channelsForGame(league: String, tv: String, live: List<Item>, localHints: List<String> = emptyList()): List<Item> {
        val hits = hitsFor(extraNetworks(league, tv), live)
        return preferLocal(hits, localHints)
    }
}
