package com.ipvio.stream

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Fantasy points on the Sports team Roster page (2.0.7). Public ESPN fantasy "league defaults" (no league, no login):
 * NFL = PPR (ffl leaguedefaults/3): this week's projection (statSourceId 1) and actual points (statSourceId 0), plus the D/ST line.
 * NBA = points league (fba leaguedefaults/2): season projection per game and the sum of this week's game days.
 * MLB = points league (flb leaguedefaults/1): season projection per game and the sum of this week's games.
 * Only these three leagues; any other roster hides the column. Loaded when the Roster tab is open, off the main thread, cached.
 */
object SportFantasy {
    const val NFL = 1
    const val NBA = 2
    const val MLB = 3
    /** D/ST "player": position 16; its id is -(16000 + ESPN team id) (checked for all 32 teams, no exceptions in 2026). */
    const val DST_POS = 16
    fun dstId(teamId: Int) = -(16000 + teamId)

    /** proj/actual null = no value (shown as a dash). */
    class Line(val proj: Double?, val actual: Double?)
    class Table(val kind: Int, val byId: Map<String, Line>, val dst: Line?)

    fun kindOf(path: String): Int = when (path) {
        "football/nfl" -> NFL
        "basketball/nba" -> NBA
        "baseball/mlb" -> MLB
        else -> 0
    }

    private const val BASE = "https://lm-api-reads.fantasy.espn.com/apis/v3/games"
    private fun game(kind: Int) = when (kind) { NFL -> "ffl"; NBA -> "fba"; else -> "flb" }
    private fun defaults(kind: Int) = when (kind) { NFL -> 3; NBA -> 2; else -> 1 }
    internal fun gamePath(kind: Int) = game(kind)
    internal fun defaultsId(kind: Int) = defaults(kind)

    // ── pure parts (unit-tested) ──
    /** (season, current scoring period) from /apis/v3/games/{ffl|fba}. */
    fun parseSeason(o: JSONObject?): Pair<Int, Int>? {
        val cs = o?.optJSONObject("currentSeason") ?: return null
        val season = cs.optInt("id", 0)
        val period = cs.optJSONObject("currentScoringPeriod")?.optInt("id", 0) ?: 0
        return if (season > 0 && period > 0) season to period else null
    }

    /** The X-Fantasy-Filter: one team; stats limited to what is shown (keeps the answer small). A limit needs a sort. */
    fun filter(kind: Int, teamId: Int, week: Int, gameIds: List<String>, season: Int): String {
        val stats = if (kind == NFL) "\"filterStatsForCurrentSeasonScoringPeriodId\":{\"value\":[$week]},"
        else "\"filterStatsForExternalIds\":{\"value\":[" + (listOf(season.toString()) + gameIds.filter { it.all(Char::isDigit) && it.isNotEmpty() }).joinToString(",") + "]}," +
            "\"filterStatsForSourceIds\":{\"value\":[0,1]},\"filterStatsForSplitTypeIds\":{\"value\":[0,5]},"
        return "{\"players\":{\"filterProTeamIds\":{\"value\":[$teamId]},$stats\"limit\":80,\"sortPercOwned\":{\"sortPriority\":1,\"sortAsc\":false}}}"
    }

    private fun num(s: JSONObject, key: String): Double? = s.optDouble(key, Double.NaN).takeIf { !it.isNaN() }

    /** NFL: week projection and actual by athlete id; the D/ST line separately. Stats of other seasons/weeks are ignored. */
    fun parseNfl(o: JSONObject?, season: Int, week: Int, teamId: Int): Table? {
        val ps = o?.optJSONArray("players") ?: return null
        val map = HashMap<String, Line>()
        var dst: Line? = null
        for (i in 0 until ps.length()) {
            val pl = ps.optJSONObject(i)?.optJSONObject("player") ?: continue
            var proj: Double? = null; var act: Double? = null
            val st = pl.optJSONArray("stats")
            for (k in 0 until (st?.length() ?: 0)) {
                val s = st!!.optJSONObject(k) ?: continue
                if (s.optInt("seasonId") != season || s.optInt("scoringPeriodId") != week || s.optInt("statSplitTypeId") != 1) continue
                when (s.optInt("statSourceId", -1)) { 1 -> proj = num(s, "appliedTotal"); 0 -> act = num(s, "appliedTotal") }
            }
            // MR TV 2 (2.0.9): a bye week (or no game) comes as 0 projected and 0 / no points: show dashes, not "0.0"
            if ((proj ?: 0.0) == 0.0 && (act ?: 0.0) == 0.0) { proj = null; act = null }
            val line = Line(proj, act)
            if (pl.optInt("defaultPositionId") == DST_POS && (pl.optInt("proTeamId") == teamId || pl.optInt("id") == dstId(teamId))) dst = line
            else map[pl.optLong("id").toString()] = line
        }
        return if (map.isEmpty() && dst == null) null else Table(NFL, map, dst)
    }

