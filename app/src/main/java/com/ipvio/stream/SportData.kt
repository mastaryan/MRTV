package com.ipvio.stream

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStreamReader
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Results for the sports area. Source: the public but unofficial ESPN addresses (site.api.espn.com).
 * No key needed. The addresses can change without notice: on an error the sports area keeps the last
 * data or shows an error state. Fetched only while the sports area is open (and by the score alerts).
 */
object SportData {
    class Team(val name: String, val short: String, val abbr: String, val logo: String?, val score: String?, val winner: Boolean,
        val record: String? = null, val color: String? = null, val id: String = "")

    /** One entrant of a field event (F1 session, golf tournament): position, name, flag, main value, extra info. */
    class Entrant(val pos: String, val name: String, val flag: String?, val value: String, val extra: String, val id: String = "")

    /** [state]: 0 = not started yet, 1 = running, 2 = finished. [detail] e.g. "2nd half 67'" or "Q3 4:12". */
    class Game(
        val id: String, val league: String, val catName: String, val start: Long, val state: Int, val detail: String,
        val home: Team, val away: Team,
        /** ESPN status name (e.g. STATUS_POSTPONED), game clock, period, score per period, venue, note (e.g. "World Series - Game 5"), TV (US). */
        val statusName: String = "", val clock: String = "", val period: Int = 0,
        val homeLines: List<String> = emptyList(), val awayLines: List<String> = emptyList(),
        val venue: String = "", val note: String = "", val tv: String = "",
        /** Competition shown as group header (tournament, fight card, cricket series); empty = league name. */
        val group: String = "",
        /** Field event without home/away (F1 session, golf): [title] and [field] instead of two teams. */
        val solo: Boolean = false, val title: String = "", val field: List<Entrant> = emptyList(),
        /** End of a multi-day event (golf, cricket test), 0 = unknown. */
        val end: Long = 0L
    ) {
        val groupName: String get() = group.ifBlank { league }
        val key: String get() = "$league|$id"
    }

    const val KIND_TEAM = 0
    const val KIND_TENNIS = 1
    const val KIND_RACE = 2
    const val KIND_FIGHT = 3
    const val KIND_GOLF = 4
    const val KIND_CRICKET = 5

    /** [sport] = key of [SPORTS]; [kind] decides how the scoreboard is read. */
    /**
     * [query] is added to the scoreboard address (e.g. "&groups=50": all Division I games instead of only the ranked
     * ones); [leaders] = false skips the leader lists (ESPN's college "statistics" answer is over 20 MB).
     */
    class League(val name: String, val path: String, val catName: String, val sport: String = "soccer", val kind: Int = KIND_TEAM,
                 val query: String = "", val leaders: Boolean = true)

    /**
     * Sports of the hub's side rail, US-first: NFL leads, soccer is last. Nothing is grouped (NBA, college and women's
     * basketball stay separate, college football is not under the NFL). Labels are English and shown as they are.
     */
    class Sport(val key: String, val label: String)

    val SPORTS = listOf(
        Sport("nfl", "NFL"), Sport("nba", "NBA"), Sport("cfb", "CFB"), Sport("cbb", "CBB"), Sport("mlb", "MLB"), Sport("nhl", "NHL"),
        Sport("wcbb", "WCBB"), Sport("wnba", "WNBA"), Sport("cbase", "CBASE"), Sport("csoft", "CSOFT"), Sport("mls", "MLS"),
        Sport("golf", "Golf"), Sport("ufc", "UFC"), Sport("tennis", "Tennis"), Sport("f1", "F1"), Sport("soccer", "Soccer")
    )

    /** Long names of the rail's short labels (Leagues tab headings, accessibility). */
    val SPORT_LONG = mapOf(
        "cbb" to "College Basketball", "cfb" to "College Football", "cbase" to "College Baseball", "csoft" to "College Softball", "wcbb" to "Women's College Basketball",
        "f1" to "Formula 1", "mls" to "MLS", "soccer" to "Soccer"
    )

    val LEAGUES = listOf(
        League("Bundesliga", "soccer/ger.1", "Fußball"),
        League("2. Bundesliga", "soccer/ger.2", "Fußball"),
        League("Premier League", "soccer/eng.1", "Fußball"),
        League("LaLiga", "soccer/esp.1", "Fußball"),
        League("Serie A", "soccer/ita.1", "Fußball"),
        League("Ligue 1", "soccer/fra.1", "Fußball"),
        League("Champions League", "soccer/uefa.champions", "Fußball"),
        League("Europa League", "soccer/uefa.europa", "Fußball"),
        League("MLS", "soccer/usa.1", "Fußball", "mls"),
        League("NBA", "basketball/nba", "Basketball", "nba"),
        // Men's college basketball; groups=50 = all of Division I
        League("College Basketball", "basketball/mens-college-basketball", "College-Basketball", "cbb", query = "&groups=50", leaders = false),
        // Women's college basketball (2.0.6); groups=50 = all of Division I
        League("Women's College Basketball", "basketball/womens-college-basketball", "College-Basketball", "wcbb", query = "&groups=50", leaders = false),
        League("WNBA", "basketball/wnba", "Basketball", "wnba"),
        League("NFL", "football/nfl", "American Football", "nfl"),
        League("College Football", "football/college-football", "College Football", "cfb"),
        League("NHL", "hockey/nhl", "Eishockey", "nhl"),
        League("MLB", "baseball/mlb", "Baseball", "mlb"),
        // MR TV 2 (2.0.7): NCAA Division I baseball and softball (ESPN sends every game of the day without a groups filter)
        League("College Baseball", "baseball/college-baseball", "Baseball", "cbase", leaders = false),
        League("College Softball", "baseball/college-softball", "Baseball", "csoft", leaders = false),
        League("ATP", "tennis/atp", "Tennis", "tennis", KIND_TENNIS),
        League("WTA", "tennis/wta", "Tennis", "tennis", KIND_TENNIS),
        League("Formula 1", "racing/f1", "Motorsport", "f1", KIND_RACE),
        League("UFC", "mma/ufc", "Kampfsport", "ufc", KIND_FIGHT),
        League("PGA Tour", "golf/pga", "Golf", "golf", KIND_GOLF)
        // 2.0.6: Cricket left out (US focus, not in the approved side rail); its parser (KIND_CRICKET) stays for upstream merges
    )

    /** Popular competitions for the overview (shown if active). */
    val POPULAR = listOf("NFL", "NBA", "College Football", "College Basketball", "MLB", "NHL", "Women's College Basketball", "WNBA", "MLS", "Premier League", "Champions League", "LaLiga", "Bundesliga")

