package com.ipvio.stream

import com.ipvio.stream.locals.LocalsKeys

/**
 * Built-in Live TV left-list keys. Provider or favorite category names that collide with these
 * (especially "SEARCH") must not be listed again next to the real "Search channels" row.
 */
object LiveNavKeys {
    val RESERVED = setOf("HOME", "GUIDE", "SEARCH", "MULTI", "PL", "NEW", "ALL", "REC", "HIDDEN", AdultsLogic.KEY)

    fun navNames(
        builtin: List<String>,
        favCats: List<String>,
        sectionNames: List<String>,
        extras: List<String> = emptyList()
    ): List<String> = builtin + extras + favCats.filter { it !in RESERVED && it !in builtin } +
        sectionNames.filter { it !in RESERVED && it !in builtin }

    /**
     * Full Live TV left-list keys (phone and TV). One source of truth: built-in rows,
     * favorites, country categories, then a single top-level Adults row when [showAdults].
     */
    fun categoryKeys(
        showPlaylistPicker: Boolean,
        localsOn: Boolean,
        savedMarketKeys: List<String>,
        hasRecordings: Boolean,
        listKeys: List<String>,
        favCats: List<String>,
        sectionKeys: List<String>,
        showAdults: Boolean,
        showHidden: Boolean
    ): List<String> = buildList {
        if (showPlaylistPicker) add("PL")
        add("HOME"); add("GUIDE"); add("SEARCH"); add("MULTI"); add(FAV_CAT)
        if (localsOn) {
            add(LocalsKeys.PICKER)
            addAll(savedMarketKeys)
        }
        if (hasRecordings) add("REC")
        addAll(listKeys)
        add("NEW")
        add("ALL")
        addAll(favCats.filter { it !in RESERVED })
        addAll(AdultsLogic.liveNavNames(sectionKeys.filter { it !in RESERVED }, showAdults))
        if (showHidden) add("HIDDEN")
    }
}
