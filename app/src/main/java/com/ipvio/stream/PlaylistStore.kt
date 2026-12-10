package com.ipvio.stream

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.io.Reader
import java.io.Writer
import java.nio.charset.Charset
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class PL(val name: String, val url: String)

/**
 * Playlists: list of saved logins, loading, cache.
 *
 * Loading flow (designed for providers with 800,000+ entries and devices with little memory):
 * 1. The login is remembered BEFORE the download (crash, power loss, app closed → loading resumes on next start).
 * 2. Download into a file (pl_*.part), not into memory. If the server allows it, an interrupted download is resumed.
 * 3. Parse entry by entry. Hidden languages are only counted. If the list is too big for the device and no
 *    language has been chosen yet, the user is asked which languages to load.
 * 4. The shown titles are stored (pl_*.bin, fast start) and the whole list compressed (pl_*.m3u.gz, ~10 %),
 *    so a different language selection works without a new download.
 */
object PlaylistStore {
    /**
     * The loaded entries – already without the languages hidden by the language filter.
     * Hidden languages are never loaded into memory in the first place (large providers: 283,000 → e.g. 57,000 titles).
     */
    private var rawChannels by mutableStateOf<List<Item>>(emptyList())
    /**
     * Adopt a new list. [shown] = already filtered by parental control (computed in the background), otherwise it is done here –
     * so filtering (regex over all titles) does not have to happen on the main thread while drawing.
     */
    private fun setItems(l: List<Item>, shown: List<Item>? = null) {
        LibMatch.reset()
        AdultContent.index(l); HiddenFeeds.index(l)
        filtered = shown ?: shownOf(l); filteredFor = l; filteredVer = filterVer(); filteredBase = baseVer()
        rawChannels = l
    }

    /** State of the filters (parental control, "hide broken titles"): when it changes, the shown list is rebuilt. */
    // MR TV 2 (2.0.8 fix): with hidden groups the Live TV category table counts too (a country switch depends on it), so the
    // shown list is rebuilt when the table loads or a newer one arrives
    private fun filterVer(): Long = Parental.version * 10_000L + (if (DeadLinks.hide) DeadLinks.version else 0) + IgnoredGroups.version * 1_000_000L +
        (if (IgnoredGroups.isEmpty) 0L else LiveCats.version.toLong() shl 40)

    /**
     * Filter state without the switches themselves: a change here (parental control, broken titles, the Live TV category
     * table arriving) is applied at once; only a switch change on the filter page is refiltered in the background.
     */
    private fun baseVer(): Long = filterVer() - IgnoredGroups.version * 1_000_000L

    // IPVIO 1.4 port: only the "ignore" filter (categories / country switches) changed – refilter in the background
    private var refilterTick by mutableIntStateOf(0)
    @Volatile private var filteredBase = -1L
    @Volatile private var pendingVer = -1L
    private var refilterJob: Job? = null
    private val refilterScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Only the "ignore" filter changed (categories or countries switched in settings): filter the whole list in the background
     * instead of on the main thread while drawing. Until it is done, readers keep the previous list.
     */
    @Synchronized private fun refilterLater(raw: List<Item>, ver: Long) {
        if (pendingVer == ver) return
        pendingVer = ver
        refilterJob?.cancel()
        refilterJob = refilterScope.launch {
            val r = shownOf(raw)
            withContext(Dispatchers.Main) {
                if (rawChannels === raw && filterVer() == ver) {
                    filtered = r; filteredFor = raw; filteredVer = ver; filteredBase = baseVer()
                    refilterTick++
                }
                if (pendingVer == ver) pendingVer = -1L
            }
        }
    }

    internal fun shownOf(l: List<Item>): List<Item> {
        // MR TV 2 (2.0.10): with a PIN set, Hide locks adult titles instead of removing them (see [Parental.lockInsteadOfHide]):
        // they stay in their Adults category and ask for the PIN before playing
        AdultContent.index(l); HiddenFeeds.index(l)
        var r = if (Parental.hideAdult && !Parental.pinSet) Parental.filter(l) else l
        if (DeadLinks.hide) r = DeadLinks.filter(r)
        if (!IgnoredGroups.isEmpty) r = IgnoredGroups.filter(r)
        return r
    }
    @Volatile private var filteredFor: List<Item>? = null
    @Volatile private var filteredVer = -1L
    @Volatile private var filtered: List<Item> = emptyList()

    /** Number of titles per language in the whole playlist (including hidden ones) – for the language selection in settings. */
    var langCounts by mutableStateOf<Map<String, Int>>(emptyMap())
        private set
    /** Amount of data per language of the whole playlist – for the memory estimate ([fits]). */
    var langBytes by mutableStateOf<Map<String, Long>>(emptyMap())
        private set
    /** The language selection with which the shown titles were read. */
    @Volatile private var shownHidden: Set<String> = emptySet()

    /** All entries as the app shows them: without hidden languages and, with parental control active, without adult content. */
    val channels: List<Item>
        get() {
            val raw = rawChannels
            val ver = filterVer()
            @Suppress("UNUSED_VARIABLE") val tick = refilterTick
            if (!Parental.hideAdult && !DeadLinks.hide && IgnoredGroups.isEmpty) return raw
            if (raw === filteredFor && ver != filteredVer && baseVer() == filteredBase) {
                // Only "ignore" changed: keep the previous list for a moment, filter in the background
                refilterLater(raw, ver)
                return filtered
            }
            if (raw !== filteredFor || ver != filteredVer) {
                filtered = shownOf(raw); filteredFor = raw; filteredVer = ver; filteredBase = baseVer()
            }
            return filtered
        }

    /** Tests only: forget the shown list (as after a fresh app start). */
    internal fun clearForTest() { AdultContent.resetForTest(); setItems(emptyList()); error = null }

    /** All loaded entries without the "Ignore" filters, parental control and broken titles – for managing ignored groups. */
    fun unfilteredChannels(): List<Item> = rawChannels

    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    /** true while downloading or parsing (not during fast reading of the cache) – then show the loading screen. */
    var heavy by mutableStateOf(false)
        private set
    /** Progress for the loading screen: current step, processed bytes and total size (-1 = unknown). */
    var phase by mutableStateOf("")
        private set
    var bytesRead by mutableLongStateOf(0L)
        private set
    var totalBytes by mutableLongStateOf(-1L)
        private set
    /** true as soon as download and parsing are done and only saving remains. */
    var downloadDone by mutableStateOf(false)
        private set
    /** Pending question: which languages should be loaded (very large playlist)? The loading screen then shows the selection. */
    var langAsk by mutableStateOf<LangAsk?>(null)
        private set
    /** Start of the running download/parse (for the hints on long load times in the loading screen), 0 = none. */
    var loadStarted by mutableLongStateOf(0L)
        private set
    /** User wants to choose languages after all while loading: ask after the download or immediately while parsing. */
    var askRequested by mutableStateOf(false)
        private set
    var epgUrls: List<String> = emptyList()
    var catOrder by mutableStateOf<Map<String, Int>>(emptyMap())
    val lists = mutableStateListOf<PL>()
    var active by mutableIntStateOf(0)

