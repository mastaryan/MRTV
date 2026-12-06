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
import android.os.Handler
import android.os.Looper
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
    private fun onMain(block: () -> Unit) {
        val main: Looper? = try { Looper.getMainLooper() } catch (_: Throwable) { null }
        if (main == null || Looper.myLooper() === main) block() else Handler(main).post(block)
    }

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
    private var sportList: List<Item> = emptyList()
    private fun sportChannels(live: List<Item>): List<Item> {
        val sig = System.identityHashCode(live) * 31 + live.size * 31 + HiddenFeeds.version
        synchronized(this) {
            if (sig != sportSig) { sportList = HiddenFeeds.visible(live.filter { SportLogic.isSportChannel(it) }); sportSig = sig }
            return sportList
        }
    }

    /**
     * Prepares sports-channel list and the TV-network index (otherwise the first Sports row
     * would scan the whole playlist on the main thread).
     */
    fun prewarm(live: List<Item>, progs: ((Item) -> List<EpgEntry>)? = null, nowSec: Long = System.currentTimeMillis() / 1000) {
        sportChannels(live)
        SportBroadcast.prewarm(live)
        SportChannelMap.prewarm(live)
        if (progs != null) {
            SportEpgIndex.prewarm(live, progs, nowSec)
            LiveFlags.prewarm(live, progs, nowSec)
        }
    }

    fun clearIndexes() {
        synchronized(cache) { cache.clear() }
        SportEpgIndex.clear()
        SportChannelMap.clearIndex()
        SportBroadcast.clear()
        LiveFlags.clear()
    }

    /** Bumps when [matchAll] fills the per-game cache, so rows can recompose from lookups only. */
    var matchVersion by mutableIntStateOf(0)
        private set

    /** Resolve every game off the main thread and remember the hits. Safe to call more than once. */
    fun matchAll(games: List<SportData.Game>, live: List<Item>) {
        prewarm(live)
        for (g in games) resolve(g, live)
        onMain { matchVersion++ }
    }

    /** Cached hits only: never walks the playlist. Empty if this game has not been matched yet. */
    fun hitsCached(g: SportData.Game, live: List<Item>): List<Hit> {
        val fixed = SportFix.map[SportFix.key(g)]
        val sig = cacheSig(g, live, fixed)
        synchronized(cache) { cache[g.key]?.let { if (it.first == sig) return it.second } }
        return emptyList()
    }

    fun channelsCached(g: SportData.Game, live: List<Item>): List<Item> = playable(hitsCached(g, live))

    private fun cacheSig(g: SportData.Game, live: List<Item>, fixed: String?): Int =
        (((System.identityHashCode(live) * 31 + live.size) * 31 + version) * 31 + (fixed?.hashCode() ?: 0)) * 31 + g.tv.hashCode() * 31 + localHints.hashCode() * 31 + SportEpgIndex.size() * 31 + HiddenFeeds.version

    fun resolve(g: SportData.Game, live: List<Item>): List<Hit> {
        val fixed = SportFix.map[SportFix.key(g)]
        val sig = cacheSig(g, live, fixed)
        synchronized(cache) { cache[g.key]?.let { if (it.first == sig) return it.second } }
        val out = ArrayList<Hit>()
        if (fixed != null) live.firstOrNull { it.id == fixed }?.let { out.add(Hit(it, 0, "", 100)) }
        val netKeys = SportBroadcast.broadcastKeys(SportChannelMap.linearParts(g.tv).joinToString(", "))
        for (r in SportEpgIndex.hits(g)) {
            val chKeys = SportBroadcast.channelKeys(r.ch)
            val conf = if (netKeys.isNotEmpty() && chKeys.any { it in netKeys }) 90 else 80
            out.add(Hit(r.ch, 1, r.title, conf))
        }
        SportData.channelsFor(g, sportChannels(live)).forEach { ch ->
            out.add(Hit(ch, 2, "", eventConf(g, ch)))
        }
        // Network / affiliate match uses the one-time index (CBS affiliates are often not "sports" channels)
        val linearTv = SportChannelMap.linearParts(g.tv).joinToString(", ")
        if (linearTv.isNotBlank() || g.league.equals("NFL", true)) {
            SportBroadcast.channelsForGame(g.league, linearTv.ifBlank { g.tv }, live, localHints).forEach { ch ->
                val isLocal = localHints.isNotEmpty() && run {
                    val toks = localHints.map { SportData.norm(it) }.filter { it.length >= 3 }
                    val n = SportData.normCached(ch.title + " " + CategoryLabel.displayName(ch.group))
                    toks.any { SportData.has(n, it) || n.contains(it) }
                }
                out.add(Hit(ch, 4, g.tv, if (isLocal) 45 else 35))
            }
        }
        SportChannelMap.channelsFor(g.league, g.tv, live, localHints).forEach { out.add(Hit(it, 5, g.tv, 30)) }
        teamChannels(g, live).forEach { out.add(Hit(it, 3, "", 20)) }
        val best = LinkedHashMap<String, Hit>()
        for (h in out) {
            val prev = best[h.ch.id]
            if (prev == null || h.conf > prev.conf) best[h.ch.id] = h
        }
        var r = preferLocalHits(best.values.toList(), localHints)
        r = r.sortedWith(compareByDescending<Hit> { it.conf }.thenBy { it.why }.thenBy { if (DeadLinks.isDead(it.ch.url)) 1 else 0 })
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

    /** Channels of the league's own categories (all of them, in playlist order). */
    fun leagueChannels(g: SportData.Game, live: List<Item>): List<Item> {
        val words = leagueWords(g) ?: return emptyList()
        val k = words.sorted().joinToString(",")
        val sig = System.identityHashCode(live) * 31 + live.size * 31 + HiddenFeeds.version
        synchronized(leagueCache) { leagueCache[k]?.let { if (it.first == sig) return it.second } }
        val byGroup = HashMap<String, Boolean>()
        val r = HiddenFeeds.visible(live).filter { byGroup.getOrPut(it.group) { groupNamesLeague(it.group, words) } }
        synchronized(leagueCache) { if (leagueCache.size > 20) leagueCache.clear(); leagueCache[k] = sig to r }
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
        value = withContext(Dispatchers.Default) { SportWatch.resolve(g, hub.live) }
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
