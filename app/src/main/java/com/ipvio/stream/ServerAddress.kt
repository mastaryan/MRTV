package com.ipvio.stream

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.TimeUnit

/**
 * MR TV 2 (2.0.17): signed remote server-address file (https://watchmrtv.com/mrtv2-server.json).
 *
 * Format: {"v":1,"issued":<unix seconds>,"x":"<hex>","k":"<hex>","sig":"<base64>"}
 *  - x/k: the address scrambled with [ServerObf] (the same method as the built-in address, SERVER_X / SERVER_K);
 *  - sig: ECDSA P-256 / SHA-256 (DER, base64) over [ServerFile.payload] by a private key only the owner holds; only the
 *    public key is in the app ([ServerKey]). A file whose signature does not verify is ignored like garbage.
 * The built-in address ([Rebrand.SERVER_URL]) stays the fallback: unreachable, slow, invalid or unsigned files change nothing.
 * The address is never shown or logged anywhere.
 */
object ServerKey {
    /** X.509 SubjectPublicKeyInfo (base64) of the signing key. The private half is never in the repository or the APK. */
    const val PUBLIC_B64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE0qWQkRNMLR7QIlK3yaCGyqzlEcUHCsAZjQDdikYG3XSDc36qRwzsgkzQV7iuHRPJpDNRNWULLbzlEvCpwZiTUQ=="
}

/** Pure parts (no Android state): payload, signature check, address validation. Unit-tested. */
object ServerFile {
    const val VERSION = 1
    const val MAX_BYTES = 8 * 1024

    /** A verified file: when it was issued and the (normalized) server address. */
    class Signed(val issued: Long, val base: String, val raw: String)

    /** The exact bytes that are signed (the tool and the app build it the same way). */
    fun payload(v: Int, issued: Long, x: String, k: String): ByteArray =
        "MRTV2-SERVER\nv=$v\nissued=$issued\nx=$x\nk=$k".toByteArray(Charsets.UTF_8)

    private val HEX = Regex("^[0-9a-fA-F]{2,2048}$")
    private val URL = Regex("""^https?://[^\s/?#:@]+(:\d{1,5})?(/[^\s?#]*)?$""", RegexOption.IGNORE_CASE)

    /** Normalized address (no trailing slash) if it is a well-formed http(s) URL with a host, otherwise null. */
    fun validUrl(s: String?): String? {
        val t = s?.trim()?.trimEnd('/') ?: return null
        if (t.isEmpty() || t.length > 512 || !URL.matches(t)) return null
        return t
    }

    fun publicKey(b64: String = ServerKey.PUBLIC_B64): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64Lite.decode(b64)))

    /** Verifies the file and returns the address, or null for anything that is not a valid, properly signed file. */
    fun verify(json: String?, key: PublicKey): Signed? {
        if (json == null || json.length > MAX_BYTES) return null
        return try {
            val o = JSONObject(json)
            val v = o.optInt("v", -1)
            if (v != VERSION) return null
            val issued = o.optLong("issued", -1L)
            if (issued <= 0L) return null
            val x = o.optString("x"); val k = o.optString("k"); val sig = o.optString("sig")
            if (!HEX.matches(x) || !HEX.matches(k) || sig.isEmpty()) return null
            val s = Signature.getInstance("SHA256withECDSA")
            s.initVerify(key)
            s.update(payload(v, issued, x, k))
            if (!s.verify(Base64Lite.decode(sig))) return null
            val base = validUrl(ServerObf.decode(x, k)) ?: return null
            Signed(issued, base, json)
        } catch (e: Exception) {
            null
        }
    }
}

/** Tiny standard-alphabet base64 decoder (java.util.Base64 needs Android 8, android.util.Base64 is not in plain JVM tests). */
object Base64Lite {
    private const val A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    fun decode(s: String): ByteArray {
        val t = s.trim().trimEnd('=')
        val out = java.io.ByteArrayOutputStream(t.length * 3 / 4)
        var buf = 0; var bits = 0
        for (ch in t) {
            val v = A.indexOf(ch)
            require(v >= 0) { "base64" }
            buf = (buf shl 6) or v; bits += 6
            if (bits >= 8) { bits -= 8; out.write((buf shr bits) and 0xFF) }
        }
        return out.toByteArray()
    }
}

object ServerAddress {
    const val REMOTE_URL = "https://watchmrtv.com/mrtv2-server.json"
    private const val PREFS = "mrtv_server"

    /** Test hooks. */
    @Volatile internal var remoteUrl = REMOTE_URL
    @Volatile internal var key: PublicKey? = null
    @Volatile internal var builtInOverride: String? = null
    @Volatile internal var fetcher: ((String) -> String?)? = null

    private fun publicKey(): PublicKey = key ?: ServerFile.publicKey().also { key = it }
    fun builtIn(): String = builtInOverride ?: Rebrand.SERVER_URL

    /** Address in use now (null = the built-in one). */
    @Volatile private var cur: String? = null
    /** Newest verified file this launch (cached or fetched); [adoptLatest] switches to it. */
    @Volatile private var latest: ServerFile.Signed? = null
    /** Addresses a saved login or history entry may still carry: the built-in one and every verified one used before. */
    @Volatile private var seen: Set<String> = emptySet()

    /** Address for requests right now: the verified remote one, otherwise the built-in one. */
    fun current(): String = cur ?: builtIn()

