package com.ipvio.stream

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * GitHub-sourced fallback map for Sports game-to-channel matching: team aliases, extra network
 * name patterns, and league/broadcaster routes used when the TV guide is missing or ambiguous.
 * Bundled in assets, then refreshed from the MRTV repo (cached, at most every 12 hours).
 */
object SportChannelMap {
    const val SCHEMA = "mrtv.sport-channels/1"
    const val ASSET = "mrtv2-sport-channels.json"
    private const val CACHE = "mrtv2-sport-channels.json"
    const val REMOTE_URL = "https://raw.githubusercontent.com/mastaryan/MRTV/locals-dma/app/src/main/assets/mrtv2-sport-channels.json"
    private const val REFRESH_MS = 12 * 3600_000L

    class Network(val id: String, val names: List<String>, val patterns: List<String>)
    class Route(val league: String, val broadcast: String, val prefer: List<String>, val avoid: List<String>)
    class Model(
        val version: Int,
        val networks: List<Network>,
        /** Normalized name or alias → all names in that alias group (including itself). */
        val aliases: Map<String, List<String>>,
        val routes: List<Route>,
        val streaming: Set<String>
    )

    @Volatile private var model: Model = emptyModel()
    @Volatile private var refreshing = false

    fun current(): Model = model
    fun use(m: Model) { model = m }
    fun resetForTest() { model = emptyModel(); refreshing = false }

    fun emptyModel() = Model(0, emptyList(), emptyMap(), emptyList(), emptySet())