    // ------------------------------------------------------------------ mehrere Playlists gleichzeitig (Runde 20)
    /** Further playlists shown in addition to the active one (key = hash of the address, see [MultiLogic]). */
    var multi by mutableStateOf<Set<Int>>(emptySet())
        private set
    /** Merged list of all shown sources (with the duplicates hidden in "All"). */
    var merged by mutableStateOf(MultiLogic.Merged(emptyList(), emptySet(), emptyMap()))
        private set
    /** Names of the shown sources: 0 = active playlist, then the others. */
    var sourceNames by mutableStateOf<List<String>>(emptyList())
        private set
    /** Notice when a further playlist could not be loaded. */
    var extraError by mutableStateOf<String?>(null)
    private class Extra(val items: List<Item>, val epg: List<String>, val order: Map<String, Int>)
    private val extras = LinkedHashMap<String, Extra>()
    @Volatile private var primaryItems: List<Item> = emptyList()
    @Volatile private var primaryUrl: String? = null
    private var primaryEpg: List<String> = emptyList()
    private var primaryOrder: Map<String, Int> = emptyMap()
    private var epgSig = 0L
    private var inited = false
    private val loadLock = Mutex()
    @Volatile private var job: Job? = null
    /** Last parse was too big: show the language selection on the next load with a UI. */
    @Volatile private var askNext = false
    @Volatile private var call: Call? = null
    /** MR TV 2: the running API loader, so [cancel] can stop its requests. */
    @Volatile private var apiLoader: XtreamApi? = null

    private val client = Net.withTimeouts(20, 120).newBuilder().addInterceptor(TlsFallback.interceptor()).build()

    private val XTREAM = Regex("""^(https?://[^/]+)/get\.php\?.*?username=([^&]+).*?password=([^&]+)""")
    // MR TV 2: one identifier for every panel request, like MR TV 1.3 ("MRTV2/<version>", see Rebrand.USER_AGENT)
    private val UA: String get() = Rebrand.USER_AGENT
    /** A fully downloaded but not yet parsed list is reused for this long. */
    private const val RAW_MAX_AGE = 12 * 3_600_000L
    /** Free space that should remain at least after the download. */
    private const val SPACE_RESERVE = 64L * 1024 * 1024

    const val MSG_CANCEL = "Laden abgebrochen. Deine Angaben bleiben gespeichert."
    const val MSG_TOO_BIG = "Die gewählten Inhalte sind zu groß für den Speicher dieses Geräts. Bitte weniger Sprachen wählen."

    /** Question for very large playlists: which languages should be loaded? */
    class LangAsk(val counts: Map<String, Int>, val bytes: Map<String, Long>, val preselect: Set<String>, val budget: Long) {
        internal val answer = CompletableDeferred<Set<String>?>()
        val titles: Int get() = counts.values.sum()
        fun titlesOf(shown: Set<String>): Int = counts.entries.sumOf { if (it.key in shown) it.value else 0 }
        fun estimate(shown: Set<String>): Long = LoadLogic.estimate(bytes, counts.keys - shown)
        fun fits(shown: Set<String>): Boolean = estimate(shown) <= budget
        /** Chosen (shown) languages, null = cancel. */
        fun choose(shown: Set<String>?) { answer.complete(shown) }
        /** Skip: load the whole playlist. */
        fun chooseAll() { answer.complete(counts.keys) }
    }

    /** Show the language selection anyway while loading (hint after 15 minutes). */
    fun requestLanguageChoice() { askRequested = true }

    /** Thrown while parsing when the user requested the language selection in the meantime. */
    private class AskAgain : RuntimeException("Sprachauswahl")

    /** Language of the device (not of the app), e.g. "de". */
    private fun systemLang(): String = try {
        android.content.res.Resources.getSystem().configuration.locales[0].language
    } catch (e: Exception) { java.util.Locale.getDefault().language }

    /** How much memory the playlist may use at most. */
    fun budget(): Long = LoadLogic.budget(Runtime.getRuntime().maxMemory())

    /** Does this language selection fit in memory? (Estimate from the last parse; unknown = yes.) */
    fun fits(hidden: Set<String>): Boolean = LoadLogic.fits(langBytes, hidden, budget())

    /** Cancel the running load (back twice in the loading screen). The data stays saved. */
    fun cancel() {
        error = MSG_CANCEL
        askRequested = false
        langAsk?.choose(null)
        runCatching { call?.cancel() }
        runCatching { apiLoader?.cancelAll() }
        job?.cancel()
    }

    private fun cancelled() = job?.isActive == false

    private fun prefs(c: Context) = c.getSharedPreferences("ipvio", Context.MODE_PRIVATE)

