package com.ipvio.stream

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Watch Live: connects an ESPN event with the channels of your playlist. ESPN delivers no streams; the channel comes only from
 * your own channel list, in this order:
 *  1. chosen by hand ("Assign channel", [SportFix]),
 *  2. TV guide (primary): a show on one of your channels in the game's time window whose title names both teams
 *     (or the race / tournament), from the one-time [SportEpgIndex] — not a per-row scan and not the capped "what's on" list,
 *  3. TV network: the event's linear broadcaster (CBS, SEC Network, ESPN2, …) via the [SportBroadcast] index;
 *     the user's My Locals market is preferred when several match. Streaming-only names (ESPN+, Peacock) are not mapped to linear ESPN/NBC,
 *  4. GitHub channel map: aliases and preferred patterns when the guide is missing or several networks still tie,
 *  5. channel name: a live event channel that names both teams and is still timely (stale names are kept only as a low-confidence fallback),
 *  6. team channel: a league-category channel named after one of the two teams, last for autoplay.
 * Dead links are kept in the list but never auto-started. No URL is ever built; playing uses the normal player.
 */
object SportWatch {
    /** [why]: 0 = chosen by hand, 1 = TV guide, 2 = channel name, 3 = team channel, 4 = TV network, 5 = channel map. [show] = matching show title. [conf] = 0–100, higher wins. */
    class Hit(val ch: Item, val why: Int, val show: String, val conf: Int = 0)

    /** Sports shows from the TV guide (now and the next 48 h), computed by the hub once a minute. */
    @Volatile var slots: List<SportLogic.Slot> = emptyList()
        private set
    var version by mutableIntStateOf(0)
        private set

    fun setSlots(s: List<SportLogic.Slot>) { slots = s; onMain { version++ } }

    /**
     * Compose state is only written on the main thread. The matcher and the indexes run on Dispatchers.Default; a version
     * bump from there raced the composition snapshot (IllegalStateException "Reading a state that was created after the
     * snapshot was taken"), so the bump is posted to the main looper once the cache is filled.
     */
    private fun onMain(block: () -> Unit) = MainThread.post(block)

    /** Timing log for adb logcat -s MRTV_PERF: counts and milliseconds only, never names, URLs or accounts. */
    internal fun perf(msg: String) { runCatching { android.util.Log.i("MRTV_PERF", msg) } }

    /** Creates the Compose states on the main thread at app start (an object first touched on a worker thread creates them there). */
    fun init() { matchVersion; version }

    private val RACE = Regex("""formel\s?1|formula\s?1|\bf1\b|grand\s?prix""", RegexOption.IGNORE_CASE)
    private val GOLF = Regex("""\bgolf\b|\bpga\b""", RegexOption.IGNORE_CASE)
    private val UFC = Regex("""\bufc\b""", RegexOption.IGNORE_CASE)

    /** Does a show text belong to this event? */
    fun showMatches(g: SportData.Game, text: String): Boolean = when (SportData.kindOf(g)) {
        SportData.KIND_RACE -> RACE.containsMatchIn(text)
        SportData.KIND_GOLF -> GOLF.containsMatchIn(text)
        SportData.KIND_FIGHT -> UFC.containsMatchIn(text) || SportData.matches(g, text)
        else -> SportData.matches(g, text)
    }

    private val cache = HashMap<String, Pair<Int, List<Hit>>>()

    // Event channels ("DAZN 3: Arsenal – Spurs") are sports channels: matching names only there keeps big playlists fast
    private var sportSig = 0
    private var sportBuilt = false
    private var sportList: List<Item> = emptyList()
    private fun sportChannels(live: List<Item>): List<Item> {
        val sig = System.identityHashCode(live) * 31 + live.size * 31 + HiddenFeeds.version
        synchronized(this) {
            if (sig != sportSig || !sportBuilt) {
                val list = HiddenFeeds.visible(live.filter { SportLogic.isSportChannel(it) })
                for (ch in list) SportData.normCached(ch.title)
                sportList = list
                sportSig = sig
                sportBuilt = true
            }
            return sportList
        }
    }

