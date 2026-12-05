package com.ipvio.stream

import java.util.Calendar
import java.util.TimeZone

/**
 * When a league is in season (US, America/New_York). Off-season leagues are hidden from Sports
 * and are not fetched, and they come back on their own when the window opens or when games are already loaded.
 * A league the user turned off in settings stays off.
 */
object SportSeason {
    val ZONE: TimeZone = TimeZone.getTimeZone("America/New_York")

    /**
     * Inclusive month window (1–12). Ranges that wrap the new year are allowed (e.g. 8 to 2 = Aug–Feb).
     * null = year-round.
     */
    fun monthsOf(name: String): IntRange? = when (name) {
        "NFL" -> 8..2
        "College Football" -> 8..1
        "NBA" -> 10..6
        "College Basketball", "Women's College Basketball" -> 11..4
        "WNBA" -> 5..10
        "MLB" -> 3..11
        "College Baseball", "College Softball" -> 2..6
        "NHL" -> 10..6
        "MLS" -> 2..11
        "Premier League", "LaLiga", "Serie A", "Ligue 1", "Bundesliga", "2. Bundesliga",
        "Champions League", "Europa League" -> 8..5
        "Formula 1" -> 3..12
        "PGA Tour", "ATP", "WTA", "UFC" -> null
        else -> if (SportData.league(name)?.sport == "soccer") 8..5 else null
    }

    fun monthIn(window: IntRange, month: Int): Boolean {
        val a = window.first; val b = window.last
        return if (a <= b) month in a..b else month >= a || month <= b
    }

    fun inSeason(name: String, nowMs: Long, hasGames: Boolean = false): Boolean {
        if (hasGames) return true
        val w = monthsOf(name) ?: return true
        val cal = Calendar.getInstance(ZONE)
        cal.timeInMillis = nowMs
        return monthIn(w, cal.get(Calendar.MONTH) + 1)
    }

    fun inSeason(l: SportData.League, nowMs: Long, hasGames: Boolean = false): Boolean =
        inSeason(l.name, nowMs, hasGames)
}
