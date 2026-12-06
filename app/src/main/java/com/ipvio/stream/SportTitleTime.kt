package com.ipvio.stream

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/**
 * Reads a calendar date and optional clock from a channel title
 * ("Dec 5 7:30 PM", "Dec 05 12:00 PM") in America/New_York, to tell
 * whether an event listing is for this game's start or another slot.
 */
object SportTitleTime {
    val ZONE: ZoneId = ZoneId.of("America/New_York")
    const val SLOP_SEC = 2 * 3600L

    private val MONTHS = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "sept" to 9, "oct" to 10, "nov" to 11, "dec" to 12
    )
    private val RX = Regex(
        """\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?)?""",
        RegexOption.IGNORE_CASE
    )

    class Stamp(val month: Int, val day: Int, val hour24: Int?, val minute: Int)

    fun parse(title: String): Stamp? {
        val m = RX.find(title) ?: return null
        val month = MONTHS[m.groupValues[1].lowercase()] ?: return null
        val day = m.groupValues[2].toIntOrNull() ?: return null
        val hourRaw = m.groupValues[3].toIntOrNull()
        val minute = m.groupValues[4].toIntOrNull() ?: 0
        val mer = m.groupValues[5].lowercase()
        val hour24 = when {
            hourRaw == null -> null
            mer == "pm" -> if (hourRaw == 12) 12 else hourRaw + 12
            mer == "am" -> if (hourRaw == 12) 0 else hourRaw
            else -> hourRaw // no AM/PM: leave as written, treated as uncertain unless :mm is present with a 24h hour
        }
        return Stamp(month, day, hour24, minute)
    }

    /**
     * true = same game window, false = clearly another date or time, null = no usable date in the title.
     * A date without a clock agrees when it is the same local day. A clock without AM/PM is ignored
     * (a truncated "Dec 05 12…" is not enough to reject).
     */
    fun agrees(title: String, startSec: Long, slopSec: Long = SLOP_SEC): Boolean? {
        val st = parse(title) ?: return null
        val zdt = Instant.ofEpochSecond(startSec).atZone(ZONE)
        if (st.month != zdt.monthValue || st.day != zdt.dayOfMonth) return false
        val hour = st.hour24 ?: return true
        val parsed = zdt.toLocalDate().atTime(hour, st.minute).atZone(ZONE).toEpochSecond()
        return abs(parsed - startSec) <= slopSec
    }

    fun mentionsBroadcaster(tv: String, title: String): Boolean {
        val tvN = SportData.norm(tv)
        val tN = SportData.normCached(title)
        if (tvN.length < 3) return false
        for (part in tvN.split(' ').filter { it.length >= 4 && it !in setOf("live", "game") }) {
            if (SportData.has(tN, part) || tN.contains(part)) return true
        }
        // "Prime Video" / "Prime" in both
        if (("prime" in tvN || "amazon" in tvN) && ("prime" in tN || "amazon" in tN)) return true
        return tvN.isNotEmpty() && tN.contains(tvN)
    }
}