    /**
     * Prepares sports-channel list and the TV-network index (otherwise the first Sports row
     * would scan the whole playlist on the main thread).
     */
    fun prewarm(live: List<Item>, progs: ((Item) -> List<EpgEntry>)? = null, nowSec: Long = System.currentTimeMillis() / 1000) {
        val t0 = System.nanoTime()
        // Fast path: same channel list, guide snapshot, hidden feeds and time bucket as the last prewarm
        val ps = prewarmSig(live, progs != null, nowSec)
        if (ps == lastPrewarmSig) return
        fun ms(t: Long) = (System.nanoTime() - t) / 1_000_000
        var t = System.nanoTime()
        sportChannels(live)
        val sportMs = ms(t); t = System.nanoTime()
        SportBroadcast.prewarm(live)
        val bcastMs = ms(t); t = System.nanoTime()
        SportChannelMap.prewarm(live)
        val mapMs = ms(t); t = System.nanoTime()
        var epgMs = 0L; var flagsMs = 0L
        if (progs != null) {
            SportEpgIndex.prewarm(live, progs, nowSec)
            epgMs = ms(t); t = System.nanoTime()
            LiveFlags.prewarm(live, progs, nowSec)
            flagsMs = ms(t)
        }
        // store the signature as it is AFTER the guide index was built (building it bumps contentVersion)
        lastPrewarmSig = prewarmSig(live, progs != null, nowSec)
        if (progs != null) perf("prewarm ch=" + live.size + " sportMs=" + sportMs + " bcastMs=" + bcastMs + " mapMs=" + mapMs +
            " epgMs=" + epgMs + " flagsMs=" + flagsMs + " epg=" + SportEpgIndex.size() + " ms=" + ms(t0))
    }

    @Volatile private var lastPrewarmSig = 0L
    @Volatile private var lastMatchSig = 0L

    private fun epgStamp(): Int = Xmltv.channelCount * 31 + SportEpgIndex.contentVersion

    private fun prewarmSig(live: List<Item>, withEpg: Boolean, nowSec: Long): Long {
        var h = System.identityHashCode(live).toLong() * 1_000_003L + live.size
        h = h * 31 + HiddenFeeds.version
        h = h * 31 + DeadLinks.version
        h = h * 31 + SportChannelMap.current().version
        if (withEpg) { h = h * 31 + epgStamp(); h = h * 31 + (nowSec / 300) } else h = h * 31 + 7
        return h * 2 + (if (withEpg) 1 else 0)
    }

    fun clearIndexes() {
        lastPrewarmSig = 0L; lastMatchSig = 0L
        synchronized(cache) { cache.clear() }
        SportEpgIndex.clear()
        SportChannelMap.clearIndex()
        SportBroadcast.clear()
        LiveFlags.clear()
    }

    /** Bumps when [matchAll] fills the per-game cache, so rows can recompose from lookups only. */
    var matchVersion by mutableIntStateOf(0)
        private set

    /** True if this game has already been matched at least once in this session. */
    fun isMatched(g: SportData.Game): Boolean = synchronized(cache) { cache.containsKey(g.key) }

    /** Initialize My Locals hints at startup so Sports matching uses them before Live TV opens. */
    fun initLocalHints(ctx: android.content.Context) {
        runCatching {
            com.ipvio.stream.locals.LocalsFeature.init(ctx)
            if (!com.ipvio.stream.locals.LocalsFeature.enabled) return
            com.ipvio.stream.locals.LocalsStore.init(ctx)
            val catalog = com.ipvio.stream.locals.DmaCatalog.get(ctx)
            val hints = ArrayList<String>()
            fun add(m: com.ipvio.stream.locals.Market?) {
                if (m == null) return
                hints.addAll(hintsOf(m.name, m.cities, m.stations.map { it.call }))
            }
            add(catalog.market(com.ipvio.stream.locals.LocalsStore.myMarket))
            com.ipvio.stream.locals.LocalsStore.saved.mapNotNull { catalog.market(it) }.forEach { add(it) }
            val distinct = hints.distinct()
            if (distinct.isNotEmpty()) setLocalHints(distinct)
        }
    }

