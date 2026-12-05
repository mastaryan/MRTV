package com.ipvio.stream

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 2.0.15: Fantasy points only for MLB, NFL and NBA. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SportFantasy2015Test {
    @Test fun onlyMlbNflNbaHaveFantasy() {
        assertEquals(SportFantasy.NFL, SportFantasy.kindOf("football/nfl"))
        assertEquals(SportFantasy.NBA, SportFantasy.kindOf("basketball/nba"))
        assertEquals(SportFantasy.MLB, SportFantasy.kindOf("baseball/mlb"))
        assertEquals(0, SportFantasy.kindOf("hockey/nhl"))
        assertEquals(0, SportFantasy.kindOf("football/college-football"))
        assertEquals(0, SportFantasy.kindOf("baseball/college-baseball"))
        assertEquals(0, SportFantasy.kindOf("soccer/eng.1"))
        assertEquals(0, SportFantasy.kindOf("basketball/wnba"))
        assertEquals(0, SportFantasy.kindOf("basketball/mens-college-basketball"))
    }

    @Test fun mlbUsesBaseballFantasyApi() {
        assertEquals("flb", SportFantasy.gamePath(SportFantasy.MLB))
        assertEquals(1, SportFantasy.defaultsId(SportFantasy.MLB))
        assertEquals("ffl", SportFantasy.gamePath(SportFantasy.NFL))
        assertEquals("fba", SportFantasy.gamePath(SportFantasy.NBA))
    }

    @Test fun parseMlbSeasonProjectionAndWeekSum() {
        val json = JSONObject("""
            {"players":[{"player":{"id":123,"stats":[
                {"seasonId":2026,"statSourceId":1,"statSplitTypeId":0,"externalId":"2026","appliedAverage":4.5},
                {"seasonId":2026,"statSourceId":0,"statSplitTypeId":5,"externalId":"401","appliedTotal":2.0},
                {"seasonId":2026,"statSourceId":0,"statSplitTypeId":5,"externalId":"402","appliedTotal":3.0}
            ]}}]}
        """.trimIndent())
        val t = SportFantasy.parseMlb(json, 2026, setOf("401", "402"))!!
        assertEquals(SportFantasy.MLB, t.kind)
        assertEquals(4.5, t.byId["123"]!!.proj!!, 0.01)
        assertEquals(5.0, t.byId["123"]!!.actual!!, 0.01)
        assertNull(SportFantasy.parseMlb(JSONObject("{}"), 2026, setOf("401")))
    }
}
