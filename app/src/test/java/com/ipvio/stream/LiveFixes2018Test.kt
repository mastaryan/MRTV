package com.ipvio.stream

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 2.0.18 live Fire Stick findings: speed, streaming overflow, strict broadcast / EPG / opponent guards, CW cap, favorites, renew code. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LiveFixes2018Test {
    private lateinit var ctx: android.content.Context
    private val start = 1_766_160_000L

    @Before fun setup() {
        ctx = RuntimeEnvironment.getApplication()
        DeadLinks.init(ctx); DeadLinks.clear(ctx)
        SportWatch.setSlots(emptyList()); SportWatch.setLocalHints(emptyList())
        SportWatch.clearIndexes(); SportData.clearCaches(); SportFix.map.clear()
        SportChannelMap.use(SportChannelMap.parse(java.io.File("src/main/assets/mrtv2-sport-channels.json").readText()))
    }

    @After fun tearDown() {
        SportWatch.setLocalHints(emptyList()); SportWatch.clearIndexes(); SportData.clearCaches(); SportFix.map.clear()
        SportChannelMap.resetForTest()
    }

    private fun ch(id: String, title: String, group: String = "|NA| USA SPORTS") =
        Item(id, Kind.LIVE, title, null, "http://t.invalid/" + id + ".ts", null, group)
    private fun team(name: String, short: String, abbr: String) = SportData.Team(name, short, abbr, null, null, false, id = abbr)
    private fun game(id: String, league: String, home: String, away: String, tv: String, state: Int = 1) = SportData.Game(
        id, league, league, start, state, "", team(home, home, home.take(3).uppercase()), team(away, away, away.take(3).uppercase()), tv = tv)
    private fun ids(g: SportData.Game, live: List<Item>) = SportWatch.resolve(g, live).map { it.ch.id }

    // ---------- 1. speed ----------
    @Test fun repeatedPrewarmAndMatchAllAreNoOps() {
        val live = (0 until 1500).map { i -> ch("c" + i, if (i % 5 == 0) "USA - ESPN HD" else "USA - Channel " + i, if (i % 5 == 0) "|NA| USA SPORTS" else "|NA| USA GENERAL") }
        val games = (0 until 60).map { i -> game("g" + i, "College Basketball", "Team" + i + " A", "Team" + i + " B", "ESPN") }
        SportWatch.prewarm(live)
        SportWatch.matchAll(games, live)
        // same inputs, new list instance with the same games (SportHub passes current(games))
        val t0 = System.nanoTime()
        repeat(20) { SportWatch.prewarm(live); SportWatch.matchAll(games.toList(), live) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("40 repeated calls took " + ms + " ms", ms < 50)
        // changed game set is matched again
        SportWatch.matchAll(games + game("gx", "College Basketball", "Wake Forest", "Virginia Tech", "ACCNX"), live)
        assertTrue(SportWatch.isMatched(games[0]))
    }

    @Test fun coldPrewarmIsFastOnJvm() {
        val live = (0 until 4365).map { i -> ch("c" + i, when (i % 4) { 0 -> "USA - ESPN HD"; 1 -> "US (ESPN+ " + i % 200 + ") | Basketball: School" + i % 90 + " vs. School" + (i + 3) % 90; 2 -> "USA - CBS " + i % 20 + " TOWN (WAAA)"; else -> "USA - Channel " + i }, "|NA| USA SPORTS") }
        SportWatch.clearIndexes(); SportBroadcast.clear(); SportChannelMap.clearIndex()
        SportWatch.prewarm(live) // JIT warm-up of unrelated paths is fine; measure a fresh cold index build
        SportWatch.clearIndexes(); SportBroadcast.clear(); SportChannelMap.clearIndex(); SportData.clearCaches()
        val t0 = System.nanoTime()
        SportWatch.prewarm(live)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("COLD prewarm ms=" + ms)
        assertTrue("cold prewarm " + ms + " ms", ms < 1500)
    }

    // ---------- 2. streaming overflow ----------
    @Test fun overflowNetworksAreStreamingOnly() {
        for (n in listOf("ACCNX", "SECN+", "BTN+", "SEC Network+", "BTN Plus")) assertTrue(n, SportChannelMap.isStreamingName(n))
        assertFalse(SportChannelMap.isStreamingName("ACC Network"))
        assertTrue(SportChannelMap.linearParts("ACCNX").isEmpty())
        assertFalse("ACCN" in SportBroadcast.keysOf("ACCNX"))
    }

    @Test fun accnxGameRanksItsOwnEventChannelFirst() {
        val live = listOf(
            ch("accn1", "SP - ACC NETWORK HD"), ch("accn2", "NCAAF 08: ACC NETWORK"), ch("accn3", "SP - ESPN (ACCN) HD"),
            ch("wrong", "US (ESPN+ 144) | NCAA Men's Basketball: #22 West Virginia vs. Wake Forest", "|NA| USA ESPN+"),
            ch("right", "US (ESPN+ 112) | Basketball: Wake Forest vs. #21 Virginia Tech", "|NA| USA ESPN+"),
            ch("espn2", "SP - ESPN 2 HD")
        )
        val g = game("wf-vt", "Women's College Basketball", "Virginia Tech", "Wake Forest", "ACCNX")
        SportWatch.prewarm(live)
        val r = ids(g, live)
        assertEquals("got " + r, "right", r.first())
    }

    // ---------- 3. strict guards ----------
    @Test fun espnDeportesOnlyMatchesEspnDeportes() {
        assertEquals(setOf(SportBroadcast.DEPORTES), SportBroadcast.keysOf("ESPN Deportes"))
        assertFalse(SportBroadcast.DEPORTES in SportBroadcast.keysOf("ESPN HD"))
        val live = listOf(
            ch("espn", "SP - ESPN HD"), ch("espn2", "SP - ESPN 2 HD"), ch("espnu", "SP - ESPNU HD"),
            ch("dep", "SP - ESPN DEPORTES HD"),
            ch("gen", "US (ESPN+ 050) | College Football", "|NA| USA ESPN+"),
            ch("e115", "US (ESPN+ 115) | LaLiga: Barcelona vs. Real Sociedad", "|NA| USA ESPN+"),
            ch("e116", "US (ESPN+ 116) | Barcelona v Real Sociedad", "|NA| USA ESPN+")
        )
        val g = game("bar-rs", "LaLiga", "Real Sociedad", "Barcelona", "ESPN Deportes, ESPN+")
        SportWatch.prewarm(live)
        val r = ids(g, live)
        assertEquals("got " + r, "dep", r.first())
        assertFalse("generic ESPN+ must not be listed: " + r, "gen" in r)
        assertTrue("got " + r, "e115" in r && "e116" in r)
    }

    @Test fun genericEpgTitleNeverMatches() {
        val g = game("wf-vt2", "Women's College Basketball", "Virginia Tech", "Wake Forest", "ACCNX")
        assertFalse(SportWatch.showMatches(g, "Live: College Basketball"))
        assertFalse(SportWatch.showMatches(g, "College Football"))
        assertTrue(SportWatch.showMatches(g, "Wake Forest vs. Virginia Tech"))
    }

    @Test fun wrongOpponentEventChannelIsRejected() {
        val g = game("wf-vt3", "Women's College Basketball", "Virginia Tech", "Wake Forest", "ACCNX")
        val t = "US (ESPN+ 144) | NCAA Men's Basketball: #22 West Virginia vs. Wake Forest"
        assertFalse(SportData.matches(g, t))
        assertTrue(SportData.matches(g, "US (ESPN+ 112) | Basketball: Wake Forest vs. #21 Virginia Tech"))
        assertTrue(SportData.matches(g, "Wake Forest at Virginia Tech"))
        val s = game("bar-rs2", "LaLiga", "Real Sociedad", "Barcelona", "ESPN Deportes")
        assertFalse(SportData.matches(s, "LaLiga: Barcelona vs. Real Madrid"))
        assertFalse(SportData.matches(s, "Real Betis vs Barcelona"))
        assertTrue(SportData.matches(s, "US (ESPN+ 115) | LaLiga: Barcelona vs. Real Sociedad"))
    }

    // ---------- 4. CW cap ----------
    @Test fun cwOutOfMarketAffiliatesAreCappedAtThree() {
        SportWatch.setLocalHints(listOf("Lexington"))
        val live = listOf(
            ch("lex", "USA - CW 27 LEXINGTON (WKYT)", "|NA| USA GENERAL"),
            ch("cv", "USA - CW CHULA VISTA", "|NA| USA GENERAL"), ch("stl", "USA - CW ST LOUIS", "|NA| USA GENERAL"),
            ch("tac", "USA - CW TACOMA", "|NA| USA GENERAL"), ch("lar", "USA - CW LAREDO", "|NA| USA GENERAL"),
            ch("anc", "USA - CW ANCHORAGE", "|NA| USA GENERAL"), ch("cw", "USA - THE CW HD", "|NA| USA GENERAL")
        )
        val g = game("lou-emu", "College Basketball", "Louisville", "Eastern Michigan", "CW", state = 0)
        SportWatch.prewarm(live)
        val r = ids(g, live)
        assertEquals("got " + r, "lex", r.first())
        val others = r.count { it in setOf("cv", "stl", "tac", "lar", "anc") }
        assertTrue("out-of-market CW count " + others + " " + r, others <= 3)
        assertTrue("cw" in r)
        SportWatch.setLocalHints(emptyList())
    }

    // ---------- 5. favorites ----------
    @Test fun favoriteTeamsFloatToTopOfOverview() {
        SportFavs.keys.clear(); SportFavs.keys.add("louisville")
        try {
            val nfl = game("n1", "NFL", "Chiefs", "Raiders", "CBS")
            val cbbLive = game("c1", "College Basketball", "Duke", "UNC", "ESPN")
            val favLive = game("c2", "College Basketball", "Louisville", "Duke", "ESPN")
            val hub = HubCtx(HubNav(), emptyList(), { _, _ -> }, { _, _ -> })
            var m = buildOverview(listOf(nfl, cbbLive, favLive), hub)
            assertEquals("live favorite takes the banner", "c2", m.top?.id)
            // nothing live: upcoming favorite takes the banner and leads Coming up
            val up1 = game("u1", "NFL", "Bills", "Jets", "CBS", state = 0)
            val upFav = game("u2", "College Basketball", "Louisville", "UNC", "ESPN", state = 0)
            m = buildOverview(listOf(up1, upFav), hub)
            assertEquals("upcoming favorite takes banner when nothing is live", "u2", m.top?.id)
            assertEquals("u2", m.upcoming.first().id)
            // a live non-favorite stays ahead of an upcoming favorite on the banner
            m = buildOverview(listOf(nfl, upFav), hub)
            assertEquals("n1", m.top?.id)
        } finally { SportFavs.keys.clear() }
    }

    // ---------- 6. renew code ----------
    @Test fun invoiceLookupUsesPostJsonAndParsesCode() {
        val req = PayCode.buildRequest("https://example.invalid/inv", "bob smith", "s3cret")
        assertEquals("POST", req.method)
        assertNull(req.url.query)
        assertEquals("application/json; charset=utf-8", req.body!!.contentType().toString())
        val buf = okio.Buffer(); req.body!!.writeTo(buf)
        val o = JSONObject(buf.readUtf8())
        assertEquals("bob smith", o.getString("username")); assertEquals("s3cret", o.getString("password"))
        assertEquals("MR-1234", PayCode.parseInvoice("""{"code": "MR-1234"}"""))
        assertEquals("MR-77", PayCode.parseInvoice("""{"code": "", "invoice": "MR-77"}"""))
        assertEquals("MR-78", PayCode.parseInvoice("""{"invoice_number":"MR-78"}"""))
        assertNull(PayCode.parseInvoice("""{"code": "  "}"""))
        assertNull(PayCode.parseInvoice("MR-1234"))
        assertNull(PayCode.parseInvoice("<html>error</html>"))
    }

    @Test fun invoiceFallbackIsUsernameNeverRandom() {
        PayCode.clearCache()
        PayCode.setLogin("bob", "pw")
        assertEquals("MR-bob", PayCode.current())
        PayCode.setLogin("", "")
        assertNull(PayCode.current())
        // unreachable https host -> quiet fallback
        val c = okhttp3.OkHttpClient.Builder().callTimeout(2, java.util.concurrent.TimeUnit.SECONDS).build()
        assertNull(PayCode.fetch(c, "https://127.0.0.1:9/inv", "bob", "pw"))
        assertEquals("MR-bob", PayCode.current("bob"))
        assertEquals("In the payment note, put only MR-bob — nothing else. Never write \"TV\" or your order will be canceled.", PayCode.warning("x", "MR-bob"))
        assertEquals("keep", PayCode.warning("keep", null))
    }
}