    /**
     * Resolve games off the main thread: live and favorite games first, skipping games whose cached
     * signature is already current, and publishing progressively so the featured/live games appear first.
     */
    fun matchAll(games: List<SportData.Game>, live: List<Item>) {
        val t0 = System.nanoTime()
        prewarm(live)
        // Fast path: same games, channels, guide content, fixes, hidden feeds and local hints as the last full pass
        var ms = games.size.toLong()
        for (g in games) { ms = ms * 31 + g.key.hashCode(); ms = ms * 31 + g.state; ms = ms * 31 + g.tv.hashCode() }
        ms = ms * 31 + System.identityHashCode(live); ms = ms * 31 + live.size
        ms = ms * 31 + SportEpgIndex.contentVersion
        ms = ms * 31 + HiddenFeeds.version
        ms = ms * 31 + localHints.hashCode()
        ms = ms * 31 + SportFix.map.size
        if (ms == lastMatchSig && games.isNotEmpty()) {
            perf("matchAll ch=" + live.size + " games=" + games.size + " resolved=0 cached=1 matchAllMs=" + (System.nanoTime() - t0) / 1_000_000)
            return
        }
        val ordered = games.sortedWith(
            compareBy<SportData.Game>(
                { when (it.state) { 1 -> 0; 0 -> 1; else -> 2 } },
                { if (SportFavs.isFavGame(it) || SportHubFavs.isFavGame(it)) 0 else 1 }
            )
        )
        var changed = 0
        var publishedLive = false
        for (g in ordered) {
            Thread.yield()   // let UI / Default workers run between games on a slow Fire Stick
            val fixed = SportFix.map[SportFix.key(g)]
            val sig = cacheSig(g, live, fixed)
            val fresh = synchronized(cache) { cache[g.key]?.first == sig }
            if (!fresh) {
                resolve(g, live)
                changed++
            }
            if (!publishedLive && g.state != 1 && changed > 0) {
                publishedLive = true
                onMain { matchVersion++ }
            }
        }
        if (changed > 0 || games.isEmpty()) onMain { matchVersion++ }
        lastMatchSig = ms
        perf("matchAll ch=" + live.size + " games=" + games.size + " resolved=" + changed + " epg=" + SportEpgIndex.size() + " matchAllMs=" + (System.nanoTime() - t0) / 1_000_000)
    }

    /**
     * Cached hits only: never walks the playlist. Keeps serving the last good result for this game
     * while a background re-match runs, so channels never vanish mid-refresh.
     */
    fun hitsCached(g: SportData.Game, live: List<Item>): List<Hit> {
        val fixed = SportFix.map[SportFix.key(g)]
        val sig = cacheSig(g, live, fixed)
        synchronized(cache) {
            val hit = cache[g.key] ?: return emptyList()
            if (hit.first == sig) return hit.second
            return hit.second
        }
    }

    fun channelsCached(g: SportData.Game, live: List<Item>): List<Item> = playable(hitsCached(g, live))

    /** Keyed only on real content inputs (never the 1-minute slot tick or raw EPG size). */
    private fun cacheSig(g: SportData.Game, live: List<Item>, fixed: String?): Int =
        (((System.identityHashCode(live) * 31 + live.size) * 31 + (fixed?.hashCode() ?: 0)) * 31 + g.tv.hashCode()) * 31 + localHints.hashCode() * 31 + SportEpgIndex.contentVersion * 31 + HiddenFeeds.version

    /** Match one game on demand (Match Center) and tell the UI. */
    fun resolveAndPublish(g: SportData.Game, live: List<Item>): List<Hit> {
        val t0 = System.nanoTime()
        val r = resolve(g, live)
        onMain { matchVersion++ }
        perf("resolveOne ch=" + live.size + " hits=" + r.size + " epg=" + SportEpgIndex.size() + " ms=" + (System.nanoTime() - t0) / 1_000_000)
        return r
    }