    private fun ensure(c: Context) {
        if (inited) return
        inited = true
        cleanupStale(c)
        val p = prefs(c)
        // Prefers the encrypted version; the old plain-text version is adopted and replaced on first start.
        val enc = p.getString("lists_enc", null)
        val json = (if (enc != null) Secrets.decrypt(enc) else null) ?: p.getString("lists", "[]")
        try {
            val a = JSONArray(json)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                lists.add(PL(o.getString("name"), o.getString("url")))
            }
        } catch (e: Exception) {
        }
        val old = p.getString("url", null)
        if (lists.isEmpty() && old != null) lists.add(PL(hostOf(old), old))
        active = p.getInt("active", 0).coerceIn(0, maxOf(lists.size - 1, 0))
        multi = MultiLogic.decodeKeys(p.getString("multi", null))
        if (enc == null && lists.isNotEmpty()) persist(c)   // Übernahme der alten Klartext-Liste (nach dem Setzen von "active")
    }

    /** Delete leftovers of aborted downloads older than two days (a raw file can be over 200 MB). */
    private fun cleanupStale(c: Context) {
        runCatching {
            val now = System.currentTimeMillis()
            c.filesDir.listFiles { f ->
                f.name.startsWith("pl_") && (f.name.endsWith(".m3u") || f.name.endsWith(".part") || f.name.endsWith(".info") || f.name.endsWith(".tmp"))
            }?.filter { now - it.lastModified() > 2 * 86_400_000L }?.forEach { it.delete() }
        }
    }

    private fun persist(c: Context) {
        val a = JSONArray()
        for (l in lists) a.put(JSONObject().put("name", l.name).put("url", l.url))
        val e = prefs(c).edit().putInt("active", active).putString("multi", MultiLogic.encodeKeys(multi)).remove("url")
        val token = Secrets.encrypt(a.toString())
        if (token != null) e.putString("lists_enc", token).remove("lists")
        else e.putString("lists", a.toString()).remove("lists_enc")
        e.apply()
    }

    // ------------------------------------------------------------------ gemerkter Ladeauftrag

    /** The playlist currently being added (or not finished last time), otherwise null. */
    fun pending(c: Context): LoadLogic.Pending? {
        val p = prefs(c)
        val enc = p.getString("pending_enc", null)
        return LoadLogic.Pending.decode((if (enc != null) Secrets.decrypt(enc) else null) ?: p.getString("pending", null))
    }

    private fun writePending(c: Context, v: LoadLogic.Pending?) {
        val e = prefs(c).edit()
        if (v == null) e.remove("pending_enc").remove("pending")
        else {
            val token = Secrets.encrypt(v.encode())
            if (token != null) e.putString("pending_enc", token).remove("pending") else e.putString("pending", v.encode()).remove("pending_enc")
        }
        e.commit()   // sofort auf die Platte: ein Absturz direkt danach darf nichts verlieren
    }

    fun clearPending(c: Context) = writePending(c, null)

    private fun failPending(c: Context, msg: String) {
        runCatching { pending(c)?.let { writePending(c, it.copy(state = LoadLogic.FAILED, msg = msg)) } }
    }

    /** Playlists for transfer to another device (plain text – only via the code-protected route). */
    fun exportLists(c: Context): JSONArray {
        ensure(c)
        val a = JSONArray()
        for (l in lists) a.put(JSONObject().put("name", l.name).put("url", l.url))
        return a
    }

    /** Add transferred playlists (existing addresses stay as they are). Without an active list the first becomes active. */
    fun importLists(c: Context, a: JSONArray) {
        ensure(c)
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val u = PlaylistLogic.normalizeUrl(o.optString("url")) ?: continue
            if (u.startsWith("file://")) continue   // Dateien liegen nur auf dem alten Gerät
            if (lists.none { it.url == u }) lists.add(PL(o.optString("name").ifBlank { hostOf(u) }, u))
        }
        active = active.coerceIn(0, maxOf(lists.size - 1, 0))
        persist(c)
        // Write to disk immediately (the app restarts right away)
        prefs(c).edit().commit()
    }

    fun hostOf(url: String): String {
        // MR TV 2: the built-in server address is never shown in the app
        if (Rebrand.isBuiltInServer(url)) return Rebrand.SHORT_NAME
        if (url.startsWith("file://")) return url.substringAfterLast('/').substringBeforeLast('.').ifBlank { "Playlist" }
        return try {
            val u = StalkerLogic.parse(url)?.portal ?: url
            android.net.Uri.parse(u).host ?: "Playlist"
        } catch (e: Exception) { "Playlist" }
    }

    fun savedUrl(c: Context): String? { ensure(c); return lists.getOrNull(active)?.url }

    /** Xtream address (user and password URL-encoded) or null if a value is missing or invalid. */
    fun xtreamUrl(host: String, user: String, pass: String): String? = PlaylistLogic.xtreamUrl(host, user, pass)

    fun activate(c: Context, i: Int) { ensure(c); if (i in lists.indices) { active = i; persist(c) } }

    fun rename(c: Context, i: Int, name: String) {
        ensure(c)
        if (i in lists.indices && name.isNotBlank()) { lists[i] = PL(name.trim(), lists[i].url); persist(c) }
    }

    fun remove(c: Context, i: Int) {
        ensure(c)
        if (i !in lists.indices) return
        deleteFiles(c, lists[i].url)
        extras.remove(lists[i].url)
        multi = multi - mkey(lists[i].url)
        lists.removeAt(i)
        active = active.coerceIn(0, maxOf(lists.size - 1, 0))
        persist(c)
        if (lists.isEmpty()) setItems(emptyList())
    }

    private fun fetchOrder(url: String): Map<String, Int> {
        val m = XTREAM.find(ServerAddress.rebase(url)) ?: return emptyMap()
        val base = "${m.groupValues[1]}/player_api.php?username=${m.groupValues[2]}&password=${m.groupValues[3]}&action="
        val out = LinkedHashMap<String, Int>()
        for (act in listOf("get_vod_categories", "get_series_categories", "get_live_categories")) {
            try {
                val body = client.newCall(Request.Builder().url(base + act).build()).execute().use { r ->
                    if (r.isSuccessful) r.body?.string() else null
                } ?: continue
                val a = JSONArray(body)
                for (i in 0 until a.length()) {
                    val n = a.getJSONObject(i).optString("category_name")
                    if (n.isNotBlank() && !out.containsKey(n)) out[n] = i
                }
            } catch (e: Exception) {
            }
        }
        return out
    }

    // ------------------------------------------------------------------ Dateien je Playlist

    /**
     * Key of the files of a playlist. 2.0.17: follows the address in use ([ServerAddress.rebase]), so a repointed server
     * never reuses a stored list whose channel addresses name the old one. [mkey] is the stable identity of a saved login.
     */
    private fun key(url: String) = ServerAddress.rebase(url.trim()).hashCode()
    private fun mkey(url: String) = url.trim().hashCode()
    internal fun cacheFile(c: Context, url: String) = File(c.filesDir, "pl_" + key(url) + ".bin")
    internal fun gzFile(c: Context, url: String) = File(c.filesDir, "pl_" + key(url) + ".m3u.gz")
    private fun rawFile(c: Context, url: String) = File(c.filesDir, "pl_" + key(url) + ".m3u")
    private fun partFile(c: Context, url: String) = File(c.filesDir, "pl_" + key(url) + ".part")
    private fun infoFile(c: Context, url: String) = File(c.filesDir, "pl_" + key(url) + ".info")
    private fun tmp(f: File) = File(f.path + ".tmp")

    private fun deleteFiles(c: Context, url: String) {
        if (url.startsWith("file://")) runCatching { File(java.net.URI(url)).takeIf { it.path.contains("/imports/") }?.delete() }
        val main = listOf(cacheFile(c, url), gzFile(c, url), rawFile(c, url), partFile(c, url), infoFile(c, url), Catchup.file(c, url))
        // also what an earlier address of the same login left behind
        val k0 = mkey(url)
        val old = listOf(".bin", ".m3u.gz", ".m3u", ".part", ".info", ".cu").map { File(c.filesDir, "pl_$k0$it") }
        (main + main.map { tmp(it) } + old + old.map { tmp(it) }).forEach { runCatching { it.delete() } }
    }

    private fun writeCache(
        c: Context, url: String, list: List<Item>, epg: List<String>, order: Map<String, Int>,
        counts: Map<String, Int>, bytes: Map<String, Long>, hidden: Set<String>
    ) {
        try {
            val f = cacheFile(c, url)
            val t = tmp(f)
            BufferedOutputStream(FileOutputStream(t), 1 shl 16).use { PlaylistCacheIO.write(it, url, list, epg, order, counts, bytes, hidden) }
            f.delete()
            t.renameTo(f)
        } catch (e: Exception) {
        }
    }

    private fun readHeader(c: Context, url: String): PlaylistCacheIO.Cached? {
        val f = cacheFile(c, url)
        if (!f.exists()) return null
        return try {
            BufferedInputStream(FileInputStream(f), 1 shl 12).use { PlaylistCacheIO.readHeader(it, url) }
        } catch (e: Exception) {
            runCatching { f.delete() }
            null
        }
    }

    private fun readCache(c: Context, url: String, hidden: Set<String>): PlaylistCacheIO.Cached? {
        val f = cacheFile(c, url)
        if (!f.exists()) return null
        return try {
            BufferedInputStream(FileInputStream(f), 1 shl 16).use { PlaylistCacheIO.read(it, url, hidden, guard(askable = false)) }
        } catch (e: ParseStop) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { f.delete() }
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    private fun sig(l: List<Item>): Long {
        var s = l.size.toLong()
        for (i in l) s = s * 31 + i.id.hashCode()
        return s
    }

    /**
     * Guard for long reads (every 2,000 entries): abort by the user, and stop before memory runs out.
     * A controlled abort with a notice is better than a crash in the middle of parsing.
     */
    private fun guard(askable: Boolean = true): () -> Unit {
        val j = job
        return {
            if (j != null && !j.isActive) throw CancellationException("abgebrochen")
            if (askable && askRequested) throw AskAgain()
            if (Mem.heapTight(0.85)) {
                System.gc()
                if (Mem.heapTight(0.85)) throw ParseStop("Speicher")
            }
        }
    }

    // ------------------------------------------------------------------ Download

    /** Downloads the list into a file, with up to two retries on connection loss (resumed if the server allows it). */
    private suspend fun downloadWithRetry(c: Context, u: String): Pair<File, Charset> {
        var last: IOException? = null
        for (attempt in 0 until 3) {
            try {
                return download(c, u)
            } catch (e: IOException) {
                if (cancelled()) throw CancellationException("abgebrochen")
                if (!PlaylistLogic.retryable(e)) throw e
                last = e
                if (attempt < 2) { phase = "Verbindung unterbrochen – neuer Versuch …"; delay(3000) }
            }
        }
        throw last ?: IOException("Download")
    }

    /**
     * 2.0.17: the sign-in / load failed with a connection error on the MR TV server: read the signed server-address file once
     * more and, if it names another address, try again with it before the error ("Can't reach the server") is shown.
     * Each attempt keeps its own timeouts and the 25 s watchdog; the file read has short timeouts. Wrong credentials, a full disk
     * or a user cancel never trigger it.
     */
    private suspend fun downloadWithRepoint(c: Context, u: String): Pair<File, Charset> {
        try {
            return downloadWithRetry(c, u)
        } catch (e: Exception) {
            if (e is CancellationException || cancelled()) throw e
            if (!Rebrand.isBuiltInServer(u) || !ServerAddress.isConnectionFailure(e)) throw e
            if (!ServerAddress.refetchAndAdopt(c)) throw e
            phase = "Verbindung unterbrochen – neuer Versuch …"
        }
        return downloadWithRetry(c, u)
    }

    private fun charsetOf(name: String?): Charset = try { Charset.forName(name ?: "UTF-8") } catch (e: Exception) { Charsets.UTF_8 }

    /**
     * Downloads the list into a file – not into working memory. Returns the finished file and its charset.
     * If a fully downloaded but unparsed file exists (crash/power loss while parsing), it is used.
     */
    private fun download(c: Context, u: String): Pair<File, Charset> {
        // Uploaded file (phone page or file picker): already on the device
        if (u.startsWith("file://")) {
            val f = File(java.net.URI(u))
            if (!f.exists() || f.length() == 0L) throw PlaylistError("Die Playlist-Datei ist nicht mehr da. Bitte erneut hochladen.")
            phase = "Playlist wird gelesen …"
            return f to Charsets.UTF_8
        }
        StalkerLogic.parse(u)?.let { return downloadStalker(c, u, it) }
        val acct = XtreamLogic.fromUrl(ServerAddress.rebase(u)) ?: return downloadList(c, u)
        // MR TV 2: the built-in MR TV server refuses get.php (error 884) – go straight to its API, like MR TV 1.3
        if (Rebrand.isBuiltInServer(u)) return downloadApi(c, u, acct)
        // If get.php has already failed once for this login, use the API right away
        if (useApi(c, u)) return downloadApi(c, u, acct)
        val got = try {
            downloadList(c, u)
        } catch (e: PlaylistError) {
            return apiInstead(c, u, acct, e)
        }
        val head = runCatching { got.first.inputStream().use { s -> val b = ByteArray(512); val k = s.read(b); if (k > 0) String(b, 0, k, got.second) else "" } }.getOrDefault("")
        if (XtreamLogic.looksLikeM3u(head)) return got
        // 200, but no list (error page, empty response): try the API
        got.first.delete(); infoFile(c, u).delete()
        return apiInstead(c, u, acct, PlaylistError("Der Server hat keine gültige Playlist geliefert."))
    }

    private fun apiKey(u: String) = "xt_api_" + key(u)
    private fun useApi(c: Context, u: String) = prefs(c).getBoolean(apiKey(u), false)

    /**
     * get.php failed: load via player_api.php and remember that for this login.
     * MR TV 2: if that fails too, the API's own error is shown (not the get.php one, which hid the real cause).
     */
    private fun apiInstead(c: Context, u: String, acct: XtreamLogic.Acct, first: PlaylistError): Pair<File, Charset> {
        if (cancelled()) throw CancellationException("abgebrochen")
        return try {
            val r = downloadApi(c, u, acct)
            prefs(c).edit().putBoolean(apiKey(u), true).apply()
            r
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw e
        }
    }

    /** API access for the episodes of a series that are only loaded when it is opened ([LazySeries]). */
    internal fun xtreamApi(): XtreamApi = XtreamApi(client, UA)

    /** Build the list via the provider's API (see [XtreamApi]) and store it like a finished download. */
    private fun downloadApi(c: Context, u: String, acct: XtreamLogic.Acct): Pair<File, Charset> {
        val raw = rawFile(c, u)
        val info = infoFile(c, u)
        val part = partFile(c, u)
        val pi = LoadLogic.PartInfo.decode(runCatching { info.readText() }.getOrNull())?.takeIf { it.urlHash == key(u) }
        if (pi != null && raw.exists() && raw.length() > 0 && System.currentTimeMillis() - raw.lastModified() < RAW_MAX_AGE) {
            return raw to Charsets.UTF_8
        }
        raw.delete(); part.delete()
        bytesRead = 0L; totalBytes = -1L; downloadDone = false
        val api = XtreamApi(client, UA)
        // MR TV 2: the built-in server gets one request at a time (channels, movies, series)
        api.parallel = !Rebrand.isBuiltInServer(u)
        apiLoader = api
        api.onPhase = { phase = it }
        api.check = { if (cancelled()) throw CancellationException("abgebrochen") }
        val counter = CountingOut(FileOutputStream(part)) { bytesRead = it }
        try {
            val n = OutputStreamWriter(BufferedOutputStream(counter, 1 shl 16), Charsets.UTF_8).use { w -> api.write(acct, w) }
            if (n == 0) throw PlaylistError("Keine Sender in der Playlist gefunden.")
        } catch (e: Throwable) {
            part.delete()
            throw e
        } finally {
            apiLoader = null
        }
        info.writeText(LoadLogic.PartInfo(key(u), null, null, "UTF-8").encode())
        if (!part.renameTo(raw)) throw IOException("Datei konnte nicht umbenannt werden")
        return raw to Charsets.UTF_8
    }

    /** Stalker portal: build the list via the portal's API (see [StalkerApi]). */
    private fun downloadStalker(c: Context, u: String, src: StalkerLogic.Source): Pair<File, Charset> {
        val raw = rawFile(c, u)
        val info = infoFile(c, u)
        val part = partFile(c, u)
        val pi = LoadLogic.PartInfo.decode(runCatching { info.readText() }.getOrNull())?.takeIf { it.urlHash == key(u) }
        if (pi != null && raw.exists() && raw.length() > 0 && System.currentTimeMillis() - raw.lastModified() < RAW_MAX_AGE) return raw to Charsets.UTF_8
        raw.delete(); part.delete()
        bytesRead = 0L; totalBytes = -1L; downloadDone = false
        val counter = CountingOut(FileOutputStream(part)) { bytesRead = it }
        try {
            OutputStreamWriter(BufferedOutputStream(counter, 1 shl 16), Charsets.UTF_8).use { w ->
                StalkerApi.write(src, w, { phase = it }, { if (cancelled()) throw CancellationException("abgebrochen") })
            }
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
        info.writeText(LoadLogic.PartInfo(key(u), null, null, "UTF-8").encode())
        if (!part.renameTo(raw)) throw IOException("Datei konnte nicht umbenannt werden")
        return raw to Charsets.UTF_8
    }

    private fun downloadList(c: Context, u: String): Pair<File, Charset> {
        val raw = rawFile(c, u)
        val info = infoFile(c, u)
        val part = partFile(c, u)
        val pi = LoadLogic.PartInfo.decode(runCatching { info.readText() }.getOrNull())?.takeIf { it.urlHash == key(u) }
        if (pi != null && raw.exists() && raw.length() > 0 && System.currentTimeMillis() - raw.lastModified() < RAW_MAX_AGE) {
            return raw to charsetOf(pi.charset)
        }
        raw.delete()
        var offset = if (pi != null && part.exists()) part.length() else 0L
        // After a power loss the last written bytes may be missing or corrupt: go back a bit
        if (offset > 0) { offset = maxOf(0L, offset - 65_536); RandomAccessFile(part, "rw").use { it.setLength(offset) } }
        val extra = if (pi != null) LoadLogic.resumeHeaders(offset, pi.etag, pi.lastModified) else emptyMap()
        if (extra.isEmpty()) offset = 0L
        val rb = Request.Builder().url(u).header("User-Agent", UA)
        extra.forEach { (k, v) -> rb.header(k, v) }
        phase = if (offset > 0) "Download wird fortgesetzt …" else "Verbindung zum Server wird aufgebaut …"
        bytesRead = offset; totalBytes = -1L; downloadDone = false
        val cl = client.newCall(rb.build())
        call = cl
        try {
            cl.execute().use { r ->
                var append = false
                when (LoadLogic.resumeAction(r.code, r.header("Content-Range"), offset)) {
                    LoadLogic.APPEND -> append = true
                    LoadLogic.RESTART -> offset = 0L
                    else -> {
                        if (offset > 0) { part.delete(); info.delete() }   // Fortsetzen ging schief: beim nächsten Versuch von vorn
                        throw PlaylistError(if (r.code == 206 || r.code == 416) "Download konnte nicht fortgesetzt werden. Bitte erneut versuchen." else PlaylistLogic.httpError(r.code))
                    }
                }
                val body = r.body ?: throw PlaylistError("Der Server hat keine Daten geliefert.")
                val len = body.contentLength()
                val total = when {
                    append && len >= 0 -> offset + len
                    append -> LoadLogic.rangeTotal(r.header("Content-Range"))
                    else -> len
                }
                totalBytes = total
                if (len > 0 && c.filesDir.usableSpace < len + SPACE_RESERVE) throw PlaylistError(PlaylistLogic.NO_SPACE)
                val cs = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                info.writeText(LoadLogic.PartInfo(key(u), r.header("ETag"), r.header("Last-Modified"), cs.name()).encode())
                phase = if (append) "Download wird fortgesetzt …" else "Playlist wird heruntergeladen …"
                FileOutputStream(part, append).use { fo ->
                    val out = BufferedOutputStream(fo, 1 shl 16)
                    val buf = ByteArray(1 shl 16)
                    val ins = body.byteStream()
                    var n = offset
                    var last = 0L
                    while (true) {
                        val k = ins.read(buf)
                        if (k < 0) break
                        out.write(buf, 0, k)
                        n += k
                        if (n - last >= 262_144) {
                            last = n; bytesRead = n
                            if (cancelled()) throw CancellationException("abgebrochen")
                        }
                    }
                    out.flush()
                    bytesRead = n
                }
                if (total > 0 && part.length() < total) throw IOException("Download unvollständig")
            }
        } finally {
            call = null
        }
        if (part.length() == 0L) throw PlaylistError("Der Server hat keine Daten geliefert.")
        raw.delete()
        if (!part.renameTo(raw)) throw IOException("Datei konnte nicht umbenannt werden")
        return raw to charsetOf(LoadLogic.PartInfo.decode(runCatching { info.readText() }.getOrNull())?.charset)
    }

    // ------------------------------------------------------------------ Einlesen

    private class Built(val parsed: ParsedPlaylist, val hidden: Set<String>)

    /** Reads a file (downloaded or stored compressed) with progress; [teeTo] = store compressed at the same time. */
    private fun <T> readFile(src: File, gz: Boolean, cs: Charset, teeTo: File?, body: (Reader) -> T): T {
        totalBytes = src.length(); bytesRead = 0L; downloadDone = false
        val fin = CountingStream(FileInputStream(src)) { bytesRead = it }
        val ins: InputStream = if (gz) GZIPInputStream(BufferedInputStream(fin, 1 shl 16), 1 shl 16) else BufferedInputStream(fin, 1 shl 16)
        var reader: Reader = InputStreamReader(ins, if (gz) Charsets.UTF_8 else cs)
        var w: Writer? = null
        try {
            if (teeTo != null) {
                w = OutputStreamWriter(FastGzip(FileOutputStream(teeTo)), Charsets.UTF_8)
                reader = TeeReader(reader, w)
            }
            val r = body(reader)
            w?.close()
            w = null
            return r
        } catch (e: Throwable) {
            runCatching { w?.close() }
            teeTo?.delete()
            throw e
        } finally {
            runCatching { reader.close() }
        }
    }

    /**
     * Parses a list. If no language has been chosen yet (and not deliberately "all") and the list is large for this device,
     * it is first counted quickly and then asked ([ask]) – without a question (background) it is aborted.
     * If the user requests the language selection meanwhile, it asks again and parses again.
     */
    private suspend fun build(c: Context, src: File, gz: Boolean, cs: Charset, ask: Boolean, teeTo: File?, forceAsk: Boolean = false): Built {
        var force = forceAsk
        while (true) {
            try {
                return buildOnce(c, src, gz, cs, ask, teeTo, force)
            } catch (e: AskAgain) {
                if (!ask) throw PlaylistError(MSG_TOO_BIG)
                force = true
            }
        }
    }

    private suspend fun buildOnce(c: Context, src: File, gz: Boolean, cs: Charset, ask: Boolean, teeTo: File?, forceAsk: Boolean): Built {
        var hidden = LangFilter.hidden
        val budget = budget()
        val wantAsk = ask && (forceAsk || askRequested)
        askRequested = false
        val unchosen = hidden.isEmpty() && !LangFilter.allChosen
        if (wantAsk || unchosen) {
            val size = if (gz) src.length() * 12 else src.length()
            if (wantAsk || size > budget) {
                phase = "Playlist wird geprüft …"
                val scan = readFile(src, gz, cs, null) { r -> M3uParser.scanStream(r, guard()) }
                if (wantAsk || LoadLogic.estimate(scan.bytes, hidden) > budget) {
                    if (!ask) throw PlaylistError(MSG_TOO_BIG)
                    val now = scan.counts.keys - hidden
                    val pre = if (hidden.isNotEmpty() && now.isNotEmpty()) now else LoadLogic.systemPreselect(scan.counts, systemLang())
                    val shown = askLanguages(scan.counts, scan.bytes, budget, pre) ?: throw PlaylistError(MSG_CANCEL)
                    hidden = scan.counts.keys - shown
                    LangFilter.set(c, hidden)
                    loadStarted = System.currentTimeMillis()
                }
            }
        }
        phase = "Titel werden eingelesen …"
        val parsed = readFile(src, gz, cs, teeTo) { r -> M3uParser.parseStream(r, hidden, guard()) }
        return Built(parsed, hidden)
    }

    private suspend fun askLanguages(counts: Map<String, Int>, bytes: Map<String, Long>, budget: Long, preselect: Set<String>): Set<String>? {
        val a = LangAsk(counts, bytes, preselect, budget)
        langAsk = a
        phase = "Sprachen auswählen"
        try {
            return a.answer.await()
        } finally {
            langAsk = null
        }
    }

    private fun epgFor(u: String, fromList: List<String>): List<String> {
        val urls = ArrayList(fromList)
        XTREAM.find(ServerAddress.rebase(u))?.let { urls.add("${it.groupValues[1]}/xmltv.php?username=${it.groupValues[2]}&password=${it.groupValues[3]}") }
        return urls.distinct()
    }

    /** The compressed copy is done: adopt it and delete the large raw file. */
    private fun commitGz(c: Context, u: String, gzTmp: File) {
        val gz = gzFile(c, u)
        if (gzTmp.exists() && gzTmp.length() > 0) { gz.delete(); gzTmp.renameTo(gz) }
        rawFile(c, u).delete(); infoFile(c, u).delete()
    }

    private fun show(
        c: Context, u: String, items: List<Item>, epg: List<String>, order: Map<String, Int>,
        counts: Map<String, Int>, bytes: Map<String, Long>, hidden: Set<String>
    ) {
        langCounts = counts
        langBytes = bytes
        shownHidden = hidden
        primaryItems = items; primaryUrl = u; primaryEpg = epg; primaryOrder = order
        rebuild(c)
    }

    /** Further shown playlists (without the active one), in list order. */
    fun extraUrls(c: Context): List<String> {
        ensure(c)
        return lists.filterIndexed { i, pl -> i != active && mkey(pl.url) in multi }.map { it.url }
    }

    fun isShown(i: Int): Boolean = i == active || (i in lists.indices && mkey(lists[i].url) in multi)

    /** Position of playlist [i] among the shown sources (0 = active, then the others in list order), -1 = not shown. */
    fun shownIndex(i: Int): Int {
        if (i !in lists.indices) return -1
        if (i == active) return 0
        if (!isShown(i)) return -1
        return 1 + lists.indices.count { it != active && it < i && isShown(it) }
    }

    /**
     * Switch playlist (Live TV, without settings): makes [i] the active playlist and immediately shows the cache
     * of the new playlist; then it is refreshed from the server. The old display is discarded, otherwise it would stay visible.
     */
    suspend fun switchTo(c: Context, i: Int) {
        ensure(c)
        if (i !in lists.indices) return
        if (loadLock.isLocked) return   // es läuft gerade ein Laden: nicht dazwischenfunken
        activate(c, i)
        // Mark the load before the list is emptied: otherwise one frame shows "No channels yet" instead of the loading screen.
        // No suspension point between here and load(), so its lock is still free.
        loading = true
        primaryItems = emptyList(); primaryUrl = null
        merged = MultiLogic.Merged(emptyList(), emptySet(), emptyMap()); sourceNames = emptyList()
        setItems(emptyList())
        // IPVIO 1.4 port: read the playlist stored on the device; download only when there is none yet (or it is outdated) –
        // a switch back must not reload the whole list. Refreshing follows the refresh plan at app start or "Refresh".
        load(c, lists[i].url, false, skipNetworkWhenCached = true)
    }

    /**
     * Runs [switchTo] in a scope that outlives the screen that started it. The switch empties the list, the home screen then
     * replaces Live TV / the movie or series page by the loading screen, and a scope remembered there was cancelled with it:
     * the load stopped half way and "No channels yet" stayed until a restart (issues 1 and 16).
     */
    fun switchAsync(c: Context, i: Int) {
        val app = c.applicationContext
        switchScope.launch { switchTo(app, i) }
    }

    private val switchScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Show a playlist additionally (or no longer). Call [applyMulti] afterwards. */
    fun setShown(c: Context, i: Int, on: Boolean) {
        ensure(c)
        if (i !in lists.indices || i == active) return
        val k = mkey(lists[i].url)
        multi = if (on) multi + k else multi - k
        persist(c)
    }

    /** Build and show the list from the active and the loaded further playlists (background thread). */
    private fun rebuild(c: Context) {
        val u = primaryUrl ?: return
        IgnoredGroups.init(c)
        val urls = extraUrls(c)
        extras.keys.retainAll(urls.toSet())
        val ex = urls.mapNotNull { url -> extras[url]?.let { url to it } }
        val names = listOf(nameOf(u)) + ex.map { nameOf(it.first) }
        val m = MultiLogic.merge(listOf(primaryItems) + ex.map { it.second.items }, names)
        val vis = m.visible()
        val epg = (primaryEpg + ex.flatMap { it.second.epg }).distinct()
        twins = if (m.shadow.isEmpty()) emptyMap() else HashMap<String, Item>().also { t -> for (it in m.items) if (it.id in m.shadow) t.putIfAbsent("${it.src}|" + it.mk, it) }
        merged = m
        sourceNames = names
        epgUrls = epg
        catOrder = MultiLogic.mergeOrder(listOf(primaryOrder) + ex.map { it.second.order })
        setItems(vis, shownOf(vis))
        Catchup.startAll(c, listOf(u to primaryItems) + ex.map { it.first to it.second.items })
        // Only refetch the TV guide if addresses or channels have changed
        val es = epg.hashCode().toLong() * 31 + sig(vis.filter { it.kind == Kind.LIVE })
        if (es != epgSig) { val first = epgSig == 0L; epgSig = es; Xmltv.start(c, epg, vis, if (first) 6_000L else 0L) }
    }

    private fun restartCatchup(c: Context) {
        val u = primaryUrl ?: return
        Catchup.startAll(c, listOf(u to primaryItems) + extraUrls(c).mapNotNull { url -> extras[url]?.let { url to it.items } })
    }

    private fun nameOf(u: String): String = lists.firstOrNull { it.url == u }?.name ?: hostOf(u)

    @Volatile private var twins: Map<String, Item> = emptyMap()

    /** Same movie from source [k] that is hidden in "All" (for the source filter), otherwise null. */
    fun twin(i: Item, k: Int): Item? = if (i.kind == Kind.MOVIE) twins["$k|" + i.mk] else null

    /** Does the title belong to source [k]? */
    fun inSource(i: Item, k: Int): Boolean = merged.inSource(i, k)

    /** Titles of one source (0 = active playlist), with parental-control filter. */
    fun bySource(k: Int): List<Item> {
        val m = merged
        return shownOf(m.items.filter { m.inSource(it, k) })
    }

    /** Load further playlists: [network] = from the server (otherwise from the cache, only missing ones from the server). */
    private suspend fun loadExtras(c: Context, network: Boolean) {
        val urls = extraUrls(c)
        extraError = null
        if (urls.isEmpty()) { if (extras.isNotEmpty()) { extras.clear(); rebuild(c) }; return }
        heavy = false
        var changed = false
        for (url in urls) {
            if (!network && extras.containsKey(url)) continue
            if (cancelled()) throw CancellationException("abgebrochen")
            if (Mem.heapTight(0.6)) { extraError = "Zu wenig Speicher für eine weitere Playlist auf diesem Gerät."; break }
            phase = "Weitere Playlist wird geladen: " + nameOf(url)
            val r = try {
                loadExtra(c, url, network)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Server unreachable: take the old state if there is one
                val old = (if (network) runCatching { loadExtra(c, url, false) }.getOrNull() else null) ?: staleExtra(c, url)
                if (old == null) extraError = nameOf(url) + ": " + (if (e is ParseStop) MSG_TOO_BIG else PlaylistLogic.friendlyError(e))
                old
            } catch (e: OutOfMemoryError) {
                extraError = nameOf(url) + ": " + MSG_TOO_BIG
                null
            }
            if (r != null) { extras[url] = r; changed = true }
        }
        if (changed || extras.keys.any { it !in urls }) rebuild(c)
    }

    private suspend fun loadExtra(c: Context, u: String, network: Boolean): Extra? {
        val hidden = LangFilter.hidden
        if (!network) {
            val head = readHeader(c, u)
            // MR TV 2 (2.0.9): a cache from an older parser is parsed again from the saved whole list
            // MR TV 2 (2.0.11): a stale cache is never served as current – without the whole list it is downloaded again
            // (the stale copy is only the fallback when that fails, see [staleExtra])
            if (head != null && !head.stale && (head.hidden == null || head.hidden == hidden)) {
                readCache(c, u, hidden)?.let { if (it.items.isNotEmpty()) return Extra(it.items, it.epg, it.order) }
            }
            val gz = gzFile(c, u)
            if (gz.exists()) {
                val b = build(c, gz, true, Charsets.UTF_8, false, null)
                val p = b.parsed
                if (p.items.isNotEmpty()) {
                    val epg = head?.epg?.takeIf { it.isNotEmpty() } ?: epgFor(u, p.epgUrls)
                    val order = head?.order ?: emptyMap()
                    writeCache(c, u, p.items, epg, order, p.counts, p.bytes, b.hidden)
                    Catchup.saveParsed(c, u, p.catchup)
                    return Extra(p.items, epg, order)
                }
            }
        }
        val (src, cs) = downloadWithRepoint(c, u)
        val gzTmp = tmp(gzFile(c, u))
        val b = build(c, src, false, cs, false, gzTmp)
        val p = b.parsed
        if (p.counts.isEmpty()) throw PlaylistError("Keine Sender in der Playlist gefunden.")
        val urls = epgFor(u, p.epgUrls)
        val order = fetchOrder(u)
        writeCache(c, u, p.items, urls, order, p.counts, p.bytes, b.hidden)
        Catchup.saveParsed(c, u, p.catchup)
        commitGz(c, u, gzTmp)
        return Extra(p.items, urls, order)
    }

    /**
     * Selection "show at the same time" changed: load missing playlists (cache, otherwise server) and merge again.
     * false = currently busy.
     */
    suspend fun applyMulti(c: Context): Boolean {
        ensure(c)
        if (primaryUrl == null) return true
        if (!loadLock.tryLock()) return false
        try {
            job = currentCoroutineContext()[Job]
            loading = true; error = null
            withContext(Dispatchers.IO) { loadExtras(c, network = false) }
            return true
        } finally {
            loading = false; heavy = false; job = null
            loadLock.unlock()
        }
    }

    private enum class Local { OK, NONE, FAILED }

    /**
     * Load without network: from the cache if it matches the current language selection, otherwise from the compressed
     * gespeicherten ganzen Liste neu einlesen ([allowGz]).
     */
    private suspend fun fromLocal(c: Context, u: String, allowGz: Boolean, ask: Boolean, staleOk: Boolean = false): Local {
        val hidden = LangFilter.hidden
        val head = readHeader(c, u)
        if (head != null) {
            // Old version (whole list without language counts) with a very large file and no language selection: do not load everything into memory
            val legacyTooBig = head.hidden == null && hidden.isEmpty() && cacheFile(c, u).length() > budget()
            // MR TV 2 (2.0.9): a cache from an older parser (live channels filed as movies) is parsed again from the whole list
            // MR TV 2 (2.0.11): a stale cache (e.g. a 2.0.9 cache without the adult channels) is never served as OK – without
            // the whole list the caller downloads and parses everything again; [staleOk] = only as fallback after a failed download
            if (!legacyTooBig && (!head.stale || staleOk) && (head.hidden == null || head.hidden == hidden)) {
                val cached = readCache(c, u, hidden)
                if (cached != null && cached.counts.isNotEmpty()) {
                    show(c, u, cached.items, cached.epg, cached.order, cached.counts, cached.bytes, hidden)
                    return Local.OK
                }
            }
        }
        val gz = gzFile(c, u)
        if (!allowGz || !gz.exists()) return Local.NONE
        heavy = true
        if (loadStarted == 0L) loadStarted = System.currentTimeMillis()
        return try {
            val b = build(c, gz, true, Charsets.UTF_8, ask, null)
            val p = b.parsed
            if (p.counts.isEmpty()) return Local.NONE
            val epg = head?.epg?.takeIf { it.isNotEmpty() } ?: epgFor(u, p.epgUrls)
            val order = head?.order ?: emptyMap()
            phase = "Playlist wird gespeichert …"; downloadDone = true
            writeCache(c, u, p.items, epg, order, p.counts, p.bytes, b.hidden)
            Catchup.saveParsed(c, u, p.catchup)
            show(c, u, p.items, epg, order, p.counts, p.bytes, b.hidden)
            Local.OK
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (cancelled()) throw CancellationException("abgebrochen")
            error = if (e is ParseStop) MSG_TOO_BIG else PlaylistLogic.friendlyError(e)
            Local.FAILED
        } catch (e: OutOfMemoryError) {
            error = MSG_TOO_BIG
            Local.FAILED
        }
    }

    /**
     * Loads a playlist. [save] = newly added (only adopted into the list on success, but remembered beforehand),
     * [ask] = may ask for languages on very large lists (not in the background), [resumed] = continued automatically.
     */
    suspend fun load(
        c: Context, url: String, save: Boolean, skipNetworkWhenCached: Boolean = false,
        ask: Boolean = true, resumed: Boolean = false
    ): Boolean {
        if (!loadLock.tryLock()) return rawChannels.isNotEmpty()
        try {
            return loadInner(c, url, save, skipNetworkWhenCached, ask, resumed)
        } finally {
            loading = false   // auch bei Abbruch: sonst bliebe der Ladezustand (und die Bildschirm-Wachhaltung) hängen
            heavy = false
            langAsk = null
            loadStarted = 0L
            askRequested = false
            job = null
            loadLock.unlock()
        }
    }

    private suspend fun loadInner(c: Context, url: String, save: Boolean, skipNetworkWhenCached: Boolean, ask: Boolean, resumed: Boolean): Boolean {
        ensure(c)
        // Category table must be ready before language filtering so adult groups are not dropped as "XX".
        LiveCats.init(c)
        val u = PlaylistLogic.normalizeUrl(url) ?: run { error = "Bitte eine gültige Adresse eingeben (beginnt mit http:// oder https://)."; return false }
        job = currentCoroutineContext()[Job]
        loading = true; error = null; heavy = false
        // 2.0.17: a new sign-in uses the newest verified server address the launch-time file read found (if any)
        if (save) ServerAddress.adoptLatest(c)
        phase = "Gespeicherte Playlist wird gelesen …"; bytesRead = 0L; totalBytes = -1L; downloadDone = false
        var forceAsk = false
        if (save) {
            val prev = pending(c)
            // Last attempt crashed or was too big, now restarted by hand: show the languages again for a large list
            forceAsk = !resumed && prev != null && prev.url == u && (prev.interrupted || prev.msg == MSG_TOO_BIG)
            writePending(c, LoadLogic.started(prev, u, resumed))
        }
        if (askNext && ask) forceAsk = true
        var usedCache = false
        if (rawChannels.isEmpty()) {
            // MR TV 2 (2.0.11): a stale cache (written by an older version) is parsed again from the saved whole list even when a
            // refresh is due – reading the local copy takes seconds, the sequential download (one connection) much longer –
            // and the fresh download then runs with the list already on screen
            val r = withContext(Dispatchers.IO) { fromLocal(c, u, allowGz = skipNetworkWhenCached || cacheStale(c, u), ask = ask) }
            usedCache = r == Local.OK
        }
        // Take further simultaneously shown playlists straight from the cache (fast start)
        if (usedCache) withContext(Dispatchers.IO) { runCatching { loadExtras(c, network = false) }.onFailure { if (it is CancellationException) throw it } }
        if (usedCache && skipNetworkWhenCached) {
            if (save) finishSave(c, u)
            return true
        }
        error = null
        val before = sig(primaryItems)
        heavy = true
        if (loadStarted == 0L) loadStarted = System.currentTimeMillis()
        val ok = withContext(Dispatchers.IO) {
            try {
                val (src, cs) = downloadWithRepoint(c, u)
                val gzTmp = tmp(gzFile(c, u))
                val b = build(c, src, false, cs, ask, gzTmp, forceAsk)
                val parsed = b.parsed
                if (parsed.counts.isEmpty()) throw PlaylistError("Keine Sender in der Playlist gefunden.")
                downloadDone = true
                val urls = epgFor(u, parsed.epgUrls)
                phase = "Kategorien werden sortiert …"
                val order = fetchOrder(u)
                phase = "Playlist wird gespeichert …"
                writeCache(c, u, parsed.items, urls, order, parsed.counts, parsed.bytes, b.hidden)
                Catchup.saveParsed(c, u, parsed.catchup)
                commitGz(c, u, gzTmp)
                val list = parsed.items
                if (sig(list) != before || !usedCache || b.hidden != shownHidden) show(c, u, list, urls, order, parsed.counts, parsed.bytes, b.hidden)
                else { primaryEpg = urls; primaryOrder = order; langCounts = parsed.counts; langBytes = parsed.bytes; restartCatchup(c) }
                // Weitere gezeigte Playlists ebenfalls vom Server erneuern
                loadExtras(c, network = true)
                if (save) finishSave(c, u)
                askNext = false
                true
            } catch (e: CancellationException) {
                if (save) failPending(c, MSG_CANCEL)
                throw e
            } catch (e: Exception) {
                if (cancelled()) { if (save) failPending(c, MSG_CANCEL); throw CancellationException("abgebrochen") }
                val msg = if (e is ParseStop) MSG_TOO_BIG else PlaylistLogic.friendlyError(e)
                if (e is ParseStop) askNext = true
                // MR TV 2 (2.0.11): offline / download failed – an outdated stored copy beats a blank screen
                val stale = !usedCache && rawChannels.isEmpty() && !save && staleFallback(c, u)
                if ((rawChannels.isEmpty() || save) && !stale) error = msg
                if (save) failPending(c, msg)
                usedCache || stale
            } catch (e: OutOfMemoryError) {
                askNext = true
                if (save) failPending(c, MSG_TOO_BIG)
                if (rawChannels.isEmpty() || save) error = MSG_TOO_BIG
                usedCache
            }
        }
        loading = false
        return ok
    }

    /** MR TV 2 (2.0.11): the stored cache was written by an older parser (see [PlaylistCacheIO.VERSION]). */
    private fun cacheStale(c: Context, u: String): Boolean = readHeader(c, u)?.stale == true

    /** MR TV 2 (2.0.11): show the stored (possibly outdated) list after a failed download. true = something is shown. */
    private suspend fun staleFallback(c: Context, u: String): Boolean =
        runCatching { fromLocal(c, u, allowGz = false, ask = false, staleOk = true) == Local.OK }
            .onFailure { if (it is CancellationException) throw it }.getOrDefault(false)
            .also { if (it) error = null }

    /** MR TV 2 (2.0.11): an additional playlist's stored (possibly outdated) copy, when its download failed. */
    private fun staleExtra(c: Context, u: String): Extra? = runCatching {
        val head = readHeader(c, u) ?: return null
        if (head.hidden != null && head.hidden != LangFilter.hidden) return null
        readCache(c, u, LangFilter.hidden)?.takeIf { it.items.isNotEmpty() }?.let { Extra(it.items, it.epg, it.order) }
    }.getOrNull()

    /** Newly added playlist loaded successfully: adopt it into the list and delete the remembered job. */
    private fun finishSave(c: Context, u: String) {
        val idx = lists.indexOfFirst { it.url == u }
        if (idx >= 0) active = idx else { lists.add(PL(hostOf(u), u)); active = lists.size - 1 }
        persist(c)
        clearPending(c)
    }

    /**
     * Language filter changed: re-parse without network (from the stored whole list, otherwise from an old cache).
     * If neither exists, load normally. If the new selection does not fit in memory, the old one stays active.
     * Return value false = currently busy (try again later), otherwise true.
     */
    suspend fun reapplyLanguages(c: Context): Boolean {
        val u = savedUrl(c) ?: return true
        if (!loadLock.tryLock()) return false
        try {
            job = currentCoroutineContext()[Job]
            loading = true; error = null
            phase = "Sprachauswahl wird angewendet …"; bytesRead = 0L; totalBytes = -1L; downloadDone = false
            val prev = shownHidden
            // Little memory free: release the old list first, otherwise old and new list would be in memory at once
            if (Mem.heapTight(0.45)) setItems(emptyList())
            val r = withContext(Dispatchers.IO) { fromLocal(c, u, allowGz = true, ask = false) }
            when (r) {
                // Re-parse further playlists with the new language selection
                Local.OK -> { extras.clear(); withContext(Dispatchers.IO) { runCatching { loadExtras(c, network = false) }.onFailure { if (it is CancellationException) throw it } } }
                Local.NONE -> return loadInner(c, u, false, false, false, false).let { true }
                Local.FAILED -> {
                    // New selection does not fit: restore the old selection (and, if already released, parse again)
                    val msg = error
                    LangFilter.set(c, prev)
                    if (rawChannels.isEmpty()) withContext(Dispatchers.IO) { fromLocal(c, u, allowGz = true, ask = false) }
                    error = msg
                }
            }
            return true
        } finally {
            loading = false
            heavy = false
            loadStarted = 0L
            askRequested = false
            job = null
            loadLock.unlock()
        }
    }

    /**
     * Background refresh while the app is closed: download, parse with the stored language selection and
     * write the cache. It does not ask; if the list is too big without a language selection, the old state stays.
     */
    suspend fun refreshCacheOnly(c: Context, url: String): Boolean {
        ensure(c)
        val u = PlaylistLogic.normalizeUrl(url) ?: return false
        if (!loadLock.tryLock()) return false
        try {
            job = currentCoroutineContext()[Job]
            return withContext(Dispatchers.IO) {
                try {
                    val (src, cs) = downloadWithRepoint(c, u)
                    val gzTmp = tmp(gzFile(c, u))
                    val b = build(c, src, false, cs, false, gzTmp)
                    if (b.parsed.counts.isEmpty()) return@withContext false
                    writeCache(c, u, b.parsed.items, epgFor(u, b.parsed.epgUrls), fetchOrder(u), b.parsed.counts, b.parsed.bytes, b.hidden)
                    Catchup.saveParsed(c, u, b.parsed.catchup)
                    commitGz(c, u, gzTmp)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    dropRaw(c, u)
                    false
                } catch (e: OutOfMemoryError) {
                    dropRaw(c, u)
                    false
                }
            }
        } finally {
            job = null
            loadLock.unlock()
        }
    }

    /** Delete a fully downloaded raw file that is unusable in the background (space); a partial file stays for resuming. */
    private fun dropRaw(c: Context, u: String) {
        if (rawFile(c, u).exists()) { rawFile(c, u).delete(); infoFile(c, u).delete() }
    }

    /** true if the UI is currently showing a playlist (app runs in the same process). */
    val hasData: Boolean get() = rawChannels.isNotEmpty()

    fun clear(c: Context) {
        ensure(c)
        lists.forEach { deleteFiles(c, it.url) }
        extras.clear(); multi = emptySet(); primaryItems = emptyList(); primaryUrl = null
        merged = MultiLogic.Merged(emptyList(), emptySet(), emptyMap()); sourceNames = emptyList()
        lists.clear(); persist(c); setItems(emptyList()); langCounts = emptyMap(); langBytes = emptyMap()
    }
}

/** Counts the bytes read (for the progress bar), reports at most every 128 KB. */
private class CountingStream(inp: InputStream, private val onCount: (Long) -> Unit) : FilterInputStream(inp) {
    private var n = 0L
    private var last = 0L
    override fun read(): Int { val b = super.read(); if (b >= 0) add(1); return b }
    override fun read(b: ByteArray, off: Int, len: Int): Int { val r = super.read(b, off, len); if (r > 0) add(r.toLong()); return r }
    private fun add(k: Long) { n += k; if (n - last >= 131072) { last = n; onCount(n) } }
    override fun close() { onCount(n); super.close() }
}

/** Counts the bytes written (progress when building via the API), reports at most every 256 KB. */
private class CountingOut(out: OutputStream, private val onCount: (Long) -> Unit) : java.io.FilterOutputStream(out) {
    private var n = 0L
    private var last = 0L
    override fun write(b: Int) { out.write(b); add(1) }
    override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); add(len.toLong()) }
    private fun add(k: Long) { n += k; if (n - last >= 262_144) { last = n; onCount(n) } }
    override fun close() { onCount(n); super.close() }
}

/** Also passes everything read on to [copy] (parse and compressed storage in a single pass). */
private class TeeReader(private val inner: Reader, private val copy: Writer) : Reader() {
    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        val n = inner.read(cbuf, off, len)
        if (n > 0) copy.write(cbuf, off, n)
        return n
    }
    override fun close() = inner.close()
}

/** gzip at the fastest level: 230 MB → ~20 MB in just over a second (level 6 would be hardly smaller, but twice as slow). */
private class FastGzip(out: OutputStream) : GZIPOutputStream(BufferedOutputStream(out, 1 shl 16), 1 shl 16) {
    init { def.setLevel(Deflater.BEST_SPEED) }
}
