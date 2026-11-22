package com.ipvio.stream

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
}