    fun resolve(g: SportData.Game, live: List<Item>): List<Hit> {
        val fixed = SportFix.map[SportFix.key(g)]
        val sig = cacheSig(g, live, fixed)
        synchronized(cache) { cache[g.key]?.let { if (it.first == sig) return it.second } }
        val out = ArrayList<Hit>()
        if (fixed != null) live.firstOrNull { it.id == fixed }?.let { out.add(Hit(it, 0, "", 100)) }
        val netKeys = SportBroadcast.broadcastKeys(SportChannelMap.linearParts(g.tv).joinToString(", "))
        // One hit per channel (best confidence): a channel with many guide entries used to add hundreds of duplicates
        val epgBest = LinkedHashMap<String, Hit>()
        for (r in SportEpgIndex.hits(g)) {
            val chKeys = SportBroadcast.channelKeys(r.ch)
            val conf = if (netKeys.isNotEmpty() && chKeys.any { it in netKeys }) 90 else 80
            val prev = epgBest[r.ch.id]
            if (prev == null || conf > prev.conf) epgBest[r.ch.id] = Hit(r.ch, 1, r.title, conf)
        }
        out.addAll(epgBest.values)
        SportData.channelsFor(g, sportChannels(live)).forEach { ch ->
            out.add(Hit(ch, 2, "", eventConf(g, ch)))
        }
        // Network / affiliate match uses the one-time index (CBS affiliates are often not "sports" channels)
        val linearTv = SportChannelMap.linearParts(g.tv).joinToString(", ")
        if (linearTv.isNotBlank() || g.league.equals("NFL", true)) {
            limitAffiliates(SportBroadcast.channelsForGame(g.league, linearTv.ifBlank { g.tv }, live, localHints)).forEach { ch ->
                val isLocal = isLocalHintChannel(ch)
                val tier = SportBroadcast.channelTier(ch)
                val baseConf = when (tier) {
                    0 -> if (isLocal) 48 else 42
                    1 -> if (isLocal) 38 else 35
                    else -> 25
                }
                out.add(Hit(ch, 4, g.tv, baseConf))
            }
        }
        val mapConf = if (SportChannelMap.hasRoute(g.league, g.tv)) 60 else 30
        SportChannelMap.channelsFor(g.league, g.tv, live, localHints).forEach { ch ->
            val conf = if (SportBroadcast.isStreamingChannel(ch)) minOf(mapConf, 25) else mapConf
            out.add(Hit(ch, 5, g.tv, conf))
        }
        teamChannels(g, live).forEach { out.add(Hit(it, 3, "", 20)) }
        val best = LinkedHashMap<String, Hit>()
        for (h in out) {
            val prev = best[h.ch.id]
            if (prev == null || h.conf > prev.conf) best[h.ch.id] = h
        }
        // News / business / weather spin-offs ("CBS News", "FOX Business", ...) never show a game, whatever matched them
        // (guide, event name, channel map); a channel the user assigned by hand (why 0) is kept
        var r = preferLocalHits(best.values.filter { it.why == 0 || !SportBroadcast.isNewsSpinoff(SportBroadcast.normalize(it.ch.title)) }, localHints)
        // 2.0.18 fix: strict order for every sport. Manual pick first; then national linear (tier 0), sport-specific
        // linear (tier 1), streaming-only such as ESPN+ (tier 2) – even when a streaming event channel has a higher
        // confidence. Only a game whose listed TV is streaming-only and has no linear route (e.g. NBA on Prime Video)
        // keeps confidence first, so its own event channel stays ahead of team channels.
        val strict = SportChannelMap.linearParts(g.tv).any { !SportBroadcast.isStreamingText(it) } || g.tv.isBlank() || SportChannelMap.hasRoute(g.league, g.tv)
        class D(val h: Hit, val tier: Int, val local: Int, val dead: Int)
        // team channels (why 3) are never national broadcasts: rank them with sport-specific linear, behind the game's network
        val dec = r.map { h -> D(h, if (h.why == 3) maxOf(1, SportBroadcast.channelTier(h.ch)) else SportBroadcast.channelTier(h.ch), if (isLocalHintChannel(h.ch)) 0 else 1, if (DeadLinks.isDead(h.ch.url)) 1 else 0) }
        val base = if (strict)
            compareBy<D> { it.tier }.thenBy { it.local }.thenByDescending { it.h.conf }.thenBy { it.h.why }.thenBy { it.dead }
        else
            compareByDescending<D> { it.h.conf }.thenBy { it.tier }.thenBy { it.local }.thenBy { it.h.why }.thenBy { it.dead }
        r = dec.sortedWith(compareBy<D> { if (it.h.why == 0) 0 else 1 }.then(base)).map { it.h }
        r = trimAffiliates(r).take(MAX_CHANNELS)
        synchronized(cache) { if (cache.size > 800) cache.clear(); cache[g.key] = sig to r }
        return r
    }

    /** Channels for autoplay and the "has a channel" mark: highest confidence first, dead links at the end. */
    fun channels(g: SportData.Game, live: List<Item>): List<Item> = playable(resolve(g, live))

    /** First channel Watch Live should start, or empty. */
    fun playable(hits: List<Hit>): List<Item> {
        val ok = hits.filter { !DeadLinks.isDead(it.ch.url) }
        return (ok + hits.filter { DeadLinks.isDead(it.ch.url) }).map { it.ch }.distinctBy { it.id }
    }