    fun league(name: String): League? = LEAGUES.firstOrNull { it.name == name }
    fun leagueOf(g: Game): League? = league(g.league)
    fun sportOf(g: Game): String = leagueOf(g)?.sport ?: ""
    fun kindOf(g: Game): Int = leagueOf(g)?.kind ?: KIND_TEAM
    fun sportLabel(key: String): String = SPORT_LONG[key] ?: SPORTS.firstOrNull { it.key == key }?.label ?: key

    /** Leagues of the Leagues tab: sports in rail order (US-first), leagues A–Z inside a sport. */
    fun leaguesAz(): List<Pair<Sport, List<League>>> = SPORTS.map { s -> s to LEAGUES.filter { it.sport == s.key }.sortedBy { it.name.lowercase() } }.filter { it.second.isNotEmpty() }

    /** League logos as delivered by the scoreboard (path → URL). No URL is built by hand. */
    val leagueLogos = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val cache = HashMap<String, Pair<Long, List<Game>>>()
    /** Per league+day: true if the last network attempt succeeded. Missing = not attempted yet. */
    private val okByKey = HashMap<String, Boolean>()
    /** At most two ESPN scoreboard downloads at once, so a Fire Stick is not asked to parse every league together. */
    private val espnGate = Semaphore(2)

    private fun cacheKey(l: League, ymd: String) = l.path + "|" + (if (l.kind == KIND_TEAM) ymd else "now")

    /** True when the last attempt for this league and day failed (missing = not attempted). */
    fun loadFailed(l: League, ymd: String): Boolean = synchronized(cache) { okByKey[cacheKey(l, ymd)] == false }

    /** True if any of [leagues] failed on its last load for [ymd]. An empty 200 does not hide a failed league. */
    fun anyFailed(leagues: Iterable<League>, ymd: String): Boolean = leagues.any { loadFailed(it, ymd) }

    internal fun resetCacheForTest() { synchronized(cache) { cache.clear(); okByKey.clear() } }

    internal fun putForTest(l: League, ymd: String, games: List<Game>, ok: Boolean) {
        val key = cacheKey(l, ymd)
        synchronized(cache) { cache[key] = System.currentTimeMillis() to games; okByKey[key] = ok }
    }

    /** Day as yyyyMMdd in the chosen time zone; [dayOffset] -1 = yesterday, 0 = today, 1 = tomorrow. */
    fun ymd(dayOffset: Int, tz: TimeZone, nowMs: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance(tz)
        cal.timeInMillis = nowMs
        cal.add(Calendar.DAY_OF_YEAR, dayOffset)
        return String.format(Locale.US, "%04d%02d%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
    }

    /** Start and end (seconds) of the day [ymd] in [tz]. */
    fun dayRange(ymd: String, tz: TimeZone): Pair<Long, Long> {
        val f = SimpleDateFormat("yyyyMMdd", Locale.US)
        f.timeZone = tz
        val s = (f.parse(ymd)?.time ?: 0L) / 1000
        return s to s + 86_400
    }

    fun parseDate(s: String): Long {
        for (f in listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")) {
            try {
                val d = SimpleDateFormat(f, Locale.US)
                d.timeZone = TimeZone.getTimeZone("UTC")
                return (d.parse(s)?.time ?: continue) / 1000
            } catch (_: Exception) { }
        }
        return 0L
    }

    private fun stateOf(type: JSONObject?): Int = when (type?.optString("state")) { "in" -> 1; "post" -> 2; else -> 0 }

    private fun objs(a: JSONArray?): List<JSONObject> {
        if (a == null) return emptyList()
        val r = ArrayList<JSONObject>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { r.add(it) }
        return r
    }

    private fun team(c: JSONObject): Team {
        val t = c.optJSONObject("team")
        val name = t?.optString("displayName").orEmpty()
        val short = t?.optString("shortDisplayName").orEmpty().ifBlank { name }
        val score = c.optString("score", "").takeIf { it.isNotBlank() }
        val rec = c.optJSONArray("records")?.optJSONObject(0)?.optString("summary")?.takeIf { it.isNotBlank() }
        val logo = t?.optString("logo")?.takeIf { it.isNotBlank() }
            ?: t?.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.isNotBlank() }
        return Team(name, short, t?.optString("abbreviation").orEmpty(), logo, score, c.optBoolean("winner", false),
            rec, t?.optString("color")?.takeIf { it.isNotBlank() }, t?.optString("id").orEmpty())
    }

    /** A person as competitor (tennis player, fighter): name, short name and flag. */
    private fun athlete(c: JSONObject, score: String?): Team {
        val a = c.optJSONObject("athlete") ?: c.optJSONObject("roster")
        val name = a?.optString("displayName").orEmpty().ifBlank { a?.optString("fullName").orEmpty() }
        val short = a?.optString("shortName").orEmpty().ifBlank { name }
        val flag = a?.optJSONObject("flag")?.optString("href")?.takeIf { it.isNotBlank() }
        val rec = c.optJSONArray("records")?.optJSONObject(0)?.optString("summary")?.takeIf { it.isNotBlank() }
        return Team(name, short, "", flag, score, c.optBoolean("winner", false), rec, null, c.optString("id"))
    }

    private fun lines(c: JSONObject): List<String> {
        val a = c.optJSONArray("linescores") ?: return emptyList()
        return (0 until a.length()).map { a.optJSONObject(it)?.optString("displayValue").orEmpty() }
    }

    private fun rememberLogo(o: JSONObject, l: League) {
        val logo = o.optJSONArray("leagues")?.optJSONObject(0)?.optJSONArray("logos")?.optJSONObject(0)?.optString("href")
        if (!logo.isNullOrBlank()) leagueLogos[l.path] = logo
    }

