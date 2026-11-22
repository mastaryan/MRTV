package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 2.0.12: a game's listed network (CBS, SEC Network, …) matches regional/affiliate channel names,
 * including prefixes/suffixes, and prefers the user's My Locals affiliate when several match.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SportBroadcast2012Test {
    private var n = 0
    private fun ch(title: String, group: String = "|NA| USA GENERAL") =
        Item("b${n++}", Kind.LIVE, title, null, "http://t.invalid/${n}.ts", null, group)

    private fun team(name: String, short: String) = SportData.Team(name, short, "", null, null, false)
    private fun game(league: String, home: String, away: String, tv: String, hs: String = home, as_: String = away) =
        SportData.Game(league + home + tv, league, if (league == "College Football") "College Football" else if (league.startsWith("College")) "College-Basketball" else "American Football",
            1_800_000_000L, 0, "", team(home, hs), team(away, as_), tv = tv)

    @Test fun keys_normalizePrefixesSuffixesAndAffiliates() {
        assertEquals(setOf("SECN"), SportBroadcast.keysOf("SP - SEC NETWORK HD"))
        assertEquals(setOf("CBS"), SportBroadcast.keysOf("USA CBS New York"))
        assertEquals(setOf("CBS"), SportBroadcast.keysOf("CBS (WCBS) New York"))
        assertEquals(setOf("CBS"), SportBroadcast.keysOf("|NA| CBS 4K"))
        assertEquals(setOf("ESPN2"), SportBroadcast.keysOf("ESPN2 FHD"))
        assertFalse("ESPN2 is not also ESPN", "ESPN" in SportBroadcast.keysOf("ESPN2 HD"))
        assertEquals(setOf("FS1"), SportBroadcast.keysOf("FOX SPORTS 1"))
        assertFalse("FS1 is not also FOX", "FOX" in SportBroadcast.keysOf("FOX SPORTS 1"))
        assertEquals(setOf("NFLN"), SportBroadcast.keysOf("NFL NETWORK HD"))
        assertEquals(setOf("SECN", "ESPN"), SportBroadcast.broadcastKeys("SEC Network, ESPN"))
    }

    @Test fun cbsGame_matchesEveryCbsAffiliate_prefersLocal() {
        val live = listOf(
            ch("USA CBS Los Angeles"),
            ch("CBS (WCBS) New York"),
            ch("USA CBS Chicago"),
            ch("SP - SEC NETWORK HD"),
            ch("USA NBC New York")
        )
        val g = game("NFL", "Kansas City Chiefs", "Buffalo Bills", "CBS", "Chiefs", "Bills")
        val hits = SportBroadcast.channelsForGame(g.league, g.tv, live, listOf("New York", "WCBS"))
        assertEquals(listOf("CBS (WCBS) New York", "USA CBS Los Angeles", "USA CBS Chicago"), hits.map { it.title })
        SportWatch.setSlots(emptyList())
        SportWatch.setLocalHints(listOf("New York", "WCBS"))
        val resolved = SportWatch.resolve(g, live)
        assertTrue(resolved.any { it.ch.title.contains("CBS") && it.why == 4 })
        assertEquals("CBS (WCBS) New York", resolved.first { it.why == 4 }.ch.title)
        SportWatch.setLocalHints(emptyList())
    }

    @Test fun kentuckyMissouri_matchesSecNetwork() {
        val live = listOf(
            ch("SP - SEC NETWORK HD", "|NA| USA SPORTS"),
            ch("USA ESPN HD", "|NA| USA SPORTS"),
            ch("USA CBS Chicago"),
            ch("NCAA KENTUCKY WILDCATS", "|NA| USA NCAA")
        )
        val g = game("College Football", "Kentucky Wildcats", "Missouri Tigers", "SEC Network", "Kentucky", "Missouri")
        val net = SportBroadcast.channelsForGame(g.league, g.tv, live)
        assertEquals(listOf("SP - SEC NETWORK HD"), net.map { it.title })
        SportWatch.setSlots(emptyList())
        SportWatch.setLocalHints(emptyList())
        val hits = SportWatch.resolve(g, live)
        assertTrue("SEC Network must be a hit", hits.any { it.ch.title == "SP - SEC NETWORK HD" })
    }

    @Test fun nflGrouped_collegeCatsSplit() {
        assertEquals("American Football", SportData.league("NFL")!!.catName)
        assertEquals("College Football", SportData.league("College Football")!!.catName)
        assertEquals("College-Basketball", SportData.league("College Basketball")!!.catName)
        assertEquals("College Football", SportLogic.catName(SportLogic.catIndex("College Football")))
        assertTrue(SportWatch.groupNamesLeague("|NA| USA NCAA", SportWatch.leagueWords(game("College Football", "A", "B", ""))!!))
        assertTrue(SportWatch.groupNamesLeague("|NA| USA COLLEGE FOOTBALL", SportWatch.leagueWords(game("College Football", "A", "B", ""))!!))
        assertFalse(SportWatch.groupNamesLeague("|NA| USA COLLEGE BASKETBALL", SportWatch.leagueWords(game("College Football", "A", "B", ""))!!))
        assertTrue(SportWatch.groupNamesLeague("|NA| USA COLLEGE BASKETBALL", SportWatch.leagueWords(game("College Basketball", "A", "B", "", "A", "B"))!!))
        assertFalse(SportWatch.groupNamesLeague("|NA| USA COLLEGE FOOTBALL", SportWatch.leagueWords(game("College Basketball", "A", "B", "", "A", "B"))!!))
    }

    @Test fun broadcastNames_joinsEveryNetwork() {
        val arr = org.json.JSONArray("""[{"names":["CBS","NFL Network"]},{"names":["ESPN"]}]""")
        assertEquals("CBS, NFL Network, ESPN", SportData.broadcastNames(arr))
    }
}