    /**
     * Event-name confidence: both nicknames in this league, plus a boost when the title's
     * clock or broadcaster agrees with the game. A listing dated for another time ranks low.
     * A non-US category tag is not a penalty.
     */
    fun eventConf(g: SportData.Game, ch: Item): Int {
        if (LiveFlags.of(ch) == LiveFlags.STALE) return 12
        val time = SportTitleTime.agrees(ch.title, g.start)
        if (time == false) return 12
        val broadcast = SportTitleTime.mentionsBroadcaster(g.tv, ch.title)
        return if (time == true || broadcast) 70 else 55
    }

    /** After Assign channel: remember the pick, refresh the cache, and return the channel to start now. */
    fun applyPick(g: SportData.Game, live: List<Item>, pickedId: String): Pair<Item, List<Item>>? {
        val ch = live.firstOrNull { it.id == pickedId } ?: return null
        noteAssignment()
        val list = playable(resolve(g, live))
        return ch to (listOf(ch) + list.filter { it.id != ch.id })
    }

    fun noteAssignment() {
        synchronized(cache) { cache.clear() }
        onMain { matchVersion++ }
    }

    // ───── MR TV 2 (2.0.7): team channels ─────

    private val NCAAF = setOf("ncaaf", "cfb")
    private val NCAAB = setOf("ncaab", "ncaam", "ncaaw", "cbb", "hoops")
    private val COLLEGE_SOFT = setOf("ncaa", "college")
    private val LEAGUE_WORDS: Map<String, Set<String>> = mapOf(
        "NBA" to setOf("nba"), "NFL" to setOf("nfl"), "NHL" to setOf("nhl"), "MLB" to setOf("mlb"),
        "College Football" to NCAAF, "College Basketball" to NCAAB, "Women's College Basketball" to NCAAB,
        "College Baseball" to setOf("college", "ncaa", "baseball"), "College Softball" to setOf("college", "ncaa", "softball")
    )
    private val COLLEGE_LEAGUES = setOf("College Football", "College Basketball", "Women's College Basketball", "College Baseball", "College Softball")

    /** Market names, cities and call signs from My Locals, used to prefer the user's affiliate. */
    @Volatile var localHints: List<String> = emptyList()
        private set

    fun setLocalHints(hints: List<String>) { localHints = hints }

    fun hintsOf(name: String, cities: List<String>, calls: List<String>): List<String> =
        (listOf(name) + cities + calls).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Words a category name must contain to be this game's league category (null = league without team channels). */
    fun leagueWords(g: SportData.Game): Set<String>? = LEAGUE_WORDS[g.league]

    private fun isCollege(g: SportData.Game) = g.league in COLLEGE_LEAGUES

    /** Does a category name name the league ("|NA| USA NBA" → nba; "USA WNBA" is not NBA)? */
    fun groupNamesLeague(group: String, words: Set<String>): Boolean {
        val toks = SportData.normCached(group).split(' ').filter { it.isNotEmpty() }
        if (words === NCAAF) {
            val fb = toks.any { it in setOf("football", "ncaaf", "cfb") }
            val bb = toks.any { it in setOf("basketball", "ncaab", "cbb", "hoops") }
            val ncaa = toks.any { it in COLLEGE_SOFT || it in NCAAF }
            // Bare "NCAA" / "College" categories count as college football (not basketball).
            return !bb && (fb || ncaa)
        }
        if (words === NCAAB) {
            val fb = toks.any { it in setOf("football", "ncaaf", "cfb") }
            val bb = toks.any { it in setOf("basketball", "ncaab", "ncaam", "ncaaw", "cbb", "hoops") }
            return !fb && (bb || toks.any { it in NCAAB })
        }
        return toks.any { it in words }
    }

    private fun preferLocalHits(hits: List<Hit>, hints: List<String>): List<Hit> {
        if (hits.size <= 1 || hints.isEmpty()) return hits
        val localIds = SportBroadcast.preferLocal(hits.map { it.ch }, hints).map { it.id }.toSet()
        if (localIds.isEmpty()) return hits
        val byId = hits.associateBy { it.ch.id }
        val ordered = SportBroadcast.preferLocal(hits.map { it.ch }, hints).mapNotNull { byId[it.id] }
        return ordered + hits.filter { it.ch.id !in ordered.map { h -> h.ch.id }.toSet() }
    }