    /** Reads the response of a scoreboard. Unknown or incomplete entries are skipped. */
    /** Every network name ESPN lists for the event, joined for matching (not only the first). */
    fun broadcastNames(arr: org.json.JSONArray?): String {
        if (arr == null) return ""
        val names = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val n = arr.optJSONObject(i)?.optJSONArray("names") ?: continue
            for (j in 0 until n.length()) n.optString(j).trim().takeIf { it.isNotEmpty() }?.let { names.add(it) }
        }
        return names.joinToString(", ")
    }

    fun parse(json: String, l: League): List<Game> =
        android.util.JsonReader(java.io.StringReader(json)).use { jr -> jr.isLenient = true; parseReader(jr, l) }

    internal fun parseReader(r: android.util.JsonReader, l: League): List<Game> {
        if (l.kind != KIND_TEAM) {
            val o = SportHttp.readValue(r) as? JSONObject ?: return emptyList()
            rememberLogo(o, l)
            return when (l.kind) {
                KIND_TENNIS -> parseTennis(o, l)
                KIND_RACE -> parseRace(o, l)
                KIND_FIGHT -> parseFight(o, l)
                KIND_GOLF -> parseGolf(o, l)
                KIND_CRICKET -> parseCricket(o, l)
                else -> parseTeams(o, l)
            }
        }
        val out = ArrayList<Game>()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "leagues" -> {
                    val leagues = SportHttp.readValue(r)
                    rememberLogo(JSONObject().put("leagues", leagues), l)
                }
                "events" -> {
                    r.beginArray()
                    var i = 0
                    while (r.hasNext()) {
                        val e = SportHttp.readValue(r) as? JSONObject
                        if (e != null) parseTeamEvent(e, l, i)?.let { out.add(it) }
                        i++
                    }
                    r.endArray()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return out
    }

    private fun parseTeams(o: JSONObject, l: League): List<Game> {
        val out = ArrayList<Game>()
        val events = o.optJSONArray("events") ?: return out
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            parseTeamEvent(e, l, i)?.let { out.add(it) }
        }
        return out
    }

    private fun parseTeamEvent(e: JSONObject, l: League, i: Int): Game? = try {
        val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val cs = objs(comp.optJSONArray("competitors"))
        val homeC = cs.firstOrNull { it.optString("homeAway") == "home" } ?: return null
        val awayC = cs.firstOrNull { it.optString("homeAway") == "away" } ?: return null
        val type = e.optJSONObject("status")?.optJSONObject("type")
        val st = e.optJSONObject("status")
        val tv = broadcastNames(comp.optJSONArray("broadcasts"))
        Game(
            e.optString("id", "$i"), l.name, l.catName, parseDate(e.optString("date")), stateOf(type), type?.optString("shortDetail").orEmpty(),
            team(homeC), team(awayC),
            statusName = type?.optString("name").orEmpty(), clock = st?.optString("displayClock").orEmpty(), period = st?.optInt("period", 0) ?: 0,
            homeLines = lines(homeC), awayLines = lines(awayC),
            venue = comp.optJSONObject("venue")?.optString("fullName").orEmpty(),
            note = comp.optJSONArray("notes")?.optJSONObject(0)?.optString("headline").orEmpty(), tv = tv
        )
    } catch (_: Exception) { null }

    /** Tennis: events = tournaments, groupings = draws (singles, doubles), competitions = matches. Score = sets won, lines = games per set. */
    private fun parseTennis(o: JSONObject, l: League): List<Game> {
        val out = ArrayList<Game>()
        for (e in objs(o.optJSONArray("events"))) {
            val groups = objs(e.optJSONArray("groupings"))
            for (gr in groups) {
                val draw = gr.optJSONObject("grouping")?.optString("displayName").orEmpty()
                for (c in objs(gr.optJSONArray("competitions"))) {
                    try {
                        val cs = objs(c.optJSONArray("competitors")).sortedBy { it.optInt("order", 9) }
                        if (cs.size < 2) continue
                        val type = c.optJSONObject("status")?.optJSONObject("type")
                        val state = stateOf(type)
                        fun sets(x: JSONObject): Int = objs(x.optJSONArray("linescores")).count { it.optBoolean("winner") }
                        fun games(x: JSONObject): List<String> = objs(x.optJSONArray("linescores")).map { s ->
                            val v = s.opt("value")
                            val n = (v as? Number)?.toInt()?.toString() ?: s.optString("displayValue")
                            val tb = s.optInt("tiebreak", -1)
                            if (tb >= 0) "$n($tb)" else n
                        }
                        val a = athlete(cs[0], if (state == 0) null else sets(cs[0]).toString())
                        val b = athlete(cs[1], if (state == 0) null else sets(cs[1]).toString())
                        if (a.name.isBlank() || b.name.isBlank()) continue
                        out.add(Game(
                            c.optString("id"), l.name, l.catName, parseDate(c.optString("date")), state, type?.optString("shortDetail").orEmpty(), a, b,
                            statusName = type?.optString("name").orEmpty(), period = c.optJSONObject("status")?.optInt("period", 0) ?: 0,
                            homeLines = games(cs[0]), awayLines = games(cs[1]),
                            venue = listOf(c.optJSONObject("venue")?.optString("fullName").orEmpty(), c.optJSONObject("venue")?.optString("court").orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
                            note = c.optJSONObject("round")?.optString("displayName").orEmpty(),
                            group = e.optString("name") + (if (draw.isNotBlank()) " · $draw" else "")
                        ))
                    } catch (_: Exception) { }
                }
            }
        }
        return out
    }

    private val SESSION = mapOf("FP1" to "1. Training", "FP2" to "2. Training", "FP3" to "3. Training", "Qual" to "Qualifying", "Race" to "Rennen", "SS" to "Sprint-Qualifying", "Sprint" to "Sprint")

    /** F1: one event per race weekend, competitions = sessions. Every session becomes its own entry with the classification as field. */
    private fun parseRace(o: JSONObject, l: League): List<Game> {
        val out = ArrayList<Game>()
        for (e in objs(o.optJSONArray("events"))) {
            val circuit = e.optJSONObject("circuit")?.optString("fullName").orEmpty()
            for (c in objs(e.optJSONArray("competitions"))) {
                try {
                    val type = c.optJSONObject("status")?.optJSONObject("type")
                    val ab = c.optJSONObject("type")?.optString("abbreviation").orEmpty()
                    val field = objs(c.optJSONArray("competitors")).sortedBy { it.optInt("order", 999) }.map { x ->
                        val a = x.optJSONObject("athlete")
                        Entrant(x.optInt("order", 0).takeIf { it > 0 }?.toString().orEmpty(), a?.optString("displayName").orEmpty().ifBlank { a?.optString("fullName").orEmpty() },
                            a?.optJSONObject("flag")?.optString("href")?.takeIf { it.isNotBlank() }, "", "", x.optString("id"))
                    }.filter { it.name.isNotBlank() }
                    val empty = Team("", "", "", null, null, false)
                    out.add(Game(
                        c.optString("id").ifBlank { e.optString("id") + ab }, l.name, l.catName, parseDate(c.optString("date")), stateOf(type),
                        type?.optString("shortDetail").orEmpty(), empty, empty,
                        statusName = type?.optString("name").orEmpty(), venue = circuit, note = SESSION[ab] ?: ab,
                        tv = broadcastNames(c.optJSONArray("broadcasts")),
                        group = e.optString("name"), solo = true, title = e.optString("name"), field = field
                    ))
                } catch (_: Exception) { }
            }
        }
        return out
    }

    /** UFC: one event per fight card, competitions = fights (two athletes, no score). */
    private fun parseFight(o: JSONObject, l: League): List<Game> {
        val out = ArrayList<Game>()
        for (e in objs(o.optJSONArray("events"))) {
            for (c in objs(e.optJSONArray("competitions"))) {
                try {
                    val cs = objs(c.optJSONArray("competitors")).sortedBy { it.optInt("order", 9) }
                    if (cs.size < 2) continue
                    val st = c.optJSONObject("status")
                    val type = st?.optJSONObject("type")
                    val state = stateOf(type)
                    val per = st?.optInt("period", 0) ?: 0
                    val clock = st?.optString("displayClock").orEmpty()
                    val detail = if (state == 2 && per > 0) "R$per $clock".trim() else type?.optString("shortDetail").orEmpty()
                    val a = athlete(cs[0], null)
                    val b = athlete(cs[1], null)
                    if (a.name.isBlank() || b.name.isBlank()) continue
                    out.add(Game(
                        c.optString("id"), l.name, l.catName, parseDate(c.optString("date").ifBlank { e.optString("date") }), state, detail, a, b,
                        statusName = type?.optString("name").orEmpty(), clock = clock, period = per,
                        venue = c.optJSONObject("venue")?.optString("fullName").orEmpty(),
                        note = c.optJSONObject("type")?.optString("abbreviation").orEmpty(),
                        tv = c.optString("broadcast"), group = e.optString("name")
                    ))
                } catch (_: Exception) { }
            }
        }
        return out
    }

    /** Golf: one tournament per event, the field is the leaderboard (order, total to par, current round). */
    private fun parseGolf(o: JSONObject, l: League): List<Game> {
        val out = ArrayList<Game>()
        for (e in objs(o.optJSONArray("events"))) {
            try {
                val c = e.optJSONArray("competitions")?.optJSONObject(0) ?: continue
                val st = c.optJSONObject("status") ?: e.optJSONObject("status")
                val type = st?.optJSONObject("type")
                val field = objs(c.optJSONArray("competitors")).sortedBy { it.optInt("order", 999) }.take(150).map { x ->
                    val a = x.optJSONObject("athlete")
                    val rounds = objs(x.optJSONArray("linescores")).filter { it.optString("displayValue").isNotBlank() }
                    val last = rounds.lastOrNull()
                    val extra = if (last != null) "R" + last.optInt("period", rounds.size) + " " + last.optString("displayValue") else ""
                    Entrant(x.optInt("order", 0).takeIf { it > 0 }?.toString().orEmpty(), a?.optString("displayName").orEmpty().ifBlank { a?.optString("fullName").orEmpty() },
                        a?.optJSONObject("flag")?.optString("href")?.takeIf { it.isNotBlank() }, x.optString("score"), extra, x.optString("id"))
                }.filter { it.name.isNotBlank() }
                val empty = Team("", "", "", null, null, false)
                out.add(Game(
                    e.optString("id"), l.name, l.catName, parseDate(e.optString("date")), stateOf(type), type?.optString("detail").orEmpty(), empty, empty,
                    statusName = type?.optString("name").orEmpty(), period = st?.optInt("period", 0) ?: 0,
                    venue = c.optJSONObject("venue")?.optString("fullName").orEmpty(),
                    group = e.optString("name"), solo = true, title = e.optString("name"), field = field,
                    end = parseDate(e.optString("endDate"))
                ))
            } catch (_: Exception) { }
        }
        return out
    }

    /** Cricket (ESPN header scoreboard: all current series). Score is text like "261 & 90/2 (17.5 ov)". */
    private fun parseCricket(o: JSONObject, l: League): List<Game> {
        val out = ArrayList<Game>()
        for (sp in objs(o.optJSONArray("sports"))) for (lg in objs(sp.optJSONArray("leagues"))) {
            val series = lg.optString("name")
            for (e in objs(lg.optJSONArray("events"))) {
                try {
                    val cs = objs(e.optJSONArray("competitors"))
                    if (cs.size < 2) continue
                    val hc = cs.firstOrNull { it.optString("homeAway") == "home" } ?: cs[0]
                    val ac = cs.firstOrNull { it.optString("homeAway") == "away" && it !== hc } ?: cs.first { it !== hc }
                    fun t(c: JSONObject): Team {
                        val name = c.optString("displayName")
                        return Team(name, name, c.optString("abbreviation"), c.optString("logo").takeIf { it.isNotBlank() },
                            c.optString("score").takeIf { it.isNotBlank() }, c.optBoolean("winner", false), null, null, c.optString("id"))
                    }
                    val fs = e.optJSONObject("fullStatus")
                    val state = when (e.optString("status")) { "in" -> 1; "post" -> 2; else -> 0 }
                    val sum = fs?.optString("summary").orEmpty().ifBlank { e.optString("summary") }
                    out.add(Game(
                        e.optString("id"), l.name, l.catName, parseDate(e.optString("date")), state,
                        if (state == 0) "" else sum, t(hc), t(ac),
                        statusName = fs?.optJSONObject("type")?.optString("name").orEmpty(), period = e.optInt("period", 0),
                        venue = e.optString("location"), note = e.optString("description"), group = series,
                        end = parseDate(e.optString("endDate"))
                    ))
                } catch (_: Exception) { }
            }
        }
        return out
    }

    internal fun urlFor(l: League, ymd: String?): String = when (l.kind) {
        KIND_CRICKET -> "https://site.web.api.espn.com/apis/v2/scoreboard/header?sport=cricket"
        KIND_TEAM -> "https://site.api.espn.com/apis/site/v2/sports/${l.path}/scoreboard?dates=$ymd${l.query}"
        // Tennis, F1, UFC, golf: the scoreboard shows the current events; days are filtered afterwards
        else -> "https://site.api.espn.com/apis/site/v2/sports/${l.path}/scoreboard"
    }

    /** Is the game on day [ymd]? Multi-day events (golf, cricket tests) count on every day they cover. */
    fun onDay(g: Game, ymd: String, tz: TimeZone): Boolean {
        val (s, e) = dayRange(ymd, tz)
        val end = if (g.end > g.start) g.end else g.start
        return g.start < e && end >= s
    }

    /**
     * Fetches the games of [l] on day [ymd] (at most every [maxAgeMs] per league and day). On an error the last state is kept.
     * Event sports (tennis, F1, UFC, golf, cricket) have no day parameter: their current events are filtered by day.
     */
    suspend fun fetch(l: League, ymd: String, maxAgeMs: Long = 40_000): List<Game> = withContext(Dispatchers.IO) {
        val dayParam = l.kind == KIND_TEAM
        val key = l.path + "|" + (if (dayParam) ymd else "now")
        val now = System.currentTimeMillis()
        val hit = synchronized(cache) { cache[key] }
        if (hit != null && now - hit.first < maxAgeMs) {
            val all = hit.second
            return@withContext if (dayParam) all else all.filter { onDay(it, ymd, General.zone()) }
        }
        espnGate.withPermit {
            SportHttp.awaitPlayback()
            val all = load(l, key, if (dayParam) ymd else null, maxAgeMs)
            if (dayParam) all else all.filter { onDay(it, ymd, General.zone()) }
        }
    }

    /** Last loaded games of [l] for [ymd] regardless of their age (null = never loaded): shown at once while fresh data loads. */
    fun peek(l: League, ymd: String): List<Game>? {
        val dayParam = l.kind == KIND_TEAM
        val key = l.path + "|" + (if (dayParam) ymd else "now")
        val all = synchronized(cache) { cache[key] }?.second ?: return null
        return if (dayParam) all else all.filter { onDay(it, ymd, General.zone()) }
    }

    /** Current events of an event sport without day filter (fight card, tournament, race weekend). */
    suspend fun fetchCurrent(l: League, maxAgeMs: Long = 40_000): List<Game> = withContext(Dispatchers.IO) {
        if (l.kind == KIND_TEAM) emptyList() else espnGate.withPermit { SportHttp.awaitPlayback(); load(l, l.path + "|now", null, maxAgeMs) }
    }

    private fun markFailed(key: String) { synchronized(cache) { okByKey[key] = false } }

    private fun load(l: League, key: String, ymd: String?, maxAgeMs: Long): List<Game> {
        val now = System.currentTimeMillis()
        val hit = synchronized(cache) { cache[key] }
        if (hit != null && now - hit.first < maxAgeMs) return hit.second
        return try {
            val req = Request.Builder().url(urlFor(l, ymd)).header("User-Agent", "MRTV2").build()
            Net.withTimeouts(8, 12).newCall(req).execute().use { r ->
                if (!r.isSuccessful) { markFailed(key); return hit?.second ?: emptyList() }
                val body = r.body ?: run { markFailed(key); return hit?.second ?: emptyList() }
                val g = SportHttp.background {
                    android.util.JsonReader(InputStreamReader(SportHttp.throttled(body.byteStream()), Charsets.UTF_8)).use { jr ->
                        jr.isLenient = true
                        parseReader(jr, l)
                    }
                }
                synchronized(cache) {
                    if (cache.size > 300) { cache.clear(); okByKey.clear() }
                    cache[key] = now to g
                    okByKey[key] = true
                }
                g
            }
        } catch (_: PlaybackAbortException) {
            hit?.second ?: emptyList()
        } catch (_: Throwable) {
            markFailed(key)
            hit?.second ?: emptyList()
        }
    }

    /** Was there ever an answer for this league and day? (Distinguishes "no games" from "not reachable".) */
    fun hasData(l: League, ymd: String): Boolean = synchronized(cache) { cache.containsKey(l.path + "|" + (if (l.kind == KIND_TEAM) ymd else "now")) }

    // ───────── Matching to your channels ─────────

    private val GENERIC = setOf("fc", "sc", "real", "club", "city", "united", "borussia", "athletic", "atletico", "sporting", "inter", "new", "los", "san", "the")

    private val RX_MARKS = Regex("\\p{M}+")
    private val RX_NONALNUM = Regex("[^a-z0-9 ]")
    private val RX_SPACES = Regex("\\s+")

    fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(RX_MARKS, "")
            .replace(RX_NONALNUM, " ").replace(RX_SPACES, " ").trim()

    // Channel titles are normalized again and again (every card, every recomposition): remember the result
    private val normCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun normCached(s: String): String {
        normCache[s]?.let { return it }
        if (normCache.size > normCap()) normCache.clear()
        return norm(s).also { normCache[s] = it }
    }

    private fun normCap(tier: Int = Mem.knownTier()): Int = when (tier) { 0 -> 8_000; 1 -> 16_000; else -> 30_000 }

    fun clearCaches() {
        normCache.clear()
        keysCache.clear()
        matchKeysCache.clear()
        synchronized(chanCache) { chanCache.clear() }
    }

    internal fun normCacheSize(): Int = normCache.size

    private val keysCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    fun keysCached(t: Team): List<String> {
        val k = t.id + "|" + t.name + "|" + t.short + "|" + t.abbr + "|" + SportChannelMap.current().version
        return keysCache.getOrPut(k) { if (keysCache.size > 5_000) keysCache.clear(); keys(t) }
    }

    /** Search terms for a team: short name, full name, last and first word (if not too general), abbreviation, and map aliases. */
    fun keys(t: Team): List<String> {
        val out = ArrayList<String>()
        val short = norm(t.short)
        val full = norm(t.name)
        out.add(short); out.add(full)
        val last = full.split(" ").lastOrNull().orEmpty()
        if (last.length >= 5 && last !in GENERIC) out.add(last)
        val first = full.split(" ").firstOrNull().orEmpty()
        if (first.length >= 5 && first !in GENERIC) out.add(first)
        val abbr = norm(t.abbr)
        if (abbr.length >= 3 && abbr !in GENERIC) out.add(abbr)
        for (src in listOf(t.name, t.short, t.abbr).filter { it.isNotBlank() }) {
            for (a in SportChannelMap.aliasesOf(src)) {
                val n = norm(a)
                if (n.length >= 3) out.add(n)
            }
        }
        return out.filter { it.length >= 3 }.distinct()
    }

    /** Whole-word containment, same result as (" $text ").contains(" $key "), without allocating padded copies. */
    fun has(text: String, key: String): Boolean {
        if (key.isEmpty()) return false
        var i = text.indexOf(key)
        while (i >= 0) {
            val end = i + key.length
            if ((i == 0 || text[i - 1] == ' ') && (end == text.length || text[end] == ' ')) return true
            i = text.indexOf(key, i + 1)
        }
        return false
    }

    private val COLLEGE = setOf("College Football", "College Basketball", "Women's College Basketball", "College Baseball", "College Softball")
    fun isCollegeLeague(league: String): Boolean = league in COLLEGE

    private val ALL_MARKS = setOf("nba", "wnba", "nfl", "nhl", "mlb", "mls", "ncaaf", "ncaab", "ncaam", "ncaaw", "ncaa", "cfb", "cbb", "ufc")
    fun leagueMarks(league: String): Set<String> = when (league) {
        "NBA" -> setOf("nba")
        "WNBA" -> setOf("wnba")
        "NFL" -> setOf("nfl")
        "NHL" -> setOf("nhl")
        "MLB" -> setOf("mlb")
        "MLS" -> setOf("mls")
        "College Football" -> setOf("ncaaf", "cfb", "ncaa", "college")
        "College Basketball", "Women's College Basketball" -> setOf("ncaab", "ncaam", "ncaaw", "cbb", "ncaa", "college")
        "College Baseball" -> setOf("cbase", "ncaa", "college", "baseball")
        "College Softball" -> setOf("csoft", "ncaa", "college", "softball")
        else -> emptySet()
    }

    /** True when [text] names a different league than [g] ("NHL:", "NFL ", …). */
    fun otherLeague(g: Game, text: String): Boolean {
        val n = normCached(text)
        val self = leagueMarks(g.league)
        return ALL_MARKS.any { it !in self && has(n, it) }
    }

    /**
     * Keys used to pair a game with a channel or guide title.
     * Pro leagues: nicknames and the full name only — never the city alone ("Detroit") or the abbreviation ("DET", "BOS").
     * College: school names and aliases stay (titles often say "Kentucky vs App State").
     */
    fun matchKeys(g: Game, t: Team): List<String> = if (isCollegeLeague(g.league)) keys(t) else nickKeys(t)

    fun nickKeys(t: Team): List<String> {
        val full = norm(t.name)
        val short = norm(t.short)
        val parts = full.split(' ').filter { it.isNotEmpty() }
        val first = parts.firstOrNull().orEmpty()
        val last = parts.lastOrNull().orEmpty()
        val abbr = norm(t.abbr)
        val out = ArrayList<String>()
        if (full.length >= 3) out.add(full)
        if (short.length >= 3 && short != first && short != abbr && short !in GENERIC) out.add(short)
        if (parts.size >= 3) {
            val nick = parts.drop(1).joinToString(" ")
            if (nick.length >= 3 && nick !in GENERIC) out.add(nick)
        }
        if (last.length >= 5 && last !in GENERIC && parts.size >= 2) out.add(last)
        for (src in listOf(t.name, t.short).filter { it.isNotBlank() }) {
            for (a in SportChannelMap.aliasesOf(src)) {
                val n = norm(a)
                if (n.length >= 3 && n != first && n != abbr) out.add(n)
            }
        }
        return out.filter { it.length >= 3 }.distinct()
    }

    private val matchKeysCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    fun matchKeysCached(g: Game, t: Team): List<String> {
        val k = g.league + "|" + t.id + "|" + t.name + "|" + t.short + "|" + t.abbr + "|" + SportChannelMap.current().version
        return matchKeysCache.getOrPut(k) { if (matchKeysCache.size > 5_000) matchKeysCache.clear(); matchKeys(g, t) }
    }

    /** Do both teams appear in the show text, as this league's nicknames? Field events never match by team names. */
    fun matches(g: Game, text: String): Boolean {
        if (g.solo) return false
        if (otherLeague(g, text)) return false
        val n = normCached(text)
        if (!(matchKeysCached(g, g.home).any { has(n, it) } && matchKeysCached(g, g.away).any { has(n, it) })) return false
        // 2.0.18 fix: an event channel "X vs Y" must be THIS matchup: both sides have to be the game's two teams
        return !wrongOpponent(g, text)
    }

    private val VS_SEP = Regex("""\s+(?:vs\.?|v\.?|at|@)\s+""", RegexOption.IGNORE_CASE)

    /** True when [text] is an event title "X vs Y" / "X at Y" whose sides are not this game's two teams. */
    fun wrongOpponent(g: Game, text: String): Boolean {
        if (g.solo) return false
        // body = after the last '|' and the last ':' (provider prefixes), as index range, no copies
        var bs = text.lastIndexOf('|') + 1
        val c = text.lastIndexOf(':')
        if (c + 1 > bs) bs = c + 1
        // find " vs " / " vs. " / " v " / " v. " / " at " / " @ "
        var sepS = -1; var sepE = -1
        var i = bs + 1
        while (i < text.length - 1) {
            if (text[i - 1] == ' ') {
                val ch = text[i].lowercaseChar()
                var e = -1
                if (ch == '@') e = i + 1
                else if (ch == 'v') {
                    var j = i + 1
                    if (j < text.length && (text[j] == 's' || text[j] == 'S')) j++
                    if (j < text.length && text[j] == '.') j++
                    e = j
                } else if (ch == 'a' && i + 1 < text.length && (text[i + 1] == 't' || text[i + 1] == 'T')) e = i + 2
                if (e in 0 until text.length && text[e] == ' ') {
                    if (sepS >= 0) return false // more than one separator: not a simple "X vs Y"
                    sepS = i; sepE = e; i = e; continue
                }
            }
            i++
        }
        if (sepS < 0) return false
        val a = lightNorm(text, bs, sepS); val b = lightNorm(text, sepE, text.length)
        if (a.isEmpty() || b.isEmpty()) return false
        val hk = matchKeysCached(g, g.home); val ak = matchKeysCached(g, g.away)
        val oh = ownWords(g, g.home); val oa = ownWords(g, g.away)
        if (!(wordsKnown(a, oh, oa) && wordsKnown(b, oh, oa))) return true
        fun fits(side: String, keys: List<String>, own: Set<String>) = keys.any { has(side, it) } && sideOk(side, own)
        val ok = (fits(a, hk, oh) && fits(b, ak, oa)) || (fits(a, ak, oa) && fits(b, hk, oh))
        return !ok
    }

    /** Lowercase + non-alphanumerics to single spaces for [s] in [from, to) (ASCII fast path; accents fall back to norm). */
    private fun lightNorm(s: String, from: Int, to: Int): String {
        val sb = StringBuilder(maxOf(0, to - from))
        var sp = true
        for (i in from until to) {
            val c = s[i]
            if (c.code >= 128) return norm(s.substring(from, to))
            val l = c.lowercaseChar()
            if (l in 'a'..'z' || l in '0'..'9') { sb.append(l); sp = false } else if (!sp) { sb.append(' '); sp = true }
        }
        if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') sb.setLength(sb.length - 1)
        return sb.toString()
    }

    private val ownCache = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
    private fun ownWords(g: Game, t: Team): Set<String> {
        val k = t.id + "|" + t.name + "|" + t.short + "|" + t.abbr + "|" + SportChannelMap.current().version
        ownCache[k]?.let { return it }
        if (ownCache.size > 5_000) ownCache.clear()
        val own = HashSet<String>()
        for (src in listOf(t.name, t.short, t.abbr)) { own.addAll(norm(src).split(' ')); for (al in SportChannelMap.aliasesOf(src)) own.addAll(norm(al).split(' ')) }
        for (mk in matchKeysCached(g, t)) own.addAll(mk.split(' '))
        return own.also { ownCache[k] = it }
    }

    /** Words of [s] in [set], compared in place (no substrings). */
    private fun inSet(s: String, st: Int, en: Int, set: Set<String>): Boolean {
        for (w in set) {
            if (w.length != en - st) continue
            var k = 0
            while (k < w.length && w[k] == s[st + k]) k++
            if (k == w.length) return true
        }
        return false
    }

    private fun wordOk(s: String, st: Int, en: Int, o1: Set<String>, o2: Set<String>?): Boolean {
        if (en - st < 3) return true
        if ((st until en).all { s[it].isDigit() }) return true
        return inSet(s, st, en, SIDE_NOISE) || inSet(s, st, en, o1) || (o2 != null && inSet(s, st, en, o2))
    }

    private fun wordsKnown(side: String, oh: Set<String>, oa: Set<String>): Boolean {
        var st = 0
        while (st < side.length) {
            while (st < side.length && side[st] == ' ') st++
            var en = st
            while (en < side.length && side[en] != ' ') en++
            if (en > st && !wordOk(side, st, en, oh, oa)) return false
            st = en
        }
        return true
    }

    private fun sideOk(side: String, own: Set<String>): Boolean {
        var st = 0
        while (st < side.length) {
            while (st < side.length && side[st] == ' ') st++
            var en = st
            while (en < side.length && side[en] != ' ') en++
            if (en > st && !wordOk(side, st, en, own, null)) return false
            st = en
        }
        return true
    }

    private val SIDE_NOISE = setOf(
        "ncaa", "ncaaf", "ncaab", "ncaaw", "ncaam", "cfb", "cbb", "college", "football", "basketball", "baseball", "softball",
        "men", "mens", "women", "womens", "live", "game", "week", "hd", "fhd", "uhd", "sd", "4k", "espn", "acc", "sec", "btn",
        "us", "usa", "the", "and", "fc", "cf", "sc", "club", "de", "la", "el", "del", "replay", "ppv", "event", "soccer",
        "match", "round", "final", "semifinal", "quarterfinal", "bowl", "championship", "playoff", "playoffs", "cup", "league",
        "laliga", "epl", "mls", "nba", "nfl", "nhl", "mlb", "wnba", "season", "preview", "feed", "stream"
    )

    private class TokIdx(val sig: Int, val live: List<Item>, val map: HashMap<String, IntArray>)
    @Volatile private var tokIdx: TokIdx? = null

    private fun tokenIndex(live: List<Item>, sig: Int): TokIdx {
        tokIdx?.let { if (it.sig == sig && it.live === live) return it }
        val tmp = HashMap<String, ArrayList<Int>>()
        for (i in live.indices) {
            val n = normCached(live[i].title)
            if (n.isEmpty()) continue
            var st = 0
            while (st < n.length) {
                while (st < n.length && n[st] == ' ') st++
                var en = st
                while (en < n.length && n[en] != ' ') en++
                if (en > st) tmp.getOrPut(n.substring(st, en)) { ArrayList<Int>() }.add(i)
                st = en
            }
        }
        val map = HashMap<String, IntArray>(tmp.size)
        for ((w, l) in tmp) map[w] = l.toIntArray()
        return TokIdx(sig, live, map).also { tokIdx = it }
    }

    /** Positions of channels whose title contains every word of at least one key of [t]; null if [t] has no usable key. */
    private fun sideBits(g: Game, t: Team, idx: TokIdx, size: Int): java.util.BitSet? {
        val keys = matchKeysCached(g, t).filter { it.isNotBlank() }
        if (keys.isEmpty()) return null
        val bits = java.util.BitSet(size)
        for (k in keys) {
            var best: IntArray? = null
            var missing = false
            for (w in k.split(' ')) {
                if (w.isEmpty()) continue
                val arr = idx.map[w]
                if (arr == null) { missing = true; break }
                if (best == null || arr.size < best.size) best = arr
            }
            if (!missing && best != null) for (i in best) bits.set(i)
        }
        return bits
    }

    /** Channel positions that could name both teams, ascending; null = use the full scan. */
    private fun candidates(g: Game, idx: TokIdx, size: Int): IntArray? {
        if (g.solo) return IntArray(0)
        val h = sideBits(g, g.home, idx, size) ?: return null
        val a = sideBits(g, g.away, idx, size) ?: return null
        h.and(a)
        val out = IntArray(h.cardinality())
        var j = 0
        var b = h.nextSetBit(0)
        while (b >= 0) { out[j++] = b; b = h.nextSetBit(b + 1) }
        return out
    }

    private val chanCache = HashMap<String, Pair<Int, List<Item>>>()

    /** Channels of [live] whose name shows this game. The result is remembered per game as long as the channel list stays the same. */
    fun channelsFor(g: Game, live: List<Item>): List<Item> {
        val k = g.key
        val sig = System.identityHashCode(live) * 31 + live.size
        synchronized(chanCache) { chanCache[k]?.let { if (it.first == sig) return it.second } }
        // 2.0.18 fix: check only channels whose title contains a word of each team (token index built once per
        // channel list) instead of testing every sports channel for every game. Same result, far less garbage.
        val idx = tokenIndex(live, sig)
        val cand = candidates(g, idx, live.size)
        val found = if (cand == null) live.filter { matches(g, it.title) } else cand.filter { matches(g, live[it].title) }.map { live[it] }
        // Same event listed on many numbered feeds: one per distinct title, at most 60 (the final list is capped at 30)
        val seenT = HashSet<String>()
        val uniq = found.filter { seenT.add(it.title.trim().lowercase()) }
        val r = if (uniq.size > 60) uniq.take(60) else uniq
        synchronized(chanCache) { if (chanCache.size > 600) chanCache.clear(); chanCache[k] = sig to r }
        return r
    }
}

