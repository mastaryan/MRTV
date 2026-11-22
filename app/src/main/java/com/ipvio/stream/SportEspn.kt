package com.ipvio.stream

import android.os.Process
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.util.Locale

/** Thrown when a video starts mid-download so the ESPN read can be retried once the stream is quiet. */
internal class PlaybackAbortException : IOException("sports fetch paused for playback")

/**
 * Gentle ESPN downloads for Fire TV: small reads, low thread priority, pause while a video is playing,
 * and a streaming JSON reader that never loads a whole 12–28 MB leader list into a String or JSONObject.
 */
internal object SportHttp {
    const val CHUNK = 16 * 1024
    const val CACHE_LEADERS_MS = 30 * 60 * 1000L

    fun streamPlaying(): Boolean = AppNav.streamPlaying

    /** Wait until the player is not actually playing, so a heavy ESPN read does not stall the stream. */
    fun awaitPlayback() {
        while (streamPlaying()) {
            try { Thread.sleep(250) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); return }
        }
    }

    fun <T> background(block: () -> T): T {
        val tid = Process.myTid()
        val old = try { Process.getThreadPriority(tid) } catch (_: Throwable) { Process.THREAD_PRIORITY_DEFAULT }
        return try {
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) } catch (_: Throwable) { }
            block()
        } finally {
            try { Process.setThreadPriority(old) } catch (_: Throwable) { }
        }
    }

    fun throttled(input: InputStream, pause: () -> Boolean = { streamPlaying() }): InputStream =
        ThrottledInputStream(input, pause)

    fun jsonReader(input: InputStream): JsonReader =
        JsonReader(InputStreamReader(throttled(input), StandardCharsets.UTF_8)).also { it.isLenient = true }

    fun jsonReader(json: String): JsonReader = JsonReader(StringReader(json)).also { it.isLenient = true }

    /** Read the current JSON value as org.json types, for one event or a small document only. */
    fun readValue(r: JsonReader): Any? = when (r.peek()) {
        JsonToken.NULL -> { r.nextNull(); JSONObject.NULL }
        JsonToken.BOOLEAN -> r.nextBoolean()
        JsonToken.STRING -> r.nextString()
        JsonToken.NUMBER -> {
            val d = r.nextDouble()
            if (d.isFinite() && d == Math.floor(d) && d in Long.MIN_VALUE.toDouble()..Long.MAX_VALUE.toDouble()) d.toLong() else d
        }
        JsonToken.BEGIN_OBJECT -> {
            val o = JSONObject()
            r.beginObject()
            while (r.hasNext()) {
                val n = r.nextName()
                val v = readValue(r)
                if (v == null || v === JSONObject.NULL) o.put(n, JSONObject.NULL) else o.put(n, v)
            }
            r.endObject()
            o
        }
        JsonToken.BEGIN_ARRAY -> {
            val a = JSONArray()
            r.beginArray()
            while (r.hasNext()) a.put(if (r.peek() == JsonToken.NULL) { r.nextNull(); JSONObject.NULL } else readValue(r))
            r.endArray()
            a
        }
        else -> { r.skipValue(); JSONObject.NULL }
    }
}

internal class ThrottledInputStream(
    input: InputStream,
    private val pause: () -> Boolean = { AppNav.streamPlaying },
    private val chunk: Int = SportHttp.CHUNK,
    private val sleepMs: Long = 2
) : FilterInputStream(input) {
    override fun read(): Int {
        val b = ByteArray(1)
        val n = read(b, 0, 1)
        return if (n < 0) -1 else (b[0].toInt() and 0xFF)
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pause()) throw PlaybackAbortException()
        val n = super.read(b, off, minOf(len, chunk))
        if (n > 0 && sleepMs > 0) {
            try { Thread.sleep(sleepMs) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
        return n
    }

    override fun skip(n: Long): Long {
        if (pause()) throw PlaybackAbortException()
        return super.skip(n)
    }
}

/** Stream-parse ESPN league "statistics" and keep only the fields the League Center shows. */
internal object SportLeadersParse {
    fun parse(json: String): List<SportLeaders.Category> = SportHttp.jsonReader(json).use { parse(it) }

    fun parse(r: JsonReader): List<SportLeaders.Category> {
        val cats = ArrayList<SportLeaders.Category>()
        if (r.peek() == JsonToken.NULL) { r.nextNull(); return cats }
        r.beginObject()
        while (r.hasNext()) {
            if (r.nextName() == "stats") {
                r.beginArray()
                while (r.hasNext()) parseCategory(r)?.let { cats.add(it) }
                r.endArray()
            } else r.skipValue()
        }
        r.endObject()
        return cats
    }

    private fun parseCategory(r: JsonReader): SportLeaders.Category? {
        var name = ""
        var title = ""
        val leaders = ArrayList<SportLeaders.Leader>()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "name" -> name = nextStr(r)
                "displayName" -> title = nextStr(r)
                "leaders" -> {
                    r.beginArray()
                    while (r.hasNext()) {
                        val row = parseLeader(r)
                        if (row != null && leaders.size < 25) leaders.add(row)
                    }
                    r.endArray()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return if (leaders.isEmpty()) null else SportLeaders.Category(name, title, leaders)
    }

    private fun parseLeader(r: JsonReader): SportLeaders.Leader? {
        var displayValue = ""
        var value = ""
        var athName = ""
        var athId = ""
        var team = ""
        var teamLogo: String? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "displayValue" -> displayValue = nextStr(r)
                "value" -> value = nextNumOrStr(r)
                "athlete" -> if (r.peek() == JsonToken.NULL) r.nextNull() else {
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "displayName" -> athName = nextStr(r)
                            "id" -> athId = nextStr(r)
                            "team" -> if (r.peek() == JsonToken.NULL) r.nextNull() else {
                                r.beginObject()
                                while (r.hasNext()) {
                                    when (r.nextName()) {
                                        "displayName" -> team = nextStr(r)
                                        "logo" -> teamLogo = nextStr(r).ifBlank { teamLogo }
                                        "logos" -> if (teamLogo.isNullOrBlank()) teamLogo = firstHref(r) else r.skipValue()
                                        else -> r.skipValue()
                                    }
                                }
                                r.endObject()
                            }
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (athName.isBlank()) return null
        return SportLeaders.Leader(athName, athId, team, teamLogo, value, displayValue)
    }

    private fun nextStr(r: JsonReader): String = when (r.peek()) {
        JsonToken.NULL -> { r.nextNull(); "" }
        JsonToken.STRING -> r.nextString()
        JsonToken.NUMBER -> r.nextDouble().let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() }
        JsonToken.BOOLEAN -> r.nextBoolean().toString()
        else -> { r.skipValue(); "" }
    }

    private fun nextNumOrStr(r: JsonReader): String = when (r.peek()) {
        JsonToken.NULL -> { r.nextNull(); "" }
        JsonToken.NUMBER -> {
            val v = r.nextDouble()
            if (v.isNaN()) "" else if (v == Math.floor(v)) v.toLong().toString() else String.format(Locale.US, "%.1f", v)
        }
        JsonToken.STRING -> r.nextString()
        else -> { r.skipValue(); "" }
    }

    private fun firstHref(r: JsonReader): String? {
        if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); return null }
        var href: String? = null
        r.beginArray()
        while (r.hasNext()) {
            if (href != null) { r.skipValue(); continue }
            if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() == "href" && href == null) href = nextStr(r).ifBlank { null } else r.skipValue()
            }
            r.endObject()
        }
        r.endArray()
        return href
    }
}