    private val leagueCache = HashMap<String, Pair<Int, List<Item>>>()
    private val leagueEmpty = HashMap<String, Int>()

    /** Channels of the league's own categories (all of them, in playlist order). */
    fun leagueChannels(g: SportData.Game, live: List<Item>): List<Item> {
        val words = leagueWords(g) ?: return emptyList()
        val k = words.sorted().joinToString(",")
        val sig = System.identityHashCode(live) * 31 + live.size * 31 + HiddenFeeds.version
        synchronized(leagueCache) { leagueCache[k]?.let { if (it.first == sig) return it.second } }
        synchronized(leagueCache) { leagueEmpty[k]?.let { if (it == sig) return emptyList() } }
        val byGroup = HashMap<String, Boolean>()
        val r = HiddenFeeds.visible(live).filter { byGroup.getOrPut(it.group) { groupNamesLeague(it.group, words) } }
        synchronized(leagueCache) {
            if (r.isEmpty()) leagueEmpty[k] = sig
            if (leagueCache.size > 20) leagueCache.clear(); leagueCache[k] = sig to r
        }
        return r
    }

    // An event channel names a game ("Chiefs at Falcons", "Knicks vs Bucks", "Brewers x Rays", "@"): never a team channel
    private val EVENT = Regex("""\s(vs|v|at|x)\s""")

    /** Is [title] (a channel of the league category) the channel of [t]? */
    fun isTeamChannel(t: SportData.Team, title: String, college: Boolean, words: Set<String>): Boolean {
        if (title.contains('@')) return false
        val n = SportData.normCached(title)
        if (EVENT.containsMatchIn(" $n ")) return false
        // Pro teams: nickname ("Celtics"), full name or a distinctive last word – never the city alone ("Chicago" would
        // also find the White Sox for a Cubs game)
        if (!college) return proKeys(t).any { SportData.has(n, it) }
        // College: "Michigan" is also in "Michigan State", so only the full name ("Michigan Wolverines") counts, or a
        // channel that is exactly the school once the league words and "HD"-style tags are left out
        val full = SportData.norm(t.name)
        if (full.length >= 3 && SportData.has(n, full)) return true
        val skip = if (college) words + COLLEGE_SOFT + NCAAF + NCAAB + setOf("football", "basketball") else words
        val rest = n.split(' ').filter { it.isNotEmpty() && it !in skip && it !in TAGS && !it.all(Char::isDigit) }.joinToString(" ")
        val short = SportData.norm(t.short)
        return short.length >= 3 && rest == short
    }
    private fun proKeys(t: SportData.Team): List<String> {
        val full = SportData.norm(t.name)
        val out = arrayListOf(SportData.norm(t.short), full)
        val last = full.split(' ').lastOrNull().orEmpty()
        if (last.length >= 5) out.add(last)
        return out.filter { it.length >= 3 && it !in GENERIC_TEAM }.distinct()
    }
    private val GENERIC_TEAM = setOf("united", "city", "club", "the")
    private val TAGS = setOf("hd", "fhd", "uhd", "sd", "lq", "hq", "4k", "us", "usa", "live", "tv")

    /** Channels of either team in the league's categories (home team first). */
    /** Max channels returned per game (Match Center listed 774 when every ABC affiliate matched). */
    const val MAX_CHANNELS = 30
    private const val MAX_OTHER_AFFILIATES = 3
    private val AFFILIATE_CALL = Regex("""\((?i:[kw][a-z]{2,3})(-[a-z]+)?\)""")
    /** 2.0.18 fix: CW affiliates ("CW 27 LEXINGTON", "CW CHULA VISTA") get the same out-of-market cap; "THE CW" / "CW NETWORK" are national. */
    private val CW_AFFILIATE = Regex("""(?i)\b(?:the\s+)?cw\s+(?!network\b|hd\b|fhd\b|uhd\b|sd\b|4k\b)\S+""")
    private val AFFILIATE_NUM = Regex("""(?i)\b(abc|cbs|nbc|fox)\s*\d{1,2}\b""")