/** Favorite teams (per profile). Key = normalized team name. Details for the hub (logo, league) are in [SportHubFavs]. */
object SportFavs {
    /** Favorite teams by name only (saved before 2.0.7, or where no league is known): count in every sport. */
    val keys = mutableStateListOf<String>()
    /**
     * MR TV 2 (2.0.7): favorite teams per league ("<league path>::<name>"), so Kentucky saved under College Basketball
     * and under College Football are two favorites and removing one keeps the other.
     */
    val scoped = mutableStateListOf<String>()
    private var inited = false
    private fun prefs(c: Context) = Profiles.sp(c, "ipvio_sportfavs")

    fun init(c: Context) {
        if (inited) return
        inited = true
        keys.addAll((prefs(c).getString("k", "") ?: "").split("|").filter { it.isNotBlank() })
        scoped.addAll((prefs(c).getString("sk", "") ?: "").split("\n").filter { it.isNotBlank() })
    }

    private fun persist(c: Context) {
        prefs(c).edit().putString("k", keys.joinToString("|")).putString("sk", scoped.joinToString("\n")).apply()
    }

    fun key(t: SportData.Team) = SportData.norm(t.name)
    fun scopedKey(path: String, t: SportData.Team) = SportFavLogic.scoped(path, key(t))
    /** Saved by name (old favorite) – true in every sport. */
    fun has(t: SportData.Team) = t.name.isNotBlank() && key(t) in keys
    /** Favorite in this league (or an old name-only favorite). */
    fun hasIn(path: String?, t: SportData.Team) = t.name.isNotBlank() && (has(t) || (path != null && scopedKey(path, t) in scoped))
    /** Favorite in any league (star in lists without a league context). */
    fun hasAny(t: SportData.Team) = t.name.isNotBlank() && (has(t) || key(t).let { k -> scoped.any { SportFavLogic.nameOf(it) == k } })
    fun isFavGame(g: SportData.Game): Boolean {
        if (g.solo) return false
        val path = SportData.leagueOf(g)?.path
        return hasIn(path, g.home) || hasIn(path, g.away)
    }
    fun isEmpty() = keys.isEmpty() && scoped.isEmpty()
    fun count() = keys.size + scoped.size

