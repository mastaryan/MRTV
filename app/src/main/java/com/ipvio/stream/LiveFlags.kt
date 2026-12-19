package com.ipvio.stream

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * Dead or mismatched live channels, precomputed off the main thread.
 * Category and search lists only look up this set and may move flagged rows to the end.
 * No stream probing: a channel is flagged when playback already marked it dead, or when its
 * event-style name disagrees with the current TV guide.
 */
object LiveFlags {
    const val NONE = 0
    const val DEAD = 1
    const val STALE = 2

    @Volatile private var sig = 0
    @Volatile private var flags: Map<String, Int> = emptyMap()
    var version by mutableIntStateOf(0)
        private set

    fun clear() { flags = emptyMap(); sig = 0; MainThread.post { version++ } }

    fun of(id: String): Int = flags[id] ?: NONE
    fun of(ch: Item): Int = if (DeadLinks.isDead(ch.url)) DEAD else (flags[ch.id] ?: NONE)
    fun isFlagged(ch: Item): Boolean = of(ch) != NONE

    // 2.0.18: eventTitle() normalizes the channel name; remember the answer per channel title
    private val eventMemo = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    internal fun isEventChannel(title: String): Boolean {
        eventMemo[title]?.let { return it }
        if (eventMemo.size > 40_000) eventMemo.clear()
        val v = eventTitle(title)
        eventMemo[title] = v
        return v
    }

    fun prewarm(live: List<Item>, progs: ((Item) -> List<EpgEntry>)?, nowSec: Long) {
        val s = (System.identityHashCode(live) * 31 + live.size) * 31 + nowSec.toInt() / 60 + DeadLinks.version
        if (s == sig && flags.isNotEmpty()) return
        val m = HashMap<String, Int>()
        for (ch in live) {
            val dead = DeadLinks.isDead(ch.url)
            // only event-style channel names can be stale: no guide lookup for the other channels
            val stale = if (progs != null && isEventChannel(ch.title)) isStaleEvent(ch, progs(ch), nowSec) else false
            if (dead) m[ch.id] = DEAD
            else if (stale) m[ch.id] = STALE
        }
        flags = m
        sig = s
        // prewarm runs on Dispatchers.Default: the flags are ready above, the Compose state is bumped on the main thread
        MainThread.post { version++ }
    }

    /** Event-style title ("Kentucky vs App State", "Chiefs at Falcons") whose current guide show is a different event. */
    fun isStaleEvent(ch: Item, progs: List<EpgEntry>, nowSec: Long): Boolean {
        if (progs.isEmpty()) return false
        if (!eventTitle(ch.title)) return false
        val cur = progs.firstOrNull { it.start <= nowSec && it.end > nowSec }
            ?: progs.firstOrNull { it.start > nowSec && it.start <= nowSec + 3 * 3600 }
            ?: return false
        val title = SportData.normCached(ch.title)
        val show = SportData.normCached(cur.title)
        if (show.isEmpty() || title.isEmpty()) return false
        // Same event (or the channel is named after the network carrying it): not stale
        if (title == show || title.contains(show) || show.contains(title.take(16))) return false
        val sides = eventSides(title)
        if (sides.size < 2) return false
        return sides.count { SportData.has(show, it) || show.contains(it) } < 2
    }

    fun eventTitle(title: String): Boolean {
        if (title.contains('@')) return true
        val n = " " + SportData.normCached(title) + " "
        return " vs " in n || " v " in n || " at " in n || " x " in n
    }

    private fun eventSides(normed: String): List<String> {
        val parts = normed.split(Regex("\\s+(vs|v|at|x)\\s+"))
        if (parts.size < 2) return emptyList()
        return parts.map { it.trim() }.filter { it.length >= 3 }.take(2)
    }

    /** Flagged channels go last; the relative order of the rest is unchanged. Cheap set lookup, safe to call on a category list. */
    fun demote(list: List<Item>): List<Item> {
        if (list.isEmpty() || (flags.isEmpty() && !deadAny(list))) return list
        val good = ArrayList<Item>(list.size)
        val bad = ArrayList<Item>()
        for (ch in list) if (isFlagged(ch)) bad.add(ch) else good.add(ch)
        if (bad.isEmpty()) return list
        good.addAll(bad)
        return good
    }

    private fun deadAny(list: List<Item>): Boolean = list.any { DeadLinks.isDead(it.url) }
}
