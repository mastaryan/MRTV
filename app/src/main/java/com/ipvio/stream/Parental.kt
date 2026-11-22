package com.ipvio.stream

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.SecureRandom

/** Parental control: hides adult content and protects the setting with a 4-digit PIN. */
object Parental {
    private const val PREFS = "ipvio_general"
    var hideAdult by mutableStateOf(false)
        private set
    var pinSet by mutableStateOf(false)
        private set
    /** Changes with every switch so filtered lists are recomputed. */
    var version by mutableIntStateOf(0)
        private set
    /** Only while the parental control page is open; is reset on leaving. */
    var unlocked by mutableStateOf(false)

    private fun prefs(c: Context) = Profiles.sp(c, PREFS)

    fun init(c: Context) {
        val p = prefs(c)
        val pinOn = !p.getString("parental_hash", null).isNullOrEmpty()
        val established = pinOn || runCatching { PlaylistStore.savedUrl(c) != null }.getOrDefault(false)
        val hide = AdultsLogic.defaultHideAdult(
            p.contains("parental_hide"), p.getBoolean("parental_hide", false), established, pinOn
        )
        hideAdult = hide
        // Persist Hide=on when no PIN is set, so an older install that had it off becomes safe.
        if (!p.contains("parental_hide") || p.getBoolean("parental_hide", false) != hide)
            p.edit().putBoolean("parental_hide", hide).apply()
        pinSet = pinOn
        unlocked = false
        sessionUnlocked = false
        version++
    }

    fun setHide(c: Context, v: Boolean) {
        hideAdult = v
        prefs(c).edit().putBoolean("parental_hide", v).apply()
        version++
    }

    private val guard = PinGuard()

    /** Seconds until a PIN may be entered again after too many failed attempts (0 = immediately). */
    fun lockSec(): Long = guard.waitSec(System.currentTimeMillis())

    fun verify(c: Context, pin: String): Boolean = verifyFor(c, Profiles.active, pin)

    /** Parental control settings of any profile (not only the active one). */
    private fun prefsOf(c: Context, profileId: Int) =
        c.applicationContext.getSharedPreferences(Profiles.scopedName(PREFS, profileId), Context.MODE_PRIVATE)

    /**
     * A profile is locked if adult content is hidden there and a PIN is set (e.g. a kids profile).
     * A locked profile can only be left with its PIN – otherwise switching would defeat the protection.
     */
    fun profileLocked(c: Context, profileId: Int): Boolean {
        val p = prefsOf(c, profileId)
        return p.getBoolean("parental_hide", false) && !p.getString("parental_hash", null).isNullOrEmpty()
    }

    fun verifyFor(c: Context, profileId: Int, pin: String): Boolean {
        val now = System.currentTimeMillis()
        if (guard.waitSec(now) > 0) return false
        val p = prefsOf(c, profileId)
        val h = p.getString("parental_hash", null) ?: return false
        val ok = ParentalLogic.check(pin, p.getString("parental_salt", "") ?: "", h)
        guard.record(ok, now)
        return ok
    }

    /** Error text after a wrong PIN (with waiting time if locked). */
    fun pinError(): String {
        val w = lockSec()
        return if (w > 0) "Zu viele Fehlversuche. Bitte in $w s erneut versuchen." else "Falsche PIN"
    }

    fun setPin(c: Context, pin: String) {
        if (!ParentalLogic.validPin(pin)) return
        val salt = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        prefs(c).edit().putString("parental_salt", salt).putString("parental_hash", ParentalLogic.hash(pin, salt)).commit()
        pinSet = true
        version++   // 2.0.10: with a PIN, Hide locks adult titles instead of removing them
    }

