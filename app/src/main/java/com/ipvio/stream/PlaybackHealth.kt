package com.ipvio.stream

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * MR TV 2 (2.0.18): lightweight in-memory playback health telemetry for Diagnostics and crash reports.
 * Zero heavy allocations: fixed 12-event ring buffer and simple session counters.
 * Strictly strips any URLs, hosts, IPs, or credentials; only channel display names and error codes are kept.
 */
object PlaybackHealth {
    const val MAX_EVENTS = 12

    const val TRIG_STREAM_ENDED = "stream_ended"
    const val TRIG_CONNECTION_LOST = "connection_lost"
    const val TRIG_STALL_TIMEOUT = "stall_timeout"
    const val TRIG_HTTP_401_403 = "http_401_403"
    const val TRIG_BUFFERING = "buffering"

    data class Event(
        val atMs: Long,
        val channel: String,
        val trigger: String,
        val detail: String,
        val bytesArriving: Boolean?
    )

    private val lock = Any()
    private val ring = ArrayDeque<Event>(MAX_EVENTS)

    @Volatile var streamEndedReconnects: Int = 0
        private set
    @Volatile var connectionLostReconnects: Int = 0
        private set
    @Volatile var stallTimeoutReconnects: Int = 0
        private set
    @Volatile var http401403Retries: Int = 0
        private set
    @Volatile var bufferingStalls: Int = 0
        private set

    fun record(
        channelTitle: String,
        trigger: String,
        detail: String = "",
        bytesArriving: Boolean? = null,
        atMs: Long = System.currentTimeMillis()
    ) {
        val cleanChannel = sanitizeChannel(channelTitle)
        val cleanDetail = CrashReporter.scrubReport(detail).trim().take(48)
        synchronized(lock) {
            when (trigger) {
                TRIG_STREAM_ENDED -> streamEndedReconnects++
                TRIG_CONNECTION_LOST -> connectionLostReconnects++
                TRIG_STALL_TIMEOUT -> stallTimeoutReconnects++
                TRIG_HTTP_401_403 -> http401403Retries++
                TRIG_BUFFERING -> bufferingStalls++
            }
            if (ring.size >= MAX_EVENTS) ring.removeFirst()
            ring.addLast(Event(atMs, cleanChannel, trigger, cleanDetail, bytesArriving))
        }
    }

    fun recentEvents(): List<Event> = synchronized(lock) { ring.toList() }

    internal fun sanitizeChannel(raw: String): String {
        val scrubbed = CrashReporter.scrubReport(raw)
        val clean = CategoryLabel.channelDisplayName(scrubbed).trim()
        return clean.ifEmpty { "unknown" }.take(60)
    }

    private fun tierLabel(tier: Int): String = when (tier) {
        0 -> "low"
        1 -> "mid"
        else -> "high"
    }

    private fun bufferModeLabel(mode: Int, learned: Int): String = when (mode) {
        0 -> "auto(level=$learned)"
        1 -> "normal"
        2 -> "large"
        else -> "very_large"
    }

    private fun flowLabel(bytesArriving: Boolean?): String = when (bytesArriving) {
        true -> "bytes_arriving"
        false -> "stalled_0B/s"
        null -> "n/a"
    }

    fun format(memTier: Int, bufferMode: Int, bufferLearned: Int): String {
        val events = recentEvents()
        val sb = StringBuilder(256)
        sb.append("mem=").append(tierLabel(memTier))
            .append(", buf=").append(bufferModeLabel(bufferMode, bufferLearned))
            .append(" | ended=").append(streamEndedReconnects)
            .append(", lost=").append(connectionLostReconnects)
            .append(", stall_wd=").append(stallTimeoutReconnects)
            .append(", http401_403=").append(http401403Retries)
            .append(", buf_stalls=").append(bufferingStalls)
        if (events.isNotEmpty()) {
            val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
            for (e in events) {
                sb.append('\n')
                    .append(fmt.format(Date(e.atMs))).append(" ")
                    .append(e.trigger).append(" [").append(e.channel).append("]")
                if (e.detail.isNotEmpty()) sb.append(" ").append(e.detail)
                sb.append(" (").append(flowLabel(e.bytesArriving)).append(")")
            }
        }
        return CrashReporter.scrubReport(sb.toString())
    }

    fun toJson(memTier: Int, bufferMode: Int, bufferLearned: Int): JSONObject {
        val events = recentEvents()
        val arr = JSONArray()
        for (e in events) {
            arr.put(
                JSONObject()
                    .put("atMs", e.atMs)
                    .put("channel", e.channel)
                    .put("trigger", e.trigger)
                    .put("detail", e.detail)
                    .put("flow", flowLabel(e.bytesArriving))
            )
        }
        return JSONObject()
            .put("memTier", tierLabel(memTier))
            .put("bufferMode", bufferModeLabel(bufferMode, bufferLearned))
            .put("streamEndedReconnects", streamEndedReconnects)
            .put("connectionLostReconnects", connectionLostReconnects)
            .put("stallTimeoutReconnects", stallTimeoutReconnects)
            .put("http401403Retries", http401403Retries)
            .put("bufferingStalls", bufferingStalls)
            .put("events", arr)
    }

    internal fun resetForTest() {
        synchronized(lock) {
            ring.clear()
            streamEndedReconnects = 0
            connectionLostReconnects = 0
            stallTimeoutReconnects = 0
            http401403Retries = 0
            bufferingStalls = 0
        }
    }
}
