package com.ipvio.stream

/**
 * MR TV 2 (2.0.8): who gets sports pop-ups, and per-game mutes. Android-free so it can be unit tested.
 *
 * "Starred" games (2.0.7) = games of your favorite teams plus games picked by hand for the score overlay.
 * Each kind of pop-up has its own switch: Off / Favorites only (favorite teams) / On (all starred games, as before).
 * Closing a kickoff note or a score pop-up (or "Don't show for this game") mutes every further pop-up of that game
 * until it ends; other games keep notifying.
 */
object SportNotify {
    const val OFF = 0
    const val FAVS = 1
    const val ON = 2
    /** Option names (German keys, translated through the dictionaries). */
    val MODE_NAMES = listOf("Aus", "Nur Favoriten", "An")

    /** Does a game get this kind of pop-up? [fav] = one of your favorite teams plays, [pinned] = picked for the overlay. */
    fun allowed(mode: Int, fav: Boolean, pinned: Boolean): Boolean = when (mode) {
        ON -> fav || pinned
        FAVS -> fav
        else -> false
    }

    fun mode(v: Int): Int = if (v in OFF..ON) v else ON

    /** A mute is dropped when the game ends, at the latest this long after kickoff (in case the end is never seen). */
    const val MUTE_MAX_SEC = 12 * 3600L

    /** Muted games: game key ("league|id") → time (epoch seconds) when the mute ends at the latest. */
    class Mutes(private val map: MutableMap<String, Long> = LinkedHashMap()) {
        fun mute(key: String, start: Long, nowSec: Long) {
            map[key] = maxOf(start, nowSec) + MUTE_MAX_SEC
            while (map.size > 200) map.remove(map.keys.first())
        }
        fun isMuted(key: String, nowSec: Long): Boolean { val until = map[key] ?: return false; return until > nowSec }
        /** The game state was seen: an ended game (state 2) is no longer muted. Returns true if something changed. */
        fun seen(key: String, state: Int): Boolean = state == 2 && map.remove(key) != null
        /** Drops expired mutes. Returns true if something changed. */
        fun prune(nowSec: Long): Boolean { val n = map.size; map.entries.removeAll { it.value <= nowSec }; return map.size != n }
        fun keys(): Set<String> = map.keys.toSet()
        fun encode(): String = map.entries.joinToString("\n") { it.key + "\t" + it.value }

        companion object {
            fun decode(s: String?): Mutes = Mutes(LinkedHashMap<String, Long>().apply {
                s.orEmpty().split("\n").forEach { l ->
                    val p = l.split("\t")
                    val until = p.getOrNull(1)?.toLongOrNull()
                    if (p.size == 2 && p[0].isNotBlank() && until != null) put(p[0], until)
                }
            })
        }
    }

    /**
     * One pop-up per score: the same score of a game is never announced twice (also when the feed jumps back and forth
     * or a delayed pop-up is still waiting). Returns true if this score is new for the game.
     */
    class Dedup {
        private val posted = HashMap<String, MutableSet<String>>()
        fun firstTime(key: String, h: Int?, a: Int?): Boolean = posted.getOrPut(key) { HashSet() }.add("${h ?: 0}:${a ?: 0}")
        fun forget(key: String) { posted.remove(key) }
    }
}
