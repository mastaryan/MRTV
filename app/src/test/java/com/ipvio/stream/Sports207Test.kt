package com.ipvio.stream

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.zip.GZIPInputStream

/** MR TV 2 (2.0.7): per-sport team favorites, featured favorite game, college baseball/softball, 12-hour times, labels. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Sports207Test {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private fun res(name: String) = GZIPInputStream(javaClass.getResourceAsStream("/espn/$name")!!).bufferedReader().use { it.readText() }
    private fun team(n: String) = SportData.Team(n, n, n.take(3).uppercase(), null, null, false, id = n.hashCode().toString())
    private val cbb get() = SportData.league("College Basketball")!!
    private val cfb get() = SportData.league("College Football")!!
    private fun game(id: String, league: String, home: String, away: String, state: Int = 1) =
        SportData.Game(id, league, SportData.league(league)!!.catName, 1_800_000_000L, state, "", team(home), team(away))

    @Before fun clean() {
        SportFavs.resetForTest()
        ctx.getSharedPreferences("ipvio_sportfavs", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("ipvio_sporthub", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun migrate_pureLogic() {
        val (scoped, left) = SportFavLogic.migrate(listOf("kentucky wildcats", "lakers"), emptyList(), mapOf("kentucky wildcats" to "football/college-football"))
        assertEquals(listOf("football/college-football::kentucky wildcats"), scoped)
        assertEquals(listOf("lakers"), left)                                   // league unknown: stays a name-only favorite
        // idempotent
        assertEquals(scoped to left, SportFavLogic.migrate(left, scoped, mapOf("kentucky wildcats" to "football/college-football")))
        assertEquals("kentucky wildcats", SportFavLogic.nameOf(scoped[0]))
        assertEquals("football/college-football", SportFavLogic.pathOf(scoped[0]))
    }

    @Test fun sameSchoolInTwoSports_bothStick_andSurviveRestart() {
        val uk = team("Kentucky Wildcats")
        SportFavs.toggleIn(ctx, cbb.path, uk)
        SportFavs.toggleIn(ctx, cfb.path, uk)
        assertTrue(SportFavs.hasIn(cbb.path, uk)); assertTrue(SportFavs.hasIn(cfb.path, uk))
        // "restart": read back from prefs
        SportFavs.resetForTest(); SportFavs.init(ctx)
        assertTrue(SportFavs.hasIn(cbb.path, uk)); assertTrue(SportFavs.hasIn(cfb.path, uk))
        assertEquals(2, SportFavs.count())
        // removing football keeps basketball
        SportFavs.toggleIn(ctx, cfb.path, uk)
        assertTrue(SportFavs.hasIn(cbb.path, uk)); assertFalse(SportFavs.hasIn(cfb.path, uk))
        assertTrue(SportFavs.isFavGame(game("1", "College Basketball", "Kentucky Wildcats", "Duke Blue Devils")))
        assertFalse(SportFavs.isFavGame(game("2", "College Football", "Kentucky Wildcats", "Georgia Bulldogs")))
        assertTrue(SportFavs.hasAny(uk))
    }

    @Test fun oldFavorites_migrateOnFirstStart_noneLost() {
        // as saved by 2.0.6: name-only key in SportFavs, Team Center entry with the league it was saved from
        ctx.getSharedPreferences("ipvio_sportfavs", Context.MODE_PRIVATE).edit().putString("k", "kentucky wildcats|los angeles lakers").commit()
        ctx.getSharedPreferences("ipvio_sporthub", Context.MODE_PRIVATE).edit()
            .putString("t", "kentucky wildcats\tKentucky Wildcats\tKentucky\t\tfootball/college-football\t96").commit()
        val hubInited = SportHubFavs::class.java.getDeclaredField("inited").apply { isAccessible = true }
        hubInited.setBoolean(SportHubFavs, false); SportHubFavs.teams.clear()
        SportHubFavs.init(ctx)
        assertEquals(listOf("football/college-football::kentucky wildcats"), SportFavs.scoped.toList())
        assertEquals(listOf("los angeles lakers"), SportFavs.keys.toList())     // pill favorite without league: still everywhere
        assertTrue(SportFavs.isFavGame(game("3", "NBA", "Los Angeles Lakers", "Boston Celtics")))
        assertTrue(SportFavs.isFavGame(game("4", "College Football", "Kentucky Wildcats", "Georgia Bulldogs")))
        val list = SportHubFavs.teamList()
        assertEquals(2, list.size)
        assertEquals("Kentucky Wildcats", list.first { it.path == cfb.path }.name)
        // now also save Kentucky under basketball: both stay
        SportHubFavs.toggleTeam(ctx, cbb, team("Kentucky Wildcats"))
        assertTrue(SportHubFavs.isTeam(cbb, team("Kentucky Wildcats")))
        assertTrue(SportHubFavs.isTeam(cfb, team("Kentucky Wildcats")))
        assertEquals(3, SportHubFavs.teamList().size)
        hubInited.setBoolean(SportHubFavs, false); SportHubFavs.teams.clear()
    }

    @Test fun favoriteLiveGame_takesTopSpot() {
        val fav = setOf("b", "c")
        val live = listOf("a", "b", "c")
        // favorite with a channel first
        assertEquals("c", SportHubLogic.favoriteLive(live, { it in fav }, { it == "c" || it == "a" }, { 0 }))
        // a favorite without a channel still beats a non-favorite with one
        assertEquals("b", SportHubLogic.favoriteLive(live, { it in fav }, { it == "a" }, { if (it == "b") 0 else 1 }))
        assertNull(SportHubLogic.favoriteLive(live, { false }, { true }, { 0 }))
    }

    @Test fun collegeBaseballAndSoftball() {
        val b = SportData.league("College Baseball")!!
        val s = SportData.league("College Softball")!!
        assertEquals("baseball/college-baseball", b.path); assertEquals("cbase", b.sport)
        assertEquals("baseball/college-softball", s.path); assertEquals("csoft", s.sport)
        assertTrue(SportLogic.catIndex(b.catName) >= 0)
        assertEquals("https://site.api.espn.com/apis/site/v2/sports/baseball/college-baseball/scoreboard?dates=20260502", SportData.urlFor(b, "20260502"))
        assertTrue(SportRailLogic.teamSports().containsAll(listOf("cbase", "csoft")))
        assertEquals("College Baseball", SportData.sportLabel("cbase"))
        val gb = SportData.parse(res("cbase_scoreboard_20260502.json.gz"), b)
        val gs = SportData.parse(res("csoft_scoreboard_20260502.json.gz"), s)
        assertTrue("baseball games: ${gb.size}", gb.size > 50)
        assertTrue("softball games: ${gs.size}", gs.size > 30)
        assertTrue((gb + gs).all { it.home.name.isNotBlank() && it.away.name.isNotBlank() && it.start > 0 })
        assertTrue(gb.all { SportData.sportOf(it) == "cbase" }); assertTrue(gs.all { SportData.sportOf(it) == "csoft" })
        assertFalse(b.leaders); assertFalse(s.leaders)
    }

    @Test fun sportsTimesAre12Hour_evenWith24hClock() {
        val old = General.timeFmt
        try {
            General.timeFmt = 1   // 24 h chosen in settings
            val sec = 1_778_000_000L
            val t = sportTime(sec)
            assertTrue(t, Regex("""^\d{1,2}:\d{2} (AM|PM)$""").matches(t))
        } finally { General.timeFmt = old }
    }

    @Test fun teamPageLabels() {
        I18nCore.load(DictA, DictB, DictC, DictD, DictE, DictF, DictG, DictH, DictI, DictJ, DictK, DictMrtv)
        assertEquals("Roster", I18nCore.translate("Kader", 1))
        assertEquals("Conference", I18nCore.translate("Konferenz", 1))
        assertEquals("Table", I18nCore.translate("Tabelle", 1))       // soccer keeps "Table"
    }
}
