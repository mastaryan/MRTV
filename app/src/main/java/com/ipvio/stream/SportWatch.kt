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

/**
 * Watch Live: connects an ESPN event with the channels of your playlist. ESPN delivers no streams; the channel comes only from
 * your own channel list, in this order:
 *  1. chosen by hand ("Assign channel", [SportFix]),
 *  2. TV guide: a show on one of your channels around the start time whose title names both teams (or the race / tournament),
 *  3. channel name: the channel itself names both teams (event channels of some providers),
 *  4. MR TV 2 (2.0.7) team channel: a channel in a category named after the game's league (NBA, NFL, NHL, MLB, college)
 *     whose name is one of the two teams ("NBA BOSTON CELTICS" in "USA NBA"), labeled "Team channel".
 * No URL is ever built; playing uses the normal player.
 */
object SportWatch {
    /** [why]: 0 = chosen by hand, 1 = TV guide, 2 = channel name, 3 = team channel. [show] = matching show title. */
    class Hit(val ch: Item, val why: Int, val show: String)

    /** Sports shows from the TV guide (now and the next 48 h), computed by the hub once a minute. */
    @Volatile var slots: List<SportLogic.Slot> = emptyList()
        private set
    var version by mutableIntStateOf(0)
        private set

    fun setSlots(s: List<SportLogic.Slot>) { slots = s; version++ }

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
        val sig = System.identityHashCode(live) * 31 + live.size
        synchronized(this) {
            if (sig != sportSig) { sportList = live.filter { SportLogic.isSportChannel(it) }; sportSig = sig }
            return sportList
        }
    }

    /** Prepares the list of sports channels in the background (otherwise the first opening of the hub filters all channels on the main thread). */
    fun prewarm(live: List<Item>) { sportChannels(live) }

    fun resolve(g: SportData.Game, live: List<Item>): List<Hit> {
        val fixed = SportFix.map[SportFix.key(g)]
        val sig = ((System.identityHashCode(live) * 31 + live.size) * 31 + version) * 31 + (fixed?.hashCode() ?: 0)
        synchronized(cache) { cache[g.key]?.let { if (it.first == sig) return it.second } }
        val out = ArrayList<Hit>()
        if (fixed != null) live.firstOrNull { it.id == fixed }?.let { out.add(Hit(it, 0, "")) }
        val multiDay = g.end > g.start
        for (s in slots) {
            val timeOk = (s.live && g.state == 1) || kotlin.math.abs(s.prog.start - g.start) <= 3 * 3600 ||
                (multiDay && s.prog.start in g.start..g.end && g.state != 2)
            if (timeOk && showMatches(g, s.prog.title + " " + s.prog.desc)) out.add(Hit(s.ch, 1, s.prog.title))
        }
        SportData.channelsFor(g, sportChannels(live)).forEach { out.add(Hit(it, 2, "")) }
        teamChannels(g, live).forEach { out.add(Hit(it, 3, "")) }
        val r = out.distinctBy { it.ch.id }
        synchronized(cache) { if (cache.size > 800) cache.clear(); cache[g.key] = sig to r }
        return r
    }

    fun channels(g: SportData.Game, live: List<Item>): List<Item> = resolve(g, live).map { it.ch }

    // ───── MR TV 2 (2.0.7): team channels ─────

    private val COLLEGE = setOf("ncaa", "ncaaf", "ncaab", "ncaam", "ncaaw", "college", "cfb", "cbb")
    private val LEAGUE_WORDS: Map<String, Set<String>> = mapOf(
        "NBA" to setOf("nba"), "NFL" to setOf("nfl"), "NHL" to setOf("nhl"), "MLB" to setOf("mlb"),
        "College Football" to COLLEGE, "College Basketball" to COLLEGE, "Women's College Basketball" to COLLEGE,
        "College Baseball" to COLLEGE, "College Softball" to COLLEGE
    )

    /** Words a category name must contain to be this game's league category (null = league without team channels). */
    fun leagueWords(g: SportData.Game): Set<String>? = LEAGUE_WORDS[g.league]

    private fun isCollege(g: SportData.Game) = LEAGUE_WORDS[g.league] === COLLEGE

    /** Does a category name name the league ("|NA| USA NBA" → nba; "USA WNBA" is not NBA)? */
    fun groupNamesLeague(group: String, words: Set<String>): Boolean = SportData.normCached(group).split(' ').any { it in words }

    private val leagueCache = HashMap<String, Pair<Int, List<Item>>>()

    /** Channels of the league's own categories (all of them, in playlist order). */
    fun leagueChannels(g: SportData.Game, live: List<Item>): List<Item> {
        val words = leagueWords(g) ?: return emptyList()
        val k = words.sorted().joinToString(",")
        val sig = System.identityHashCode(live) * 31 + live.size
        synchronized(leagueCache) { leagueCache[k]?.let { if (it.first == sig) return it.second } }
        val byGroup = HashMap<String, Boolean>()
        val r = live.filter { byGroup.getOrPut(it.group) { groupNamesLeague(it.group, words) } }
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
        val rest = n.split(' ').filter { it.isNotEmpty() && it !in words && it !in TAGS && !it.all(Char::isDigit) }.joinToString(" ")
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
        val sports = live.filter { SportLogic.isSportChannel(it) }.ifEmpty { live }
        return (teamChannels(g, live) + leagueChannels(g, live) + sports).distinctBy { it.id }
    }
}

/** Watch Live page: the event, all matching channels with reason and availability, play, assign by hand. */
@Composable
internal fun WatchPage(g0: SportData.Game, hub: HubCtx) {
    val ctx = LocalContext.current
    SportFix.init(ctx)
    val g = SportFeed.latest[g0.key] ?: g0
    val hits = SportWatch.resolve(g, hub.live)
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
                FRow({ hub.play(h.ch, hits.map { it.ch }) }) {
                    TeamLogo(h.ch.logo, h.ch.title.take(2), dpx(44))
                    Column(Modifier.weight(1f)) {
                        Text(raw = true, text = h.ch.title, color = Tok.TextHi, fontSize = spx(18), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val why = when (h.why) {
                            0 -> Lang.tr("Von dir zugeordnet")
                            1 -> Lang.tr("Laut TV-Guide") + ": " + h.show
                            3 -> Lang.tr("Teamsender")
                            else -> Lang.tr("Sendername passt")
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
    if (pick) ChannelPicker(g, hub.live, { pick = false }) { id -> SportFix.set(ctx, g, id); pick = false }
}

/**
 * Choose a channel by hand. 2.0.7: both teams' channels and the league's category on top, then the other sports
 * channels (all channels if the playlist has none).
 */
@Composable
internal fun ChannelPicker(g: SportData.Game, live: List<Item>, onClose: () -> Unit, onPick: (String) -> Unit) {
    val pool = remember(live, g.key) { SportWatch.pickerOrder(g, live) }
    val teamIds = remember(live, g.key) { SportWatch.teamChannels(g, live).map { it.id }.toSet() }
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
