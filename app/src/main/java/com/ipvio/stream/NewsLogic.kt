package com.ipvio.stream

/**
 * MR TV 2 (2.0.7): News tab rules (pure, tested in News207Test). Channels are found by name: network families
 * (NBC, CNN, Fox), other news channels, the viewer's news history and the local stations of the saved Locals city.
 * Everything here is cheap string work on the channel list and runs off the main thread (see NewsScreen).
 */
object NewsLogic {
    /** One channel of a family. [net] = key of the matching headline source in [NewsFeeds] ("" = none). */
    class Member(val key: String, val label: String, val re: Regex, val net: String = "")
    class Family(val key: String, val label: String, val members: List<Member>)
    /** A member found in the playlist (best variant). */
    class Found(val member: Member, val ch: Item)
    /** A family card: the channels found (the local NBC station counts for NBC), in member order. */
    class FamilyCard(val family: Family, val channels: List<Found>)

    /** MR TV 2 (2.0.9): chips on a family card – up to 3 names, then "+N" for the rest (so nothing is cut off). */
    fun chipLabels(labels: List<String>, max: Int = 3): List<String> =
        if (labels.size <= max) labels else labels.take(max) + ("+" + (labels.size - max))

    private fun m(key: String, label: String, re: String, net: String = "") = Member(key, label, Regex("^(?:$re)$"), net)

    val NBC = Family("nbc", "NBC", listOf(
        m("nbcnow", "NBC News Now", """nbc news(?: now)?""", "nbc"),
        m("msnow", "MS NOW", """ms ?now|msnbc""", "nbc"),
        m("cnbc", "CNBC", """cnbc(?: usa)?""", "cnbc")
    ))
    val CNN = Family("cnn", "CNN", listOf(
        m("cnn", "CNN", """cnn(?: usa| us| news)?""", "cnn"),
        m("cnni", "CNN International", """cnn international|cnn intl?""", "cnn"),
        m("hln", "HLN", """hln|headline news|cnn headline news(?: hln)?""", "cnn"),
        m("cnnes", "CNN en Español", """cnn (?:en )?espa(?:n|ñ)ol""", "cnn")
    ))
    val FOX = Family("fox", "Fox", listOf(
        m("foxnews", "Fox News", """fox news(?: channel)?""", "fox"),
        m("foxbiz", "Fox Business", """fox business(?: network)?""", "foxbiz"),
        m("foxweather", "Fox Weather", """fox weather""", "fox")
    ))
    val FAMILIES = listOf(NBC, CNN, FOX)

    val OTHER = listOf(
        m("newsmax", "Newsmax", """newsmax(?: tv)?"""),
        m("newsnation", "NewsNation", """news ?nation""", "newsnation"),
        m("abcnews", "ABC News Live", """abc news(?: live)?""", "abc"),
        m("cbsnews", "CBS News 24/7", """cbs news(?: 24 7)?""", "cbs"),
        m("bloomberg", "Bloomberg", """bloomberg(?: tv| usa| television)?""", "bloomberg"),
        m("bbcnews", "BBC News", """bbc (?:world )?news""", "bbc"),
        m("weather", "Weather Channel", """(?:the )?weather channel"""),
        m("livenow", "LiveNOW from FOX", """livenow(?: from fox)?|live now from fox"""),
        m("scripps", "Scripps News", """scripps news|newsy"""),
        m("cspan", "C-SPAN", """c ?span(?: 1)?"""),
        m("oan", "One America News", """one america news(?: network)?|oan"""),
        m("cheddar", "Cheddar", """cheddar(?: news| business)?"""),
        m("euronews", "Euronews", """euronews""")
    )

    // ── names ──
    /** Leading provider tag: "USA - ", "|NA| ", "CAR-AMP| ", "[US] ", "US: ". */
    private val TAG = Regex("""^\s*[\[(|]?\s*([A-Za-z]{2,4})(?:-[A-Za-z]{2,4})?\s*[\])|:\-–]\s*""")
    private val QUALITY = Regex("""(?i)(?<![\p{L}0-9])(8k|4k|uhd|fhd|full\s?hd|hevc|h\.?26[45]|raw|sd|hd|lq|hq|\d{3,4}\s?p|\d{2}\s?fps|backup|bk|east|west)(?![\p{L}0-9])""")
    private val SUPERSCRIPT = Regex("""[\u1D2C-\u1D6A\u02B0-\u02FF]+""")
    private val SEP = Regex("""[^\p{L}0-9]+""")
    private val PAREN = Regex("""\([^)]*\)|\[[^]]*]""")

    /** (provider tag or null, normalized name): "USA - FOX NEWS CHANNEL HD" → ("USA", "fox news channel"). */
    fun split(title: String): Pair<String?, String> {
        var t = title
        var tag: String? = null
        repeat(2) {
            val mm = TAG.find(t) ?: return@repeat
            if (mm.range.last + 1 >= t.length) return@repeat
            if (tag == null) tag = mm.groupValues[1].uppercase()
            t = t.substring(mm.range.last + 1)
        }
        t = PAREN.replace(SUPERSCRIPT.replace(t, " "), " ")
        t = QUALITY.replace(t, " ")
        return tag to t.lowercase().replace(SEP, " ").trim()
    }

    /** Readable name without the provider tag and quality marks: "US: NBC 5 Chicago (WMAQ) HD" → "NBC 5 Chicago (WMAQ)". */
    fun shortName(title: String): String {
        var t = title
        repeat(2) { val mm = TAG.find(t); if (mm != null && mm.range.last + 1 < t.length) t = t.substring(mm.range.last + 1) }
        val s = QUALITY.replace(t, " ").replace(Regex("""\s+"""), " ").trim().trim('-', '|', '·').trim()
        return s.ifBlank { title.trim() }
    }