    fun clearPin(c: Context) {
        pinSet = false
        sessionUnlocked = false
        unlocked = false
        // Wipe the hash everywhere it can live: the active profile file, the unscoped file,
        // and every other profile's ipvio_general (an older build or a profile switch can leave a copy).
        fun wipe(p: android.content.SharedPreferences) {
            p.edit().remove("parental_salt").remove("parental_hash").commit()
        }
        wipe(prefs(c))
        wipe(c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
        val ids = runCatching { Profiles.list.map { it.id } }.getOrDefault(emptyList())
        for (id in (ids + 0).distinct()) {
            wipe(c.applicationContext.getSharedPreferences(Profiles.scopedName(PREFS, id), Context.MODE_PRIVATE))
        }
        version++
    }

    /**
     * MR TV 2 (2.0.10): lock instead of hide. With Hide adult content on AND a PIN set, adult titles are not removed from
     * the list: they stay in their own Adults category (Live TV, Movies, Series), locked. Playing one asks for the PIN;
     * the right PIN unlocks them until the app is closed (or the profile changes). Without a PIN, Hide removes them as before.
     */
    val lockInsteadOfHide: Boolean get() = hideAdult && pinSet
    /** This app session only (never saved). */
    var sessionUnlocked by mutableStateOf(false)
        private set
    /** Adult titles are in the list but need the PIN before they play. */
    val adultLocked: Boolean get() = lockInsteadOfHide && !sessionUnlocked

    /** The PIN from the Adults category: right = adult titles open and play for this session. */
    fun unlockSession(c: Context, pin: String): Boolean {
        if (!verify(c, pin)) return false
        sessionUnlocked = true
        version++
        return true
    }

    fun filter(list: List<Item>): List<Item> = AdultContent.stripKeyword(list)
}

/**
 * MR TV 2 (2.0.9): is a title adult content? Its category is the Adults category (Live TV table or movie/series table)
 * or its category or title has an adult keyword.
 * 2.0.10: used to keep adult titles out of the home rows ("Recently added" …) and out of watch history / Continue watching,
 * whatever the profile or PIN. Search shows them again (as before 2.0.9) unless they are PIN-locked. They always stay
 * in their Adults category.
 */
object AdultContent {
    private val groupCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    @Volatile private var groupVer = -1
    @Volatile private var indexSrc: List<Item>? = null
    @Volatile private var indexVer = -1
    @Volatile private var adultIds: Set<String> = emptySet()
    @Volatile private var keywordIds: Set<String> = emptySet()
    @Volatile private var knownIds: Set<String> = emptySet()
    @Volatile private var adultLiveList: List<Item> = emptyList()
    @Volatile private var hasAdultLiveFlag = false
    @Volatile private var hasAdultsFlag = false

    internal fun resetForTest() {
        groupCache.clear(); groupVer = -1
        indexSrc = null; indexVer = -1
        adultIds = emptySet(); keywordIds = emptySet(); knownIds = emptySet()
        adultLiveList = emptyList(); hasAdultLiveFlag = false; hasAdultsFlag = false
        stripFor = null; idsFor = null
    }

    private fun bumpGroupsIfNeeded() {
        val v = LiveCats.version
        if (groupVer != v) {
            groupCache.clear()
            groupVer = v
            if (indexVer != v) indexSrc = null
        }
    }

    /** Classify the whole playlist once (background). Later [isAdult] / Hide / Live TV are map lookups. */
    fun index(list: List<Item>) {
        bumpGroupsIfNeeded()
        val v = LiveCats.version
        synchronized(this) { if (indexSrc === list && indexVer == v) return }
        val full = HashSet<String>()
        val kw = HashSet<String>()
        val known = HashSet<String>(list.size)
        val live = ArrayList<Item>()
        for (i in list) {
            known.add(i.id)
            val keyword = ParentalLogic.isAdult(i.group, i.title)
            if (keyword) kw.add(i.id)
            if (isAdultGroup(i.kind, i.group) || keyword) {
                full.add(i.id)
                if (i.kind == Kind.LIVE) live.add(i)
            }
        }
        synchronized(this) {
            indexSrc = list; indexVer = v
            adultIds = full; keywordIds = kw; knownIds = known
            adultLiveList = live
            hasAdultLiveFlag = live.isNotEmpty()
            hasAdultsFlag = full.isNotEmpty()
            idsFor = list; idsVer = v; ids = full
        }
    }

    fun isAdult(i: Item): Boolean {
        bumpGroupsIfNeeded()
        val src = indexSrc
        if (src != null && indexVer == LiveCats.version && i.id in knownIds) return i.id in adultIds
        return isAdultGroup(i.kind, i.group) || ParentalLogic.isAdult(i.group, i.title)
    }

    /** Title only (e.g. "XX: …"): used when the language filter is about to drop an entry. */
    fun isAdultName(name: String): Boolean = ParentalLogic.isAdult("", name)

    /** Provider language tag "XX" is the usual code for adult packs; never treat it as a hidden language. */
    fun isAdultLang(lang: String): Boolean = lang.equals("XX", ignoreCase = true) || lang.equals("xx", ignoreCase = true)

    private fun adultGroup(kind: Kind, group: String): Boolean =
        if (kind == Kind.LIVE) LiveCats.info(group).country == LiveCats.ADULT || LiveCats.looksAdult(group)
        else VodCats.info(group).country == VodCats.ADULT

