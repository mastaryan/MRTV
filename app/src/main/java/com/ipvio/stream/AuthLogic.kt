package com.ipvio.stream

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sign-in / account-check HTTP: a short-lived client so "Checking account" cannot hang.
 * DNS is time-bounded and prefers IPv4; the auth body is capped; a phase watchdog
 * cancels the call if it still has not finished.
 */
object AuthLogic {
    const val CONNECT_SEC = 8L
    const val READ_SEC = 15L
    const val CALL_SEC = 20L
    const val DNS_MS = 5_000L
    const val WATCHDOG_MS = 25_000L
    const val MAX_BODY = 64 * 1024
    /** German source key; English: "Can't reach the server". */
    const val MSG = "Server nicht erreichbar."

    fun client(base: OkHttpClient = Net.base): OkHttpClient =
        base.newBuilder()
            .connectTimeout(CONNECT_SEC, TimeUnit.SECONDS)
            .readTimeout(READ_SEC, TimeUnit.SECONDS)
            .callTimeout(CALL_SEC, TimeUnit.SECONDS)
            .dns(AuthDns)
            .build()

    fun preferIpv4(addrs: List<InetAddress>): List<InetAddress> =
        addrs.sortedBy { if (it is Inet4Address) 0 else 1 }

    fun watchdogExpired(startedAt: Long, now: Long, limitMs: Long = WATCHDOG_MS): Boolean =
        now - startedAt >= limitMs

    fun isTimeout(e: Throwable): Boolean {
        if (e is SocketTimeoutException) return true
        if (e is UnknownHostException && e.message?.contains("timed out") == true) return true
        if (e is java.io.InterruptedIOException && e.message?.contains("timeout", ignoreCase = true) == true) return true
        return false
    }

    fun messageFor(e: Throwable): String = if (isTimeout(e)) MSG else PlaylistLogic.friendlyError(e)

    fun lookup(
        host: String,
        timeoutMs: Long = DNS_MS,
        resolve: (String) -> List<InetAddress> = { Dns.SYSTEM.lookup(it) }
    ): List<InetAddress> {
        val fut = CompletableFuture.supplyAsync { resolve(host) }
        return try {
            preferIpv4(fut.get(timeoutMs, TimeUnit.MILLISECONDS))
        } catch (e: TimeoutException) {
            fut.cancel(true)
            throw UnknownHostException("DNS timed out")
        } catch (e: ExecutionException) {
            val c = e.cause
            if (c is UnknownHostException) throw c
            throw UnknownHostException(c?.message ?: "DNS failed").apply { if (c != null) initCause(c) }
        }
    }

    fun readCapped(body: ResponseBody?, max: Int = MAX_BODY): String {
        if (body == null) return ""
        val src = body.source()
        src.request(max.toLong() + 1)
        if (src.buffer.size > max) throw PlaylistError("Die Schnittstelle des Anbieters antwortet nicht wie erwartet.")
        return src.buffer.readUtf8()
    }

    fun <T> withWatchdog(limitMs: Long = WATCHDOG_MS, cancel: () -> Unit, block: () -> T): T {
        val done = AtomicBoolean(false)
        val expired = AtomicBoolean(false)
        val worker = Thread.currentThread()
        val t = Thread({
            try { Thread.sleep(limitMs) } catch (_: InterruptedException) { return@Thread }
            if (done.get()) return@Thread
            expired.set(true)
            runCatching { cancel() }
            worker.interrupt()
        }, "auth-watch").apply { isDaemon = true; start() }
        try {
            return block()
        } catch (e: Exception) {
            if (expired.get() || isTimeout(e)) {
                if (e is PlaylistError && e.message == MSG) throw e
                throw PlaylistError(MSG)
            }
            throw e
        } finally {
            done.set(true)
            t.interrupt()
            Thread.interrupted()
        }
    }
}

object AuthDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> = AuthLogic.lookup(hostname)
}