    private val US_TAGS = setOf("US", "USA", "NA")
    /** English feeds from neighbours, used only when the playlist has no US one for a channel. */
    private val EN_TAGS = setOf("CA", "CAR", "UK", "ENG", "EN", "NZ", "AU")

    /** 0 = US (tag US/USA or a US category, or no tag), 1 = other English feed, 2 = other country. */
    fun origin(ch: Item): Int {
        val (tag, _) = split(ch.title)
        val g = ch.group.uppercase()
        return when {
            tag in US_TAGS || g.contains("USA") || Regex("""(^|\W)US(\W|$)""").containsMatchIn(g) -> 0
            tag == null -> if (g.isBlank() || !Regex("""^\s*[\[(|#]*\s*[A-Z]{2,4}\s*[\])|:\-]""").containsMatchIn(g)) 0 else 2
            tag in EN_TAGS -> 1
            else -> 2
        }
    }

    /**
     * Best variant among channels of one member: US feed first, then not marked as broken, then picture: HD/FHD
     * first (light on the box), 4K last – on the low memory tier never above HD if anything else exists.
     */
    fun best(cands: List<Item>, lowMem: Boolean, dead: (Item) -> Boolean = { false }): Item? {
        if (cands.isEmpty()) return null
        fun pic(i: Item): Int = when (LiveBundleLogic.rank(i.title, i.quality)) {
            // normal: FHD, HD, unmarked, 4K, SD, 8K · low memory tier: FHD, HD, unmarked, SD, then 4K/8K
            5 -> 0; 4 -> 1; 3 -> 2; 7 -> if (lowMem) 9 else 3; 2 -> 4; else -> if (lowMem) 10 else 5
        }
        return cands.minWithOrNull(compareBy<Item>({ origin(it) }, { if (dead(it)) 1 else 0 }, { pic(it) }))
    }

    /** Members found in [live] (one best channel each, in member order). Channels of other countries never count. */
    fun resolve(members: List<Member>, live: List<Item>, lowMem: Boolean = false, dead: (Item) -> Boolean = { false }): List<Found> {
        val byMember = HashMap<String, ArrayList<Item>>()
        for (ch in live) {
            if (ch.kind != Kind.LIVE) continue
            val name = split(ch.title).second
            val mem = members.firstOrNull { it.re.matches(name) } ?: continue
            byMember.getOrPut(mem.key) { ArrayList() }.add(ch)
        }
        return members.mapNotNull { mem ->
            val c = byMember[mem.key].orEmpty().filter { origin(it) < 2 }
            val us = c.filter { origin(it) == 0 }
            best(us.ifEmpty { c }, lowMem, dead)?.let { Found(mem, it) }
        }
    }

    private val HINTS = listOf("news", "cnn", "msnbc", "ms now", "msnow", "cnbc", "fox", "hln", "headline", "bloomberg", "weather",
        "span", "oan", "one america", "cheddar", "nation", "newsy", "scripps", "livenow", "live now", "euronews", "bbc", "abc", "cbs", "nbc")

    /** Cheap pre-filter (plain substring checks) so the name rules run on a few hundred channels, not on 30 000. */
    fun candidates(live: List<Item>): List<Item> = live.filter { ch ->
        ch.kind == Kind.LIVE && ch.title.lowercase().let { t -> HINTS.any { t.contains(it) } }
    }

    /** Network family cards; [localNbc] (the saved city's NBC station) joins NBC. Families without channels are left out. */
    fun families(live: List<Item>, localNbc: Item?, lowMem: Boolean = false, dead: (Item) -> Boolean = { false }): List<FamilyCard> =
        FAMILIES.mapNotNull { f ->
            val found = resolve(f.members, live, lowMem, dead).toMutableList()
            if (f === NBC && localNbc != null) found.add(Found(Member("nbclocal", shortName(localNbc.title), Regex("^$"), "nbc"), localNbc))
            if (found.isEmpty()) null else FamilyCard(f, found)
        }

    private val NEWS_WORD = Regex("""(^| )(news|noticias|nachrichten)( |$)""")

    /** Is this live channel a news channel (for "Continue watching": your news channels)? */
    fun isNews(ch: Item): Boolean {
        if (ch.kind != Kind.LIVE) return false
        val n = split(ch.title).second
        return (FAMILIES.flatMap { it.members } + OTHER).any { it.re.matches(n) } || NEWS_WORD.containsMatchIn(n) ||
            Regex("""\bNEWS\b""").containsMatchIn(ch.group.uppercase())
    }

    /** The viewer's recently watched news channels (history order), at most [max]. */
    fun continueWatching(history: List<String>, live: List<Item>, max: Int = 10): List<Item> {
        val byId = live.associateBy { it.id }
        return history.asSequence().mapNotNull { byId[it] }.filter { isNews(it) }.distinctBy { split(it.title).second }.take(max).toList()
    }

    /** How often the viewer watched each headline source's channels (from the history, newest counts most). */
    fun affinity(history: List<String>, live: List<Item>): Map<String, Int> {
        val byId = live.associateBy { it.id }
        val all = FAMILIES.flatMap { it.members } + OTHER
        val out = HashMap<String, Int>()
        history.take(200).forEachIndexed { i, id ->
            val ch = byId[id] ?: return@forEachIndexed
            val n = split(ch.title).second
            val mem = all.firstOrNull { it.re.matches(n) } ?: return@forEachIndexed
            if (mem.net.isNotEmpty()) out[mem.net] = (out[mem.net] ?: 0) + (200 - i)
        }
        return out
    }

    /** The channel to watch for a headline source: the first found member with that source. */
    fun channelFor(net: String, found: List<Found>): Found? = found.firstOrNull { it.member.net == net }
}
