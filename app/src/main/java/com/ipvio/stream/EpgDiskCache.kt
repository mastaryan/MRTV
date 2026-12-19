package com.ipvio.stream

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * MR TV 2 (2.0.18): lightweight on-device TV guide cache (inspired by upstream 1.5.4).
 * Persists parsed EPG entries in a compact binary file and only re-downloads when older than 12 hours,
 * when guide URLs/channel IDs change, or on explicit Reload. Stops reading early if device memory is tight.
 */
object EpgDiskCache {
    const val FILE_NAME = "mrtv2_epg_cache.bin"
    const val MAX_AGE_MS = 12L * 3600L * 1000L
    private const val MAGIC = 0x4D524550 // "MREP"
    private const val VERSION = 1
    private const val MAX_DESC_CHARS = 180

    data class Loaded(
        val savedAtMs: Long,
        val fresh: Boolean,
        val progs: HashMap<String, List<EpgEntry>>,
        val truncated: Boolean
    )

    fun urlsHash(urls: List<String>): Int = urls.sorted().joinToString("|").hashCode()

    fun wantedHash(wanted: Set<String>): Int {
        var h = wanted.size
        for (w in wanted) h = h xor w.hashCode()
        return h
    }

    fun isFresh(savedAtMs: Long, nowMs: Long): Boolean =
        savedAtMs > 0L && nowMs >= savedAtMs && (nowMs - savedAtMs) < MAX_AGE_MS

    fun write(
        file: File,
        urlsHash: Int,
        wantedHash: Int,
        savedAtMs: Long,
        progs: Map<String, List<EpgEntry>>
    ): Boolean {
        val tmp = File(file.parentFile, file.name + ".tmp")
        return try {
            DataOutputStream(BufferedOutputStream(tmp.outputStream(), 32 * 1024)).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(VERSION)
                out.writeLong(savedAtMs)
                out.writeInt(urlsHash)
                out.writeInt(wantedHash)
                out.writeInt(progs.size)
                for ((chId, entries) in progs) {
                    out.writeUTF(chId)
                    out.writeInt(entries.size)
                    for (e in entries) {
                        out.writeUTF(e.title.take(160))
                        out.writeUTF(e.desc.take(MAX_DESC_CHARS))
                        out.writeLong(e.start)
                        out.writeLong(e.end)
                    }
                }
            }
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        } catch (_: Throwable) {
            runCatching { tmp.delete() }
            false
        }
    }

    fun read(
        file: File,
        expectedUrlsHash: Int,
        expectedWantedHash: Int,
        nowMs: Long = System.currentTimeMillis(),
        stopWhenTight: () -> Boolean = { false }
    ): Loaded? {
        if (!file.exists() || file.length() < 28L) return null
        return try {
            DataInputStream(BufferedInputStream(file.inputStream(), 32 * 1024)).use { inp ->
                if (inp.readInt() != MAGIC) return null
                if (inp.readInt() != VERSION) return null
                val savedAt = inp.readLong()
                val uHash = inp.readInt()
                val wHash = inp.readInt()
                if (uHash != expectedUrlsHash || wHash != expectedWantedHash) return null
                val count = inp.readInt()
                if (count < 0 || count > 200_000) return null
                val map = HashMap<String, List<EpgEntry>>(minOf(count, 4096))
                var truncated = false
                for (i in 0 until count) {
                    if (i > 0 && i % 200 == 0 && stopWhenTight()) {
                        truncated = true
                        break
                    }
                    val chId = inp.readUTF()
                    val n = inp.readInt()
                    if (n < 0 || n > 10_000) return null
                    val list = ArrayList<EpgEntry>(n)
                    for (j in 0 until n) {
                        val title = inp.readUTF()
                        val desc = inp.readUTF()
                        val start = inp.readLong()
                        val end = inp.readLong()
                        list.add(EpgEntry(title, desc, start, end))
                    }
                    if (list.isNotEmpty()) map[chId] = list
                }
                Loaded(savedAt, isFresh(savedAt, nowMs), map, truncated)
            }
        } catch (_: Throwable) {
            null
        }
    }
}
