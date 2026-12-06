package com.ipvio.stream

/**
 * Precomputed set of channels that should stay out of Live categories, search, and Sports matching.
 * Big Brother live-feed titles (any punctuation or casing) are indexed once when the playlist is shown.
 */
object HiddenFeeds {
    @Volatile private var src: List<Item>? = null
    @Volatile private var ids: Set<String> = emptySet()
    @Volatile var version: Int = 0
        private set

    fun isBigBrother(title: String): Boolean {
        val packed = SearchIndex.pack(SearchIndex.norm(title))
        return packed.contains("bigbrother")
    }

    /** Classify the whole list once. Later [hidden] / [visible] are set lookups, not a title rescan. */
    fun index(list: List<Item>) {
        synchronized(this) { if (src === list) return }
        val hit = HashSet<String>()
        for (it in list) if (it.kind == Kind.LIVE && isBigBrother(it.title)) hit.add(it.id)
        synchronized(this) { src = list; ids = hit; version++ }
    }

    fun hidden(id: String): Boolean = id in ids
    fun visible(list: List<Item>): List<Item> = if (ids.isEmpty()) list else list.filter { it.id !in ids }
    fun size(): Int = ids.size

    internal fun resetForTest() { src = null; ids = emptySet(); version = 0 }
}
