package com.ipvio.stream

import com.ipvio.stream.SportCatKind.BASEBALL
import com.ipvio.stream.SportCatKind.BASKETBALL
import com.ipvio.stream.SportCatKind.FIGHT
import com.ipvio.stream.SportCatKind.FOOTBALL
import com.ipvio.stream.SportCatKind.GOLF
import com.ipvio.stream.SportCatKind.HOCKEY
import com.ipvio.stream.SportCatKind.OTHER
import com.ipvio.stream.SportCatKind.RACING
import com.ipvio.stream.SportCatKind.SOCCER
import com.ipvio.stream.SportCatKind.TENNIS
import org.junit.Assert.assertEquals
import org.junit.Test

/** 2.0.8: sport icon of a Live TV sports category, chosen from the category name. */
class SportCatIcon208Test {
    private fun check(vararg cases: Pair<String, String>) {
        val wrong = cases.filter { (n, k) -> SportCatKind.of(n) != k }.map { (n, k) -> "$n: expected $k, got ${SportCatKind.of(n)}" }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun trickyNames() = check(
        "USA | NFL" to FOOTBALL, "NBA TV" to BASKETBALL, "ESPN+ NHL" to HOCKEY, "Premier League" to SOCCER,
        "Football UK" to SOCCER, "College Football" to FOOTBALL, "Sports 24/7" to OTHER
    )

    @Test fun americanFootball() = check(
        "NFL Sunday Ticket" to FOOTBALL, "NCAAF" to FOOTBALL, "US: American Football" to FOOTBALL, "USA | Football" to FOOTBALL,
        "NCAA Football" to FOOTBALL
    )

    @Test fun basketballHockeyBaseball() = check(
        "WNBA" to BASKETBALL, "NCAAB" to BASKETBALL, "US| College Basketball" to BASKETBALL, "Basketball" to BASKETBALL,
        "Basketball Champions League" to BASKETBALL, "NBA League Pass" to BASKETBALL,
        "NHL Center Ice" to HOCKEY, "Hockey" to HOCKEY, "Ice Hockey" to HOCKEY,
        "MLB Extra Innings" to BASEBALL, "Baseball" to BASEBALL, "NCAA Softball" to BASEBALL, "Softball" to BASEBALL
    )

    @Test fun soccer() = check(
        "MLS Season Pass" to SOCCER, "EPL" to SOCCER, "UK: Premier League" to SOCCER, "LaLiga" to SOCCER, "La Liga" to SOCCER,
        "Bundesliga" to SOCCER, "Serie A" to SOCCER, "Ligue 1" to SOCCER, "UEFA Champions League" to SOCCER,
        "Soccer" to SOCCER, "Futbol" to SOCCER, "Sky Sports Football" to SOCCER, "USA | Soccer" to SOCCER, "US: Football Liga MX" to SOCCER
    )

    @Test fun optionalSportsAndNeutral() = check(
        "PGA Tour" to GOLF, "Golf" to GOLF, "Tennis" to TENNIS, "ATP / WTA" to TENNIS,
        "UFC" to FIGHT, "Boxing" to FIGHT, "WWE" to FIGHT, "F1" to RACING, "NASCAR" to RACING, "Formula 1" to RACING,
        "USA | ESPN" to OTHER, "Fox Sports" to OTHER, "Sports" to OTHER, "" to OTHER, "Cricket" to OTHER
    )

    @Test fun everyKindHasADistinctName() = assertEquals(SportCatKind.ALL.size, SportCatKind.ALL.toSet().size)
}
