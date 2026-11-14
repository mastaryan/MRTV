package com.ipvio.stream

import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * MR TV 2 (2.0.7): "Top stories" of the News tab from public RSS feeds of the networks. Fetched only while the News tab
 * is open (never at app start), on a background thread with short timeouts and a size cap, cached for a few hours
 * (memory + a small file). Any failure just leaves the row out.
 */
object NewsFeeds {
    class Source(val net: String, val label: String, val url: String, val stripSuffix: String = "")
    class Story(val net: String, val source: String, val title: String, val pubSec: Long)

    /** Public feeds (CNN has no working RSS any more: its headlines come through Google News, site:cnn.com). */
    val SOURCES = listOf(
        Source("fox", "Fox News", "https://moxie.foxnews.com/google-publisher/latest.xml"),
        Source("cnn", "CNN", "https://news.google.com/rss/search?q=site:cnn.com+when:1d&hl=en-US&gl=US&ceid=US:en", " - CNN"),
        Source("nbc", "NBC News", "https://feeds.nbcnews.com/nbcnews/public/news"),
        Source("abc", "ABC News", "https://feeds.abcnews.com/abcnews/topstories"),
        Source("cbs", "CBS News", "https://www.cbsnews.com/latest/rss/main"),
        Source("foxbiz", "Fox Business", "https://moxie.foxbusiness.com/google-publisher/latest.xml"),
        Source("cnbc", "CNBC", "https://www.cnbc.com/id/100003114/device/rss/rss.html"),
        Source("newsnation", "NewsNation", "https://www.newsnationnow.com/feed/"),
        Source("bloomberg", "Bloomberg", "https://feeds.bloomberg.com/markets/news.rss"),
        Source("bbc", "BBC News", "https://feeds.bbci.co.uk/news/rss.xml")
    )

    const val CACHE_MS = 3 * 3600_000L
    const val CONNECT_MS = 5_000
    const val READ_MS = 6_000
    const val MAX_BYTES = 400_000
    /** Breaking ticker: headlines of the last hour. */
    const val TICKER_SEC = 3600L

    // ── parsing (pure) ──
    private val ITEM = Regex("""(?s)<item\b[^>]*>(.*?)</item>""")
    private val TITLE = Regex("""(?s)<title\b[^>]*>(.*?)</title>""")
    private val PUB = Regex("""(?s)<pubDate\b[^>]*>(.*?)</pubDate>""")
    private val CDATA = Regex("""(?s)<!\[CDATA\[(.*?)]]>""")
    private val TAGS = Regex("""<[^>]+>""")
    private val SPACES = Regex("""\s+""")

