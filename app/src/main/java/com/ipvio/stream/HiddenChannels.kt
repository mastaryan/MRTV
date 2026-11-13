package com.ipvio.stream

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * MR TV 2 (2.0.7): single Live TV channels the viewer hid (long press → Hide). A hidden channel disappears from
 * "All channels", the TV guide and search, but stays in its own category (dimmed, with a hidden mark) so it can be
 * found and unhidden again; Settings > Hide content groups lists them all. Stored per device (not per login or
 * profile), by channel id, with the name and category kept for the Settings list.
 */
object HiddenChannels {
    private const val PREFS = "mrtv_hidden_channels"
    private const val KEY = "ch"

    data class Entry(val id: String, val title: String, val group: String)

    private var map: LinkedHashMap<String, Entry> = LinkedHashMap()
    private var inited = false
    /** Changes with every hide / unhide (trigger to rebuild the shown lists). */
    var version by mutableIntStateOf(0)
        private set

    val isEmpty: Boolean get() = map.isEmpty()
    val size: Int get() = map.size
    fun isHidden(id: String): Boolean = id in map
    fun isHidden(i: Item): Boolean = i.id in map
    /** Hidden channels in the order they were hidden (oldest first). */
    fun entries(): List<Entry> = map.values.toList()

    fun init(c: Context) {
        if (inited) return
        inited = true
        map = decode(c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
        version++
    }

    /** Tests: forget the loaded state (the next [init] reads the device storage again). */
    internal fun resetForTest() { inited = false; map = LinkedHashMap(); version++ }

    private fun save(c: Context) {
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, encode(map.values)).apply()
        version++
    }

    /** Hides [items] (a channel, or all quality variants of one bundled row). */
    fun hide(c: Context, items: List<Item>) {
        init(c)
        var changed = false
        for (i in items) if (i.id !in map) { map[i.id] = Entry(i.id, i.title, i.group); changed = true }
        if (changed) save(c)
    }

    fun unhide(c: Context, ids: Collection<String>) {
        init(c)
        var changed = false
        for (id in ids) if (map.remove(id) != null) changed = true
        if (changed) save(c)
    }

    fun unhideAll(c: Context) { init(c); if (map.isNotEmpty()) { map.clear(); save(c) } }

    /** [l] without hidden channels (the same list when nothing is hidden). */
    fun visible(l: List<Item>): List<Item> = if (map.isEmpty()) l else l.filter { it.id !in map }

    internal fun encode(l: Collection<Entry>): String {
        val o = JSONObject()
        for (e in l) o.put(e.id, JSONObject().put("t", e.title).put("g", e.group))
        return o.toString()
    }

    internal fun decode(s: String?): LinkedHashMap<String, Entry> {
        val out = LinkedHashMap<String, Entry>()
        if (s.isNullOrBlank()) return out
        runCatching {
            val o = JSONObject(s)
            for (k in o.keys()) {
                val e = o.optJSONObject(k)
                out[k] = Entry(k, e?.optString("t").orEmpty().ifEmpty { k }, e?.optString("g").orEmpty())
            }
        }
        return out
    }
}
