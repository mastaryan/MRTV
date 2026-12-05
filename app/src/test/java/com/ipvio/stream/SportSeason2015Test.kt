package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** 2.0.15: off-season leagues are hidden and return when their season starts. */
class SportSeason2015Test {
    private fun at(year: Int, month: Int, day: Int = 15): Long {
        val c = Calendar.getInstance(TimeZone.getTimeZone("America/New_York"))
        c.clear()
        c.set(year, month - 1, day, 12, 0, 0)
        return c.timeInMillis
    }

    @Test fun nflHiddenInMay_returnsInSeptember() {
        val may = at(2026, 5)
        val sep = at(2026, 9)
        assertFalse(SportSeason.inSeason("NFL", may))
        assertTrue(SportSeason.inSeason("NFL", sep))
        assertFalse(SportLeagues.visible(SportData.league("NFL")!!, may))
        assertTrue(SportLeagues.visible(SportData.league("NFL")!!, sep))
        assertFalse(SportLeagues.enabled(may).any { it.name == "NFL" })
        assertTrue(SportLeagues.enabled(sep).any { it.name == "NFL" })
    }

    @Test fun mlbHiddenInJanuary_returnsInApril() {
        assertFalse(SportSeason.inSeason("MLB", at(2026, 1)))
        assertTrue(SportSeason.inSeason("MLB", at(2026, 4)))
        assertTrue(SportSeason.inSeason("MLB", at(2026, 11, 1)))
        assertFalse(SportSeason.inSeason("MLB", at(2026, 12)))
    }

    @Test fun soccerHiddenInJuly_returnsInAugust() {
        assertFalse(SportSeason.inSeason("Premier League", at(2026, 7)))
        assertTrue(SportSeason.inSeason("Premier League", at(2026, 8)))
        assertTrue(SportSeason.inSeason("Premier League", at(2027, 5)))
        assertFalse(SportSeason.inSeason("Premier League", at(2026, 6)))
    }

    @Test fun yearRoundLeaguesStayVisible() {
        for (name in listOf("UFC", "PGA Tour", "ATP", "WTA")) {
            assertTrue(name, SportSeason.inSeason(name, at(2026, 1)))
            assertTrue(name, SportSeason.inSeason(name, at(2026, 7)))
        }
    }

    @Test fun gamesAlreadyLoadedKeepALeagueVisible() {
        assertTrue(SportSeason.inSeason("NFL", at(2026, 5), hasGames = true))
        assertFalse(SportSeason.inSeason("NFL", at(2026, 5), hasGames = false))
    }

    @Test fun userOffStaysOffEvenInSeason() {
        val nfl = SportData.league("NFL")!!
        val prev = SportLeagues.off.toList()
        try {
            if (nfl.name !in SportLeagues.off) SportLeagues.off.add(nfl.name)
            assertFalse(SportLeagues.visible(nfl, at(2026, 9)))
        } finally {
            SportLeagues.off.clear()
            SportLeagues.off.addAll(prev)
        }
    }
}