    /**
     * MR TV 2 (2.0.10): is the whole category adult content (Adults category of the tables, or an adult keyword in its name,
     * e.g. "FOR ADULTS", "VOD - ADULT +18")? The language filter never drops these categories, so the adult titles are
     * always loaded (their "XX" tag is no language anyone picks).
     */
    fun isAdultGroup(kind: Kind, group: String): Boolean {
        bumpGroupsIfNeeded()
        return groupCache.getOrPut(kind.name + "|" + group) { adultGroup(kind, group) || ParentalLogic.isAdult(group, "") }
    }

    fun hasAdults(l: List<Item>): Boolean {
        if (indexSrc === l && indexVer == LiveCats.version) return hasAdultsFlag
        return l.any { isAdult(it) }
    }

    fun hasAdultLive(l: List<Item>): Boolean {
        if (indexSrc === l && indexVer == LiveCats.version) return hasAdultLiveFlag
        if (indexSrc != null && indexVer == LiveCats.version && knownIds.isNotEmpty()) {
            val unknown = l.any { it.id !in knownIds }
            if (!unknown) return l.any { it.kind == Kind.LIVE && it.id in adultIds }
        }
        return l.any { it.kind == Kind.LIVE && isAdult(it) }
    }

    fun adultLive(l: List<Item>): List<Item> {
        if (indexSrc === l && indexVer == LiveCats.version) return adultLiveList
        return l.filter { it.kind == Kind.LIVE && isAdult(it) }
    }

    fun strip(l: List<Item>): List<Item> {
        if (l.isEmpty()) return l
        if (indexSrc === l && indexVer == LiveCats.version) return if (!hasAdultsFlag) l else l.filterNot { it.id in adultIds }
        var any = false
        val out = ArrayList<Item>(l.size)
        for (i in l) if (isAdult(i)) any = true else out.add(i)
        return if (!any) l else out
    }

    /** Hide-adult uses only the keyword rules (same as the old [Parental.filter]), not the category table. */
    fun stripKeyword(l: List<Item>): List<Item> {
        if (l.isEmpty()) return l
        if (indexSrc === l && indexVer == LiveCats.version) {
            return if (keywordIds.isEmpty()) l else l.filterNot { it.id in keywordIds }
        }
        var any = false
        val out = ArrayList<Item>(l.size)
        for (i in l) if (ParentalLogic.isAdult(i.group, i.title)) any = true else out.add(i)
        return if (!any) l else out
    }

    // the same list object back for the same input (search keeps its index; no regex over the list on every screen)
    private var stripFor: List<Item>? = null
    private var stripVer = -1
    private var stripped: List<Item> = emptyList()
    @Synchronized fun stripCached(l: List<Item>): List<Item> {
        if (stripFor !== l || stripVer != LiveCats.version) { stripped = strip(l); stripFor = l; stripVer = LiveCats.version }
        return stripped
    }

    /** MR TV 2 (2.0.10): "Recently added" row = the newest [n] titles of [l], never adult titles (the row itself always stays). */
    fun recentlyAdded(l: List<Item>, n: Int = 40): List<Item> = strip(l).takeLast(n).reversed()

    /** MR TV 2 (2.0.10): watch history ("Recently watched") from the saved ids, never adult titles. */
    fun history(ids: List<String>, byId: Map<String, Item>, adult: Set<String> = emptySet()): List<Item> =
        ids.mapNotNull { if (it in adult) null else byId[it] }.filterNot { isAdult(it) }

    /** [l] without adult titles while they are PIN-locked ([Parental.adultLocked]), otherwise [l] itself. */
    fun unlessLocked(l: List<Item>): List<Item> = if (Parental.adultLocked) stripCached(l) else l

    // ids of the adult titles of the loaded list (for history, which only stores ids)
    private var idsFor: List<Item>? = null
    private var idsVer = -1
    private var ids: Set<String> = emptySet()
    @Synchronized fun idsOf(l: List<Item>): Set<String> {
        if (indexSrc === l && indexVer == LiveCats.version) return adultIds
        if (idsFor !== l || idsVer != LiveCats.version) {
            val s = HashSet<String>(); for (i in l) if (isAdult(i)) s.add(i.id)
            ids = s; idsFor = l; idsVer = LiveCats.version
        }
        return ids
    }

    /** Is the title with this id adult content (looked up in everything loaded, also what Hide removes)? */
    fun isAdultId(id: String): Boolean = id in idsOf(PlaylistStore.unfilteredChannels())
}

/**
 * MR TV 2 (2.0.10): movies whose release year is this year (from the provider's year / release date, or a year in
 * the title like "(2026)"). Adult titles are never included. Used for the Home "New Releases" row.
 */
object NewReleases {
    fun currentYear(): Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

    fun of(movies: List<Item>, year: Int = currentYear()): List<Item> {
        if (movies.isEmpty()) return movies
        return AdultContent.strip(movies).filter { it.year == year }
    }
}

