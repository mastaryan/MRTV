package com.ipvio.stream

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * MR TV 2 (2.0.7): Watch Live also finds a team's own channel ("NBA BOSTON CELTICS" in "|NA| USA NBA") for a game of
 * that league, labeled "Team channel"; Assign channel lists both teams' channels and the league category first.
 * Channel and category names are the real panel's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SportTeamChannel207Test {
    private var n = 0
    private fun ch(title: String, group: String) = Item("c${n++}", Kind.LIVE, title, null, "http://t.invalid/${n}.ts", null, group)
    private fun team(name: String, short: String) = SportData.Team(name, short, "", null, null, false)
    private fun game(league: String, home: SportData.Team, away: SportData.Team, id: String = league + home.short) =
        SportData.Game(id, league, "", 1_800_000_000L, 0, "", home, away)

    private val nba = listOf("##### NBA LIVE EVENTS #####", "USA - NBA TV HD", "Philadelphia 76ers vs Boston Celtics @ Nov 10 8:00 PM :NBA  02",
        ":NBA  07", "##### NBA TEAMS #####", "NBA BOSTON CELTICS", "NBA LOS ANGELES LAKERS", "NBA LOS ANGELES CLIPPERS", "NBA NEW YORK KNICKS", "NBA MIAMI HEAT")
        .map { ch(it, "|NA| USA NBA") }
    private val wnba = listOf("WNBA 1", "WNBA NEW YORK LIBERTY").map { ch(it, "|NA| USA WNBA") }
    private val nhl = listOf("NHL | 06 - 8pm Red Wings @ Blues", "NHL BOSTON BRUINS", "NHL DETROIT RED WINGS", "NHL ST LOUIS BLUES").map { ch(it, "|NA| USA NHL") }
    private val mlb = listOf("MLB 01 |  Brewers x Rays start:2026-10-28 00:00:00", "MLB CHICAGO CUBS HD", "MLB CHICAGO WHITE SOX HD", "MLB NEW YORK YANKEES HD", "MLB BOSTON RED SOX HD").map { ch(it, "|NA| USA MLB") }
    private val nfl = listOf("NFL  | 03 - 1pm Chiefs at Falcons", "NFL CBS CHIEFS KANSAS CITY MO", "NFL CBS PATRIOTS BOSTON MA", "NFL FOX COWBOYS DALLAS TX").map { ch(it, "|NA| USA NFL") }
    private val ncaa = listOf("NCAAF 01: ESPN", "NCAAF 17: Notre Dame vs. Purdue", "NCAA MICHIGAN WOLVERINES", "NCAA MICHIGAN STATE", "NCAA MICHIGAN HD").map { ch(it, "|NA| USA NCAA") }
    private val other = listOf(ch("SP - SPORTSNET LA LAKERS HD", "|NA| USA SPORTS"), ch("NA - PROVIDENCE BRUINS", "|NA| HOCKEY LEAGUE"), ch("ESPN", "|NA| USA SPORTS"))
    private val live = nba + wnba + nhl + mlb + nfl + ncaa + other

    private fun titles(l: List<Item>) = l.map { it.title }

    @Test fun nba_teamChannelsOfBothTeams_notEventsNotOtherLeagues() {
        val g = game("NBA", team("Los Angeles Lakers", "Lakers"), team("Boston Celtics", "Celtics"))
        assertEquals(listOf("NBA LOS ANGELES LAKERS", "NBA BOSTON CELTICS"), titles(SportWatch.teamChannels(g, live)))
        // the event channel of another game that names the Celtics is not a team channel
        assertFalse("Philadelphia 76ers vs Boston Celtics @ Nov 10 8:00 PM :NBA  02" in titles(SportWatch.teamChannels(g, live)))
        // a Lakers channel outside the NBA category is not used
        assertFalse("SP - SPORTSNET LA LAKERS HD" in titles(SportWatch.teamChannels(g, live)))
    }

    @Test fun resolve_labelsThemTeamChannel_afterBetterMatches() {
        SportWatch.setSlots(emptyList())
        val tip = LocalDateTime.of(2026, 11, 10, 20, 0).atZone(ZoneId.of("America/New_York")).toEpochSecond()
        val g = SportData.Game("r1", "NBA", "", tip, 0, "", team("Philadelphia 76ers", "76ers"), team("Boston Celtics", "Celtics"))
        val hits = SportWatch.resolve(g, live)
        // the event channel names both teams: channel name (2) first, then the team channel (3)
        val ev = hits.first { it.ch.title.startsWith("Philadelphia 76ers vs Boston Celtics") }
        assertEquals(2, ev.why)
        val team = hits.single { it.why == 3 }
        assertEquals("NBA BOSTON CELTICS", team.ch.title)
        assertTrue(hits.indexOf(ev) < hits.indexOf(team))
    }

    @Test fun wnbaCategoryIsNotNba_andSoccerHasNoTeamChannels() {
        val g = game("NBA", team("New York Knicks", "Knicks"), team("Miami Heat", "Heat"))
        assertEquals(listOf("NBA NEW YORK KNICKS", "NBA MIAMI HEAT"), titles(SportWatch.teamChannels(g, live)))
        assertTrue(SportWatch.groupNamesLeague("|NA| USA NBA", setOf("nba")))
        assertFalse(SportWatch.groupNamesLeague("|NA| USA WNBA", setOf("nba")))
        val soccer = game("Premier League", team("Arsenal", "Arsenal"), team("Chelsea", "Chelsea"))
        assertTrue(SportWatch.teamChannels(soccer, live).isEmpty())
    }

    @Test fun mlb_cityAloneIsNotEnough() {
        val g = game("MLB", team("Chicago Cubs", "Cubs"), team("New York Yankees", "Yankees"))
        assertEquals(listOf("MLB CHICAGO CUBS HD", "MLB NEW YORK YANKEES HD"), titles(SportWatch.teamChannels(g, live)))
        val sox = game("MLB", team("Boston Red Sox", "Red Sox"), team("Chicago White Sox", "White Sox"))
        assertEquals(listOf("MLB BOSTON RED SOX HD", "MLB CHICAGO WHITE SOX HD"), titles(SportWatch.teamChannels(sox, live)))
    }

    @Test fun nhl_and_nfl() {
        val g = game("NHL", team("Detroit Red Wings", "Red Wings"), team("Boston Bruins", "Bruins"))
        assertEquals(listOf("NHL DETROIT RED WINGS", "NHL BOSTON BRUINS"), titles(SportWatch.teamChannels(g, live)))   // not the AHL Providence Bruins
        val f = game("NFL", team("Kansas City Chiefs", "Chiefs"), team("New England Patriots", "Patriots"))
        assertEquals(listOf("NFL CBS CHIEFS KANSAS CITY MO", "NFL CBS PATRIOTS BOSTON MA"), titles(SportWatch.teamChannels(f, live)))
    }

    @Test fun college_fullNameOrExactSchool_notTheOtherMichigan() {
        val g = game("College Football", team("Michigan Wolverines", "Michigan"), team("Ohio State Buckeyes", "Ohio State"))
        assertEquals(listOf("NCAA MICHIGAN WOLVERINES", "NCAA MICHIGAN HD"), titles(SportWatch.teamChannels(g, live)))
    }

    @Test fun picker_teamsThenLeagueThenSports() {
        val g = game("NHL", team("Detroit Red Wings", "Red Wings"), team("St. Louis Blues", "Blues"))
        val order = titles(SportWatch.pickerOrder(g, live))
        assertEquals(listOf("NHL DETROIT RED WINGS", "NHL ST LOUIS BLUES"), order.take(2))
        // then the rest of the NHL category
        assertEquals(titles(nhl).toSet() - order.take(2).toSet(), order.drop(2).take(nhl.size - 2).toSet())
        // nothing twice, every channel of the old list still there
        assertEquals(order.size, order.toSet().size)
        assertTrue(order.containsAll(titles(live.filter { SportLogic.isSportChannel(it) })))
    }

    @Test fun soloEventsAndUnknownLeagues_unchanged() {
        val f1 = SportData.Game("f", "Formula 1", "", 0L, 0, "", team("", ""), team("", ""), solo = true, title = "Grand Prix")
        assertTrue(SportWatch.teamChannels(f1, live).isEmpty())
        val old = live.filter { SportLogic.isSportChannel(it) }.ifEmpty { live }
        assertEquals(old.toSet(), SportWatch.pickerOrder(f1, live).toSet())
    }
}