    private var localToksFor: List<String>? = null
    private var localToks: List<String> = emptyList()
    private val localMemo = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    internal fun isLocalHintChannel(ch: Item): Boolean {
        if (localHints.isEmpty()) return false
        if (localToksFor !== localHints) { localToksFor = localHints; localToks = localHints.map { SportData.norm(it) }.filter { it.length >= 3 }; localMemo.clear() }
        val mk = ch.id + "\u0000" + ch.title
        localMemo[mk]?.let { return it }
        val res = isLocalChannelCompute(ch)
        if (localMemo.size > 40_000) localMemo.clear()
        localMemo[mk] = res
        return res
    }

    private fun isLocalChannelCompute(ch: Item): Boolean {
        val toks = localToks
        val n = SportData.normCached(ch.title + " " + CategoryLabel.displayName(ch.group))
        return toks.any { SportData.has(n, it) || n.contains(it) }
    }

    /** A local station of ABC/CBS/NBC/FOX ("ABC 7 NEW YORK (WABC)"), not the national feed. */
    internal fun isAffiliateChannel(ch: Item): Boolean =
        AFFILIATE_CALL.containsMatchIn(ch.title) || AFFILIATE_NUM.containsMatchIn(ch.title) || CW_AFFILIATE.containsMatchIn(ch.title)

    /** Same limit applied before building hits: all ABC/CBS/NBC/FOX affiliates of the country (hundreds) are never needed. */
    private fun limitAffiliates(chs: List<Item>): List<Item> {
        if (chs.size <= MAX_OTHER_AFFILIATES) return chs
        var others = 0
        return chs.filter { ch ->
            if (!isAffiliateChannel(ch) || isLocalHintChannel(ch)) true else { others++; others <= MAX_OTHER_AFFILIATES }
        }
    }

    /** Keeps the user's own local affiliates and national feeds; drops out-of-market affiliates beyond a few. */
    private fun trimAffiliates(hits: List<Hit>): List<Hit> {
        var others = 0
        return hits.filter { h ->
            if (h.why == 0 || !isAffiliateChannel(h.ch) || isLocalHintChannel(h.ch)) true
            else { others++; others <= MAX_OTHER_AFFILIATES }
        }
    }

    fun teamChannels(g: SportData.Game, live: List<Item>): List<Item> {
        if (g.solo || SportData.kindOf(g) != SportData.KIND_TEAM) return emptyList()
        val words = leagueWords(g) ?: return emptyList()
        val pool = leagueChannels(g, live)
        if (pool.isEmpty()) return emptyList()
        val college = isCollege(g)
        val home = pool.filter { isTeamChannel(g.home, it.title, college, words) }
        val away = pool.filter { isTeamChannel(g.away, it.title, college, words) }
        return (home + away).distinctBy { it.id }
    }

    /**
     * "Assign channel" list: both teams' channels first, then the rest of the league category, then the other sports
     * channels (all channels when the playlist has none).
     */
    fun pickerOrder(g: SportData.Game, live: List<Item>): List<Item> {
        val pool = HiddenFeeds.visible(live)
        val sports = pool.filter { SportLogic.isSportChannel(it) }.ifEmpty { pool }
        val net = SportBroadcast.channelsForGame(g.league, g.tv, live, localHints)
        return (teamChannels(g, live) + net + leagueChannels(g, live) + sports).distinctBy { it.id }
    }
}