    fun toggle(c: Context, t: SportData.Team) {
        init(c)
        val k = key(t)
        if (!keys.remove(k)) keys.add(k)
        persist(c)
    }

    /** Toggle [t] as a favorite of league [path]. An old name-only favorite is removed (it was shown as saved here). */
    fun toggleIn(c: Context, path: String, t: SportData.Team) {
        init(c)
        val sk = scopedKey(path, t)
        when {
            scoped.remove(sk) -> {}
            keys.remove(key(t)) -> {}
            else -> scoped.add(sk)
        }
        persist(c)
    }

    /** Moves old name-only favorites whose league is known ([known] = name key → league path) to per-league favorites. */
    fun migrate(c: Context, known: Map<String, String>) {
        init(c)
        val r = SportFavLogic.migrate(keys.toList(), scoped.toList(), known)
        if (r.first == scoped.toList() && r.second == keys.toList()) return
        scoped.clear(); scoped.addAll(r.first)
        keys.clear(); keys.addAll(r.second)
        persist(c)
    }

    internal fun resetForTest() { inited = false; keys.clear(); scoped.clear() }
}

/** MR TV 2 (2.0.7): pure helpers for per-league team favorites (unit-tested). */
object SportFavLogic {
    const val SEP = "::"
    fun scoped(path: String, nameKey: String) = path + SEP + nameKey
    fun nameOf(scopedKey: String) = scopedKey.substringAfter(SEP)
    fun pathOf(scopedKey: String) = scopedKey.substringBefore(SEP)

