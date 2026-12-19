package com.ipvio.stream

/**
 * Display helpers for category names. Stored / key names are left untouched so
 * group locks and shown/hidden prefs keep working.
 */
object CategoryLabel {
    /** Leading region tag such as |NA|, |UK|, |AS|. */
    private val TAG = Regex("^\\|\\s*[A-Za-z]{2,}\\s*\\|\\s*")

    private fun strip(name: String): String {
        var s = name.trim()
        while (true) {
            val next = TAG.replaceFirst(s, "").trim()
            if (next == s) return s
            s = next
        }
    }

    /** Leading country prefix on channel names such as "USA - " (never strips "USA Network"). */
    private val LEAD_USA = Regex("^(?i)USA\\s*[-:|]\\s*")

    /** Name to show in lists. Never mutates the stored name. */
    fun displayName(name: String): String {
        val stripped = strip(name)
        return stripped.ifEmpty { name.trim() }
    }

    /** Channel name to show in lists: strips leading region tags like |NA| and leading "USA - " prefix. Display-only. */
    fun channelDisplayName(name: String): String {
        var s = strip(name)
        s = LEAD_USA.replaceFirst(s, "").trim()
        return s.ifEmpty { name.trim() }
    }

    /** Drop a junk category named exactly "NA", or one that is only a region tag. */
    fun hide(name: String): Boolean {
        if (name.trim() == "NA") return true
        val stripped = strip(name)
        return stripped.isEmpty() || stripped == "NA"
    }
}