    /** True while a verified remote address replaces the built-in one. */
    val repointed: Boolean get() = cur != null

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** At app start: the cached, verified address (no network). Anything wrong with the cache = built-in address. */
    @Synchronized fun init(c: Context) {
        cur = null; latest = null; seen = emptySet()
        runCatching {
            val p = prefs(c)
            val s = ServerFile.verify(p.getString("file", null), publicKey())
            if (s != null) {
                latest = s
                cur = s.base.takeIf { !it.equals(builtIn(), true) }
            } else if (p.contains("file")) p.edit().remove("file").apply()
            seen = (p.getString("seen", "").orEmpty().split('\n').filter { it.isNotBlank() } + listOfNotNull(cur)).map { it.lowercase() }.toSet()
        }
    }

    private fun remember(c: Context, base: String) {
        val n = (seen + base.lowercase()).toList().takeLast(8)
        seen = n.toSet()
        runCatching { prefs(c).edit().putString("seen", n.joinToString("\n")).apply() }
    }

    /** Reads the file once (short timeouts, size capped). Never throws. */
    private fun download(): String? = try {
        fetcher?.invoke(remoteUrl) ?: run {
            val client = Net.base.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS)
                .callTimeout(6, TimeUnit.SECONDS).build()
            val req = okhttp3.Request.Builder().url(remoteUrl).header("Cache-Control", "no-cache").build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) null
                else {
                    val src = r.body?.source()
                    if (src == null) null else {
                        src.request(ServerFile.MAX_BYTES + 1L)
                        if (src.buffer.size > ServerFile.MAX_BYTES) null else src.buffer.readUtf8()
                    }
                }
            }
        }
    } catch (e: Exception) { null }

    /**
     * Fetches and verifies the file; a good, not older file is cached on the device and becomes [latest]. Returns it, or null
     * (unreachable, invalid, unsigned or older than the cached one: nothing changes). Blocking, bounded by the short timeouts.
     */
    @Synchronized fun fetch(c: Context): ServerFile.Signed? {
        val s = ServerFile.verify(download(), publicKey()) ?: return null
        val have = latest
        if (have != null && s.issued < have.issued) return null
        latest = s
        runCatching { prefs(c).edit().putString("file", s.raw).apply() }
        return s
    }

    /** At launch, off the main thread; never blocks launch or sign-in. The value is used for the next launch or sign-in. */
    fun fetchAsync(c: Context) {
        Thread { runCatching { fetch(c) } }.apply { isDaemon = true; name = "mrtv-server" }.start()
    }

    /** Switches to the newest verified address (new sign-in, retry). True if the address in use changed. */
    @Synchronized fun adoptLatest(c: Context): Boolean {
        val s = latest ?: return false
        val before = current()
        cur = s.base.takeIf { !it.equals(builtIn(), true) }
        if (cur != null) remember(c, s.base)
        return !current().equals(before, true)
    }

    /** Sign-in failed with a connection error: read the file once more and switch if it names another address. */
    fun refetchAndAdopt(c: Context): Boolean {
        runCatching { fetch(c) }
        return adoptLatest(c)
    }

    /** Is this a failure of reaching the server (worth re-reading the file), as opposed to a rejected login or a full disk? */
    fun isConnectionFailure(e: Throwable): Boolean = when {
        e is PlaylistError -> e.message == AuthLogic.MSG || e.message == PlaylistLogic.httpError(512)
        e is java.util.concurrent.CancellationException -> false
        e is IOException -> !PlaylistLogic.noSpace(e)
        else -> false
    }

    private fun bases(): Collection<String> {
        val c = current()
        return (seen + builtIn().lowercase()).filter { !it.equals(c, true) }
    }

    /** Re-points a stored address (saved login, history entry, stream) at the address in use now. Other addresses are unchanged. */
    fun rebase(url: String): String {
        if (cur == null && seen.isEmpty()) return url
        return rebase(url, current(), bases())
    }

    fun rebase(url: String, current: String, known: Collection<String>): String {
        for (b in known) {
            if (b.isEmpty() || b.equals(current, true)) continue
            if (url.length >= b.length && url.regionMatches(0, b, 0, b.length, true) && (url.length == b.length || url[b.length] in "/?#"))
                return current + url.substring(b.length)
        }
        return url
    }

    fun rebaseReq(r: PlayReq): PlayReq {
        val u = rebase(r.url)
        val alts = r.alts.map { v -> rebase(v.url).let { if (it == v.url) v else v.copy(url = it) } }
        return if (u == r.url && alts == r.alts) r else r.copy(url = u, alts = alts)
    }

    /** Host and port of the address in use (to recognize the MR TV server in a stored address). */
    fun hostPort(base: String): Pair<String, Int>? = runCatching {
        val u = java.net.URI(base)
        u.host?.lowercase()?.let { it to u.port }
    }.getOrNull()

    /** True if [url] points at the built-in address or the one in use now (host and port). */
    fun isServer(url: String): Boolean {
        val t = hostPort(url.trim()) ?: return false
        return listOf(builtIn(), current()).filter { it.isNotEmpty() }.any { hostPort(it) == t }
    }

    /** Removes every MR TV address (built-in, in use, used before) from a text that may be sent out (crash reports). */
    fun scrub(text: String): String {
        var t = text
        for (a in (listOf(builtIn(), current()) + seen).filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }) t = t.replace(a, "<server>", ignoreCase = true)
        return t
    }
}