/** Watch Live page: the event, all matching channels with reason and availability, play, assign by hand. */
@Composable
internal fun WatchPage(g0: SportData.Game, hub: HubCtx) {
    val ctx = LocalContext.current
    SportFix.init(ctx)
    val g = SportFeed.latest[g0.key] ?: g0
    val cached = SportWatch.hitsCached(g, hub.live)
    val hits by produceState(cached, g.key, SportWatch.matchVersion, SportWatch.version) {
        if (cached.isNotEmpty()) { value = cached; return@produceState }
        value = withContext(SportBg.fast) { SportWatch.resolveAndPublish(g, hub.live) }
    }
    var pick by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    HubPageFrame("Live ansehen", g.groupName, { hub.nav.pop() }, first, rawTitle = false) {
        HubPanel(Modifier.fillMaxWidth()) {
            MatchHeader(g, 90)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dpx(12))) {
                if (hits.isNotEmpty()) HeroButton("Live ansehen", AIcon.Play, true, Modifier, 46) { hub.watch(g) }
                FilterPill(if (hits.isEmpty()) "Sender zuordnen" else "Anderen Sender wählen", false, Modifier.focusRequester(first), aicon = AIcon.Edit) { pick = true }
                if (SportFix.map.containsKey(SportFix.key(g))) FilterPill("Automatisch zuordnen", false, Modifier.trackFocus(), aicon = AIcon.Refresh) { SportFix.set(ctx, g, null) }
                FilterPill("Mehr Infos", false, Modifier.trackFocus(), aicon = AIcon.Info) { hub.nav.open(HubPage.Match(g)) }
            }
        }
        if (hits.isEmpty()) HubEmpty(
            AIcon.Live, "Kein passender Sender gefunden",
            "ESPN liefert keine Streams. Gesucht wird in deinem TV-Guide und in deinen Sendernamen. Du kannst den Sender auch selbst zuordnen; die App merkt sich das für dieses Spiel."
        ) else LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = dpx(30)), verticalArrangement = Arrangement.spacedBy(dpx(4))) {
            itemsIndexed(hits, key = { _, h -> h.ch.id }) { _, h ->
                FRow({ hub.play(h.ch, hits.map { it.ch }, g) }) {
                    TeamLogo(h.ch.logo, h.ch.title.take(2), dpx(44))
                    Column(Modifier.weight(1f)) {
                        Text(raw = true, text = h.ch.title, color = Tok.TextHi, fontSize = spx(18), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val why = when (h.why) {
                            0 -> Lang.tr("Von dir zugeordnet")
                            1 -> Lang.tr("Laut TV-Guide") + ": " + h.show
                            3 -> Lang.tr("Teamsender")
                            5 -> Lang.tr("Aus der Senderliste") + if (h.show.isNotBlank()) ": " + h.show else ""
                            else -> Lang.tr("Sendername passt") + if (h.why == 4 && h.show.isNotBlank()) ": " + h.show else ""
                        }
                        Text(raw = true, text = why, color = Muted, fontSize = spx(14), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val dead = DeadLinks.isDead(h.ch.url)
                    Box(Modifier.size(dpx(10)).clip(RoundedCornerShape(50)).background(if (dead) DS.Gold else Accent2))
                    Text(if (dead) "Gestört" else "Verfügbar", color = if (dead) DS.Gold else Accent2, fontSize = spx(15), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    if (pick) ChannelPicker(g, hub.live, { pick = false }) { id ->
        SportFix.set(ctx, g, id)
        pick = false
        SportWatch.applyPick(g, hub.live, id)?.let { (ch, list) -> hub.play(ch, list, g) }
    }
}

/**
 * Choose a channel by hand. 2.0.7: both teams' channels and the league's category on top, then the other sports
 * channels (all channels if the playlist has none).
 */
@Composable
internal fun ChannelPicker(g: SportData.Game, live: List<Item>, onClose: () -> Unit, onPick: (String) -> Unit) {
    val pool by produceState(emptyList<Item>(), live, g.key) {
        value = withContext(Dispatchers.Default) { SportWatch.pickerOrder(g, live) }
    }
    val teamIds by produceState(emptySet<String>(), live, g.key) {
        value = withContext(Dispatchers.Default) { SportWatch.teamChannels(g, live).map { it.id }.toSet() }
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.clip(RoundedCornerShape(DS.RadiusM)).background(Bg).border(1.dp, Tok.Line, RoundedCornerShape(DS.RadiusM)).padding(dpx(16)),
            verticalArrangement = Arrangement.spacedBy(dpx(8))
        ) {
            Text("Sender zuordnen", color = Tok.TextHi, fontSize = spx(20), fontWeight = FontWeight.Bold)
            Text(raw = true, text = if (g.solo) g.title else g.home.name + " – " + g.away.name, color = Muted, fontSize = spx(14), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (pool.isEmpty()) Text("Keine Sender in der Playlist.", color = Muted, fontSize = spx(15), modifier = Modifier.focusRequester(first))
            LazyColumn(Modifier.height(dpx(420)).width(dpx(520)), verticalArrangement = Arrangement.spacedBy(dpx(4))) {
                itemsIndexed(pool, key = { i, c -> c.id + "#" + i }) { i, c ->
                    FRow({ onPick(c.id) }, req = if (i == 0) first else null) {
                        TeamLogo(c.logo, c.title.take(2), dpx(30))
                        Text(raw = true, text = c.title, color = Color.White, fontSize = spx(16), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (c.id in teamIds) Text("Teamsender", color = Accent2, fontSize = spx(13), fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}
