package com.ipvio.stream

/**
 * Pure rules for the navigation menu (without Android) so they can be tested.
 * Guarantees: every area occurs exactly once, "Start" (0) and "Settings" (5) can never be hidden.
 */
object MenuLogic {
    const val COUNT = 13
    const val HOME = 0
    const val SEARCH = 4
    const val SETTINGS = 5
    /** Seit Runde 13 (Entwurf): TV-Guide, Favoriten (Sender), Meine Liste (Filme/Serien). */
    const val EPG = 6
    const val FAVS = 7
    const val MYLIST = 8
    /** Round 15 (addendum 17): History – recently watched, movies and series separate. */
    const val VERLAUF = 9
    /** Round 20: Sports – running and upcoming sports shows, sports channels. */
    const val SPORT = 10
    /** 2.0.7: News – network families, other news channels, top stories, local news. Sits right under Sports. */
    const val NEWS = 11
    /** 2.0.12: Adults – left-menu shortcut to the Adults Live TV (and VOD) category at the bottom of a long list. */
    const val ADULTS = 12
    const val LIVE = 3
    /** Wie im Entwurf: Home, Live TV, Filme, Serien, EPG, Favoriten, Meine Liste, (Suche), Einstellungen. */
    val DEFAULT_ORDER = listOf(0, LIVE, 1, 2, SPORT, NEWS, EPG, FAVS, ADULTS, MYLIST, VERLAUF, SEARCH, 5)
    /**
     * Search sits at the top in the header, not in the sidebar: hidden by default.
     * EPG (round 14, user's wish): also hidden – the TV guide is reachable via Live TV.
     * Both can be shown again under Settings > Menu.
     */
    const val DEFAULT_HIDDEN = "4,6"

    fun parseOrder(raw: String?): List<Int> {
        val order = (raw ?: DEFAULT_ORDER.joinToString(",")).split(",").mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 0 until COUNT }.distinct().toMutableList()
        for (id in 0 until COUNT) if (id !in order) {
            // New area (saved order from before): insert before "Settings", not after;
            // Adults goes right under Favorites (heart), News right under Sports
            val sp = order.indexOf(SPORT)
            val favs = order.indexOf(FAVS)
            val s = order.indexOf(SETTINGS)
            if (id == ADULTS && favs >= 0) order.add(favs + 1, id)
            else if (id == NEWS && sp >= 0) order.add(sp + 1, id)
            else if (id >= EPG && s >= 0) order.add(s, id) else order.add(id)
        }
        return order
    }

    fun parseHidden(raw: String?): List<Int> =
        (raw ?: "").split(",").mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 0 until COUNT && it != HOME && it != SETTINGS }.distinct()

    fun move(order: List<Int>, id: Int, delta: Int): List<Int> {
        val i = order.indexOf(id)
        val j = i + delta
        if (i < 0 || j < 0 || j >= order.size) return order
        val m = order.toMutableList()
        m.removeAt(i); m.add(j, id)
        return m
    }

    fun toggle(hidden: List<Int>, id: Int): List<Int> {
        if (id == HOME || id == SETTINGS || id !in 0 until COUNT) return hidden
        return if (id in hidden) hidden - id else hidden + id
    }

    fun visible(order: List<Int>, hidden: List<Int>): List<Int> = order.filter { it !in hidden }

    /**
     * App left-rail ids (TV sidebar and the phone icon rail, which is the same composable).
     * The 18+ item is always included and sits directly under Favorites (the heart), even if an older
     * saved menu hid it, placed it elsewhere, adults are off, or no PIN is set.
     */
    fun railIds(order: List<Int>, hidden: List<Int>): List<Int> {
        val ids = visible(order, hidden).filter { it != ADULTS }.toMutableList()
        val favs = ids.indexOf(FAVS)
        if (favs >= 0) ids.add(favs + 1, ADULTS)
        else {
            val live = ids.indexOf(LIVE)
            if (live >= 0) ids.add(live + 1, ADULTS) else ids.add(ADULTS)
        }
        return ids
    }
}
