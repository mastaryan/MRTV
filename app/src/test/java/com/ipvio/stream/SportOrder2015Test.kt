package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test

/** 2.0.15: Sports rail and overview are US-first — NFL leads, soccer is last. */
class SportOrder2015Test {
    @Test fun railStartsWithNflAndEndsWithSoccer() {
        val labels = SportRailLogic.entries().map { SportRailLogic.label(it) }
        assertEquals("All", labels.first())
        assertEquals("NFL", labels[1])
        assertEquals("Soccer", labels.last())
        assertEquals(labels, listOf("All", "NFL", "NBA", "CFB", "CBB", "MLB", "NHL", "WCBB", "WNBA", "CBASE", "CSOFT", "MLS", "Golf", "UFC", "Tennis", "F1", "Soccer"))
    }

    @Test fun overviewPopularIsUsFirstSoccerLast() {
        assertEquals("NFL", SportData.POPULAR.first())
        assertEquals("Bundesliga", SportData.POPULAR.last())
        assertTrue(SportData.POPULAR.indexOf("NFL") < SportData.POPULAR.indexOf("NBA"))
        assertTrue(SportData.POPULAR.indexOf("MLS") < SportData.POPULAR.indexOf("Premier League"))
        assertTrue(SportData.POPULAR.indexOf("Premier League") < SportData.POPULAR.indexOf("Champions League"))
        assertTrue(SportData.POPULAR.indexOf("LaLiga") < SportData.POPULAR.indexOf("Bundesliga"))
        val keys = SportData.SPORTS.map { it.key }
        assertEquals(keys.toSet(), setOf("nfl", "nba", "cfb", "cbb", "mlb", "nhl", "wcbb", "wnba", "cbase", "csoft", "mls", "golf", "ufc", "tennis", "f1", "soccer"))
        assertEquals("soccer", keys.last())
        assertEquals("nfl", keys.first())
    }
}