    /**
     * Old favorites were saved by name only, plus a Team Center entry with the league it was saved from.
     * Returns (scoped, remaining name-only): a name with a known league becomes that league's favorite; names without
     * a known league stay name-only (they keep matching every sport, as before).
     */
    fun migrate(global: List<String>, scoped: List<String>, known: Map<String, String>): Pair<List<String>, List<String>> {
        val outScoped = scoped.toMutableList()
        val left = ArrayList<String>()
        for (k in global) {
            val p = known[k]
            if (p.isNullOrBlank()) { left.add(k); continue }
            val sk = scoped(p, k)
            if (sk !in outScoped) outScoped.add(sk)
        }
        return outScoped to left
    }
}

/** Channel chosen by hand per game ("Correct channel", per profile). Key = game ID|league, value = channel ID. */
object SportFix {
    val map = androidx.compose.runtime.mutableStateMapOf<String, String>()
    private var inited = false
    private fun prefs(c: Context) = Profiles.sp(c, "ipvio_sportfix")
    fun key(g: SportData.Game) = g.id + "|" + g.league

    fun init(c: Context) {
        if (inited) return
        inited = true
        (prefs(c).getString("m", "") ?: "").split("\n").forEach { l ->
            val i = l.indexOf('\t')
            if (i > 0) map[l.substring(0, i)] = l.substring(i + 1)
        }
    }