    /** NBA: season projection per game (source 1, split 0) and the sum of this week's game days (source 0, split 5, game ids). */
    fun parseNba(o: JSONObject?, season: Int, weekGames: Set<String>): Table? {
        val ps = o?.optJSONArray("players") ?: return null
        val map = HashMap<String, Line>()
        for (i in 0 until ps.length()) {
            val pl = ps.optJSONObject(i)?.optJSONObject("player") ?: continue
            var proj: Double? = null; var sum = 0.0; var any = false
            val st = pl.optJSONArray("stats")
            for (k in 0 until (st?.length() ?: 0)) {
                val s = st!!.optJSONObject(k) ?: continue
                if (s.optInt("seasonId") != season) continue
                val src = s.optInt("statSourceId", -1); val split = s.optInt("statSplitTypeId", -1)
                if (src == 1 && split == 0 && s.optString("externalId") == season.toString()) proj = num(s, "appliedAverage")
                if (src == 0 && split == 5 && s.optString("externalId") in weekGames) num(s, "appliedTotal")?.let { sum += it; any = true }
            }
            map[pl.optLong("id").toString()] = Line(proj, if (any) sum else null)
        }
        return if (map.isEmpty()) null else Table(NBA, map, null)
    }

    /** MLB: same points-league shape as NBA (season projection per game, sum of this week's games). */
    fun parseMlb(o: JSONObject?, season: Int, weekGames: Set<String>): Table? =
        parseNba(o, season, weekGames)?.let { Table(MLB, it.byId, null) }

    /** Monday 00:00 (US Eastern, like ESPN fantasy weeks) of the week containing [nowSec], in seconds. */
    fun weekStart(nowSec: Long): Long {
        val c = Calendar.getInstance(TimeZone.getTimeZone("America/New_York"), Locale.US)
        c.timeInMillis = nowSec * 1000
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        val back = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7   // Mon=0 … Sun=6
        c.add(Calendar.DAY_OF_MONTH, -back)
        return c.timeInMillis / 1000
    }

    /** This week's games of the team that have started (live or final) – the NBA week sum covers these. */
    fun weekGames(games: List<SportData.Game>, nowSec: Long): List<SportData.Game> {
        val from = weekStart(nowSec); val to = from + 7 * 86400
        return games.filter { it.start in from until to && it.state >= 1 }.distinctBy { it.id }
    }

    /** Refresh only while one of the team's games is live. */
    fun live(games: List<SportData.Game>) = games.any { it.state == 1 }

    /** "12.4", or a dash when there is no value (before the game, bye week, no projection). */
    fun fmt(v: Double?): String = if (v == null) "–" else String.format(Locale.US, "%.1f", v)

    /** Column titles (German source texts, DictMrtv). */
    fun heads(kind: Int): Pair<String, String> = if (kind == NFL) "Prognose" to "Punkte" else "Ø Prognose" to "Diese Woche"

    // ── network + cache ──
    private val seasons = HashMap<Int, Pair<Long, Pair<Int, Int>>>()
    private val tables = HashMap<String, Pair<Long, Table>>()
    private val failed = HashMap<String, Long>()
    const val SEASON_MS = 6 * 3600_000L
    const val LIVE_MS = 60_000L
    const val IDLE_MS = 15 * 60_000L
    const val FAIL_MS = 10 * 60_000L

    /** Replaceable for tests: (url, X-Fantasy-Filter or null) → JSON or null. Never called on the main thread. */
    @Volatile var http: (String, String?) -> JSONObject? = { url, f ->
        runCatching {
            val b = Request.Builder().url(url).header("User-Agent", "MRTV2").header("Accept", "application/json")
            if (f != null) b.header("X-Fantasy-Filter", f)
            Net.withTimeouts(6, 8).newCall(b.build()).execute().use { r -> if (r.isSuccessful) JSONObject(r.body?.string().orEmpty()) else null }
        }.getOrNull()
    }

    private fun season(kind: Int, now: Long): Pair<Int, Int>? {
        synchronized(seasons) { seasons[kind]?.let { if (now - it.first in 0 until SEASON_MS) return it.second } }
        val s = parseSeason(http("$BASE/${game(kind)}", null)) ?: return null
        synchronized(seasons) { seasons[kind] = now to s }
        return s
    }

    /** Fantasy table for the team, or null (league without fantasy, ESPN down, format changed). Never throws. */
    suspend fun fetch(path: String, teamId: String, games: List<SportData.Game>, now: Long = System.currentTimeMillis()): Table? {
        val kind = kindOf(path)
        val tid = teamId.toIntOrNull() ?: return null
        if (kind == 0) return null
        val wk = weekGames(games, now / 1000)
        val key = "$kind|$tid|" + wk.joinToString(",") { it.id }
        val maxAge = if (live(games)) LIVE_MS else IDLE_MS
        synchronized(tables) {
            tables[key]?.let { if (now - it.first in 0 until maxAge) return it.second }
            failed[key]?.let { if (now - it in 0 until FAIL_MS) return tables[key]?.second }
        }
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(15_000) {
                runCatching {
                    val (season, period) = season(kind, now) ?: return@runCatching null
                    val f = filter(kind, tid, period, wk.map { it.id }, season)
                    val url = "$BASE/${game(kind)}/seasons/$season/segments/0/leaguedefaults/${defaults(kind)}?view=kona_player_info" +
                        (if (kind == NFL) "&scoringPeriodId=$period" else "")
                    val o = http(url, f)
                    when (kind) {
                        NFL -> parseNfl(o, season, period, tid)
                        MLB -> parseMlb(o, season, wk.map { it.id }.toSet())
                        else -> parseNba(o, season, wk.map { it.id }.toSet())
                    }
                }.getOrNull()
            }.also { t ->
                synchronized(tables) {
                    if (t != null) { if (tables.size > 40) tables.clear(); tables[key] = now to t; failed.remove(key) } else failed[key] = now
                }
            } ?: synchronized(tables) { tables[key]?.second }
        }
    }

    internal fun clearForTest() { synchronized(seasons) { seasons.clear() }; synchronized(tables) { tables.clear(); failed.clear() } }
}