    fun parse(json: String): Model {
        val o = JSONObject(json)
        val schema = o.optString("schema")
        if (schema.isNotEmpty() && schema != SCHEMA) throw IllegalArgumentException("schema must be $SCHEMA")
        val version = o.optInt("version", 0)
        val networks = ArrayList<Network>()
        o.optJSONArray("networks")?.let { a ->
            for (i in 0 until a.length()) {
                val n = a.optJSONObject(i) ?: continue
                val id = n.optString("id").trim()
                if (id.isEmpty()) continue
                networks.add(Network(id, strs(n, "names"), strs(n, "patterns").map { SportData.norm(it) }.filter { it.isNotEmpty() }))
            }
        }
        val aliases = HashMap<String, List<String>>()
        o.optJSONArray("aliases")?.let { a ->
            for (i in 0 until a.length()) {
                val n = a.optJSONObject(i) ?: continue
                val group = (strs(n, "names") + strs(n, "also")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                if (group.isEmpty()) continue
                for (name in group) {
                    val k = SportData.norm(name)
                    if (k.isNotEmpty()) aliases[k] = group
                }
            }
        }
        val routes = ArrayList<Route>()
        o.optJSONArray("routes")?.let { a ->
            for (i in 0 until a.length()) {
                val n = a.optJSONObject(i) ?: continue
                val league = n.optString("league").trim()
                val broadcast = n.optString("broadcast").trim()
                if (league.isEmpty() && broadcast.isEmpty()) continue
                routes.add(Route(league, broadcast, strs(n, "prefer").map { SportData.norm(it) }, strs(n, "avoid").map { SportData.norm(it) }))
            }
        }
        val streaming = HashSet<String>()
        o.optJSONArray("streaming")?.let { a ->
            for (i in 0 until a.length()) streaming.add(streamNorm(a.optString(i)))
        }
        return Model(version, networks, aliases, routes, streaming)
    }

    private fun strs(o: JSONObject, k: String): List<String> {
        val a = o.optJSONArray(k) ?: return emptyList()
        return (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotEmpty() }
    }

    fun init(c: Context) {
        if (model.version <= 0) synchronized(this) {
            if (model.version <= 0) {
                val bundled = runCatching { c.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) } }.mapCatching { parse(it) }.getOrNull()
                val cached = runCatching { File(c.filesDir, CACHE).takeIf { it.exists() }?.readText() }.getOrNull()?.let { runCatching { parse(it) }.getOrNull() }
                val m = listOfNotNull(bundled, cached).maxByOrNull { it.version }
                if (m != null) use(m)
            }
        }
        refresh(c.applicationContext)
    }

    private fun refresh(app: Context) {
        if (refreshing) return
        val f = File(app.filesDir, CACHE)
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < REFRESH_MS) return
        refreshing = true
        Thread {
            try {
                val req = okhttp3.Request.Builder().url(REMOTE_URL).header("User-Agent", Rebrand.USER_AGENT).build()
                val body = Net.withTimeouts(8, 15).newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                if (body != null) {
                    val m = parse(body)
                    if (m.aliases.isNotEmpty() || m.networks.isNotEmpty()) {
                        f.writeText(body)
                        if (m.version >= model.version) use(m)
                    }
                } else if (f.exists()) f.setLastModified(System.currentTimeMillis())
            } catch (_: Throwable) {
            } finally { refreshing = false }
        }.apply { isDaemon = true; name = "mrtv-sport-map" }.start()
    }

    /** Other official or short names for this team name (including the name itself when known). */
    fun aliasesOf(name: String): List<String> {
        val k = SportData.norm(name)
        if (k.isEmpty()) return emptyList()
        return model.aliases[k].orEmpty()
    }

    private fun streamNorm(s: String): String =
        s.lowercase().replace(Regex("[^a-z0-9+]+"), " ").replace(Regex("\\s+"), " ").trim()

    /** 2.0.18 fix: streaming-only college overflow feeds (ACCNX, SECN+, BTN+) are NOT the linear ACCN / SECN / BTN. */
    private val OVERFLOW = Regex("""^(accnx|accn extra|acc network extra|secn\s*\+|secn plus|sec network\s*\+|sec network plus|btn\s*\+|btn plus|big ten\s*\+|big ten network\s*\+|big ten network plus)(\s.*)?$""")

    fun isOverflowName(part: String): Boolean = OVERFLOW.matches(streamNorm(part))

    fun isStreamingName(part: String): Boolean {
        val n = streamNorm(part)
        if (n.isEmpty()) return false
        if (isOverflowName(part)) return true
        return n in model.streaming || model.streaming.any { it.isNotEmpty() && (n == it || n.startsWith("$it ") || n.endsWith(" $it") || " $it " in " $n ") }
    }

    /** Broadcast parts that refer to a linear TV network (ESPN+ / Peacock-style names dropped). */
    fun linearParts(tv: String): List<String> {
        if (tv.isBlank()) return emptyList()
        return tv.split(',', '/', ';', '|').map { it.trim() }.filter { it.isNotEmpty() && !isStreamingName(it) }
    }

    private fun routesFor(league: String, tv: String): List<Route> {
        if (model.routes.isEmpty()) return emptyList()
        val tvn = SportData.norm(tv)
        return model.routes.filter { r ->
            (r.league.isEmpty() || r.league.equals(league, true)) &&
                (r.broadcast.isEmpty() || tvn.contains(SportData.norm(r.broadcast)))
        }
    }

    fun hasRoute(league: String, tv: String): Boolean = routesFor(league, tv).isNotEmpty()

    /** Pattern → channels, built once per playlist so a game row never walks 20,000 names. */
    @Volatile private var idxSig = 0
    @Volatile private var byPat: Map<String, List<Item>> = emptyMap()

    fun prewarm(live: List<Item>) { index(live) }

    @Synchronized fun index(live: List<Item>): Map<String, List<Item>> {
        val sig = System.identityHashCode(live) * 31 + live.size
        if (sig == idxSig && idxBuilt) return byPat
        val pats = LinkedHashSet<String>()
        for (n in model.networks) pats.addAll(n.patterns)
        for (r in model.routes) { pats.addAll(r.prefer); pats.addAll(r.avoid) }
        val m = HashMap<String, ArrayList<Item>>()
        if (pats.isNotEmpty()) {
            for (ch in live) {
                val n = SportData.normCached(ch.title)
                if (n.isEmpty()) continue
                for (p in pats) {
                    if (p.isNotEmpty() && wordContains(n, p)) {
                        m.getOrPut(p) { ArrayList() }.add(ch)
                    }
                }
            }
        }
        byPat = m
        idxSig = sig
        idxBuilt = true
        return m
    }

    @Volatile private var idxBuilt = false

    /** Same as n == p || n starts/ends with p as a word || " p " inside n, without building padded strings. */
    private fun wordContains(n: String, p: String): Boolean {
        var i = n.indexOf(p)
        while (i >= 0) {
            val e = i + p.length
            if ((i == 0 || n[i - 1] == ' ') && (e == n.length || n[e] == ' ')) return true
            i = n.indexOf(p, i + 1)
        }
        return false
    }

    fun clearIndex() { synchronized(this) { byPat = emptyMap(); idxSig = 0; idxBuilt = false } }

    private fun hitsFor(patterns: Set<String>, live: List<Item>): List<Item> {
        if (patterns.isEmpty()) return emptyList()
        val idx = index(live)
        val out = ArrayList<Item>()
        val seen = HashSet<String>()
        for (p in patterns) for (ch in idx[p].orEmpty()) if (seen.add(ch.id)) out.add(ch)
        return out
    }

    /**
     * Channels suggested by the map's prefer patterns for this league and broadcast string.
     * Avoid-patterns are dropped when at least one preferred channel remains.
     * Lookups use the one-time pattern index.
     */
    fun channelsFor(league: String, tv: String, live: List<Item>, localHints: List<String> = emptyList()): List<Item> {
        val routes = routesFor(league, tv)
        val patterns = LinkedHashSet<String>()
        val avoid = HashSet<String>()
        for (r in routes) { patterns.addAll(r.prefer); avoid.addAll(r.avoid) }
        if (tv.isNotBlank()) {
            for (part in linearParts(tv)) {
                val n = SportData.norm(part)
                for (net in model.networks) {
                    if (net.patterns.any { it == n || n.contains(it) } || net.names.any { SportData.norm(it) == n }) {
                        patterns.addAll(net.patterns)
                    }
                }
                if (n.isNotEmpty()) patterns.add(n)
            }
        }
        if (patterns.isEmpty()) return emptyList()
        val hits = hitsFor(patterns, live)
        val kept = if (avoid.isEmpty() || hits.size <= 1) hits else {
            val bad = hitsFor(avoid, live).map { it.id }.toHashSet()
            val ok = hits.filter { it.id !in bad }
            if (ok.isEmpty()) hits else ok
        }
        // news / business / weather spin-offs ("CBS News", "FOX Business") are never the game's broadcast
        return SportBroadcast.preferLocal(kept.filter { !SportBroadcast.isNewsSpinoff(SportBroadcast.normalize(it.title)) }, localHints)
    }
}