    private val NUM = Regex("&#(x[0-9a-fA-F]{1,6}|[0-9]{1,7});")
    private fun numeric(s: String): String = NUM.replace(s) { m ->
        val v = m.groupValues[1]
        val cp = runCatching { if (v[0] == 'x') v.substring(1).toInt(16) else v.toInt() }.getOrNull()
        if (cp != null && cp in 1..0x10FFFF && cp !in 0xD800..0xDFFF) String(Character.toChars(cp)) else m.value
    }
    private fun named(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&nbsp;", " ")
    /** Entities, including the double-escaped ones some feeds send ("&amp;#039;" → "'"). */
    internal fun unescape(s: String): String = named(numeric(named(numeric(s)).replace("&amp;", "&")))

    private fun text(raw: String): String = SPACES.replace(TAGS.replace(unescape(CDATA.replace(raw) { it.groupValues[1] }), " "), " ").trim()

    private val RFC822 = listOf("EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz", "EEE, dd MMM yyyy HH:mm Z", "EEE, dd MMM yyyy HH:mm zzz", "dd MMM yyyy HH:mm:ss Z")

    /** RSS date → epoch seconds (0 = unknown). */
    fun pubDate(s: String): Long {
        val t = s.trim()
        for (p in RFC822) runCatching { return SimpleDateFormat(p, Locale.US).parse(t)!!.time / 1000 }
        return 0L
    }

    /** Up to [max] stories of one feed, newest first. */
    fun parse(xml: String, src: Source, max: Int): List<Story> {
        val out = ArrayList<Story>()
        for (m in ITEM.findAll(xml)) {
            val body = m.groupValues[1]
            var title = TITLE.find(body)?.groupValues?.get(1)?.let { text(it) }.orEmpty()
            if (src.stripSuffix.isNotEmpty() && title.endsWith(src.stripSuffix)) title = title.removeSuffix(src.stripSuffix).trim()
            if (title.length < 8) continue
            out.add(Story(src.net, src.label, title, PUB.find(body)?.groupValues?.get(1)?.let { pubDate(text(it)) } ?: 0L))
            if (out.size >= max * 3) break
        }
        return out.sortedByDescending { it.pubSec }.distinctBy { it.title.lowercase() }.take(max)
    }

    /**
     * Sources to fetch: the ones the viewer watches first ([affinity]), then the default order; only sources whose
     * channel is in the playlist ([have]) unless that leaves fewer than three. Low memory tier: three feeds only.
     */
    fun order(affinity: Map<String, Int>, have: Set<String>, lowMem: Boolean): List<Source> {
        val ranked = SOURCES.withIndex().sortedWith(compareBy({ -(affinity[it.value.net] ?: 0) }, { it.index })).map { it.value }
        val withCh = ranked.filter { it.net in have }
        val list = if (withCh.size >= 3) withCh + ranked.filter { it.net !in have } else ranked
        return list.take(if (lowMem) 3 else 6)
    }

    /** Top stories: round-robin over the sources in [order] (each source's newest first), at most [max]. */
    fun mix(bySource: Map<String, List<Story>>, order: List<Source>, max: Int): List<Story> {
        val lists = order.mapNotNull { bySource[it.net]?.takeIf { l -> l.isNotEmpty() } }
        val out = ArrayList<Story>()
        var i = 0
        while (out.size < max && lists.any { it.size > i }) {
            for (l in lists) if (i < l.size && out.size < max) out.add(l[i])
            i++
        }
        return out
    }

    /** "12 min ago", "3 hr ago" (0 = unknown → ""). */
    fun ago(pubSec: Long, nowSec: Long): String {
        if (pubSec <= 0) return ""
        val d = (nowSec - pubSec).coerceAtLeast(0)
        return when {
            // German source texts, translated by the dictionary like every UI text ("vor 12 Min." -> "12 min ago")
            d < 60 -> "gerade eben"
            d < 3600 -> "vor ${d / 60} Min."
            d < 86400 -> "vor ${d / 3600} Std."
            else -> "vor ${d / 86400} Tg."
        }
    }

    /** Ticker: the newest headlines of the last hour (or the newest few when none is that fresh). */
    fun ticker(stories: List<Story>, nowSec: Long): List<Story> {
        val fresh = stories.filter { it.pubSec > 0 && nowSec - it.pubSec <= TICKER_SEC }.sortedByDescending { it.pubSec }
        return fresh.ifEmpty { stories.sortedByDescending { it.pubSec }.take(5) }.take(8)
    }

    // ── fetching & cache ──
    private class Entry(val at: Long, val stories: List<Story>)
    private val mem = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    private val failed = java.util.concurrent.ConcurrentHashMap<String, Long>()
    const val RETRY_MS = 15 * 60_000L
    @Volatile var cacheDir: java.io.File? = null
    /** Replaceable for tests (no network in unit tests). */
    @Volatile var fetcher: (String) -> String? = ::download

    fun download(url: String): String? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = CONNECT_MS; c.readTimeout = READ_MS
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MRTV2")
        try {
            if (c.responseCode !in 200..299) return@runCatching null
            c.inputStream.use { ins ->
                val buf = java.io.ByteArrayOutputStream()
                val b = ByteArray(16 * 1024)
                while (buf.size() < MAX_BYTES) { val n = ins.read(b); if (n < 0) break; buf.write(b, 0, n) }
                buf.toString("UTF-8")
            }
        } finally { c.disconnect() }
    }.getOrNull()

    /** Younger than [max]; a time in the future (clock changed) counts as old, so nothing sticks forever. */
    private fun fresh(at: Long, now: Long, max: Long) = now - at in 0 until max

    private fun file(net: String) = cacheDir?.let { java.io.File(it, "news_$net.txt") }

    private fun readFile(net: String, now: Long): Entry? = runCatching {
        val f = file(net)?.takeIf { it.exists() && fresh(it.lastModified(), now, CACHE_MS) } ?: return null
        val src = SOURCES.first { it.net == net }
        Entry(f.lastModified(), f.readLines().mapNotNull { l -> val p = l.split('\t'); if (p.size == 2) Story(net, src.label, unescape(p[1]), p[0].toLongOrNull() ?: 0L) else null })
    }.getOrNull()

    private fun writeFile(net: String, l: List<Story>) {
        runCatching { file(net)?.writeText(l.joinToString("\n") { it.pubSec.toString() + "\t" + it.title.replace('\t', ' ').replace('\n', ' ') }) }
    }

    /** Stories of one source: cache (memory, then file) if younger than [CACHE_MS], else the network. Blocking: call off the main thread. */
    fun stories(src: Source, max: Int, now: Long = System.currentTimeMillis()): List<Story> {
        mem[src.net]?.let { if (fresh(it.at, now, CACHE_MS)) return it.stories.take(max) }
        readFile(src.net, now)?.let { mem[src.net] = it; return it.stories.take(max) }
        failed[src.net]?.let { if (fresh(it, now, RETRY_MS)) return emptyList() }
        val l = fetcher(src.url)?.let { parse(it, src, 6) }.orEmpty()
        if (l.isNotEmpty()) { failed.remove(src.net); mem[src.net] = Entry(now, l); writeFile(src.net, l) }
        else failed[src.net] = now   // feed down or changed: try again in a while, not on every visit
        return l.take(max)
    }

    internal fun clearForTest() { mem.clear(); failed.clear() }
}
