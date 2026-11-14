package com.ipvio.stream

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * "Ignore": titles and channels you do not need disappear everywhere (home, movies, series, Live TV, search),
 * without reloading the playlist. Grouping is by the provider's tag – "TR |", "[EN]", "DE:" – first from the
 * category name, otherwise from the title. This complements the language filter for cases where its detection is not enough.
 * Keys: bundle = "t:KIND|TAG" (KIND = LIVE, MOVIE, SERIES), single category = "g:KIND|CATEGORY",
 * MR TV 2 (2.0.6): whole country of Live TV = "c:LIVE|US" (country from the category table, see [LiveCats]);
 * 2.0.7: whole country of Movies or Series = "c:MOVIE|TR" / "c:SERIES|TR" (see [VodCats]).
 * Nothing is hidden by default: a login shows every category the panel gives it.
 */
object IgnoredGroups {
    private const val PREFS = "ipvio_ignored"
    private var keys: Set<String> = emptySet()
    /** Changes with every switch (trigger to rebuild the shown list). */
    var version by mutableIntStateOf(0)
        private set

    val isEmpty: Boolean get() = keys.isEmpty()
    val size: Int get() = keys.size
    fun has(key: String) = key in keys

    fun init(c: Context) {
        val s = (Profiles.sp(c, PREFS).getString("k", "") ?: "").split("\n").filter { it.isNotBlank() }.toSet()
        if (s != keys) { keys = s; hasCountry = s.any { it.startsWith("c:") }; version++ }
        // MR TV 2 (2.0.8 fix): a Live TV country switch needs the category table. It used to load only with the Live TV tab
        // or the Countries page, so at app start every channel counted as "International" (with International off, all
        // Live TV channels were gone after a restart). Load it here, before the playlist is filtered (never throws).
        if (s.any { it.startsWith("c:LIVE|") }) LiveCats.init(c)
    }

    private fun save(c: Context, s: Set<String>) {
        keys = s
        hasCountry = s.any { it.startsWith("c:") }
        Profiles.sp(c, PREFS).edit().putString("k", s.joinToString("\n")).apply()
        version++
    }

    fun set(c: Context, key: String, ignored: Boolean) = save(c, if (ignored) keys + key else keys - key)
    fun setMany(c: Context, add: Collection<String>, ignored: Boolean) = save(c, if (ignored) keys + add else keys - add.toSet())
    fun clear(c: Context) = save(c, emptySet())

    private val START = Regex("""^\W*([A-Za-z]{2,5})\s*(?:[|:\]\)]|[-–]\s)""")
    private val END = Regex("""[\[(|]\s*([A-Za-z]{2,4})\s*[\])|]?\s*$""")

    /** Tag like "TR" or "EN" from a text (start, otherwise end) or null. */
    fun tagIn(s: String): String? =
        START.find(s)?.groupValues?.get(1)?.uppercase() ?: END.find(s)?.groupValues?.get(1)?.uppercase()

    /** Tag of an entry: category first, otherwise title. Empty = no tag. */
    fun tagOf(i: Item): String = foldTag(i.kind, tagIn(i.group) ?: tagIn(i.title) ?: "")

    /**
     * MR TV 2 (2.0.7): the provider tags a few series "VOD" (its movie tag), which showed as "VOD · Movies" under Series
     * on the Hide content groups page. Under Series they count as the provider's series tag "SRS".
     */
    fun foldTag(kind: Kind, tag: String): String = if (kind == Kind.SERIES && tag == "VOD") "SRS" else tag

    fun bundleKey(kind: Kind, tag: String) = "t:" + kind.name + "|" + tag
    fun groupKey(kind: Kind, group: String) = "g:" + kind.name + "|" + group

    fun countryKey(country: String) = "c:LIVE|$country"
    /** MR TV 2 (2.0.7): whole country of Movies or Series = "c:MOVIE|TR" / "c:SERIES|TR" (country from [VodCats]). */
    fun countryKey(kind: Kind, country: String) = if (kind == Kind.LIVE) countryKey(country) else "c:" + kind.name + "|" + country
    private var hasCountry = false

    fun isIgnored(i: Item): Boolean {
        if (keys.isEmpty()) return false
        if (hasCountry) {
            // without the table every category would read "International": hide no Live TV country until it is loaded
            if (i.kind == Kind.LIVE) { if (LiveCats.current() != null && countryKey(LiveCats.info(i.group).country) in keys) return true }
            else if (countryKey(i.kind, VodCats.info(i.group).country) in keys) return true
        }
        if (("g:" + i.kind.name + "|" + i.group) in keys) return true
        val t = tagOf(i)
        return t.isNotEmpty() && ("t:" + i.kind.name + "|" + t) in keys
    }

    fun filter(l: List<Item>): List<Item> = if (keys.isEmpty()) l else l.filter { !isIgnored(it) }
}