    fun set(c: Context, g: SportData.Game, chId: String?) {
        init(c)
        if (chId == null) map.remove(key(g)) else map[key(g)] = chId
        prefs(c).edit().putString("m", map.entries.joinToString("\n") { it.key + "\t" + it.value }).apply()
        SportWatch.noteAssignment()
    }
}

/** Which leagues appear in the sports area (per profile). Default: all. Deselected leagues are not queried either. */
object SportLeagues {
    val off = androidx.compose.runtime.mutableStateListOf<String>()
    private var inited = false
    private fun prefs(c: Context) = Profiles.sp(c, "ipvio_sportleagues")

    fun init(c: Context) {
        if (inited) return
        inited = true
        off.addAll((prefs(c).getString("off", "") ?: "").split("|").filter { it.isNotBlank() })
    }

    fun on(l: SportData.League) = l.name !in off
    /** User has not turned this league off, and it is in season (or already has games). */
    fun visible(l: SportData.League, nowMs: Long = System.currentTimeMillis(), hasGames: Boolean = false): Boolean =
        on(l) && SportSeason.inSeason(l, nowMs, hasGames)
    fun enabled(nowMs: Long = System.currentTimeMillis()): List<SportData.League> =
        SportData.LEAGUES.filter { visible(it, nowMs) }

    fun toggle(c: Context, l: SportData.League) {
        init(c)
        if (!off.remove(l.name)) off.add(l.name)
        prefs(c).edit().putString("off", off.joinToString("|")).apply()
    }
}
