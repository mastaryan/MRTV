package com.ipvio.stream

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean

/** 2.0.15: sign-in uses a short auth client, bounded IPv4-first DNS, a capped body, and a watchdog. */
class AuthTimeout2015Test {
    @Test fun authClientTimeoutsAndIpv4Dns() {
        val c = AuthLogic.client()
        assertEquals(8_000, c.connectTimeoutMillis)
        assertEquals(15_000, c.readTimeoutMillis)
        assertEquals(20_000, c.callTimeoutMillis)
        assertSame(AuthDns, c.dns)
    }

    @Test fun authDnsDoesNotLeakIntoSharedOrPlaylistClients() {
        assertNotSame("IPv4-first DNS must stay on the auth client only", AuthDns, Net.base.dns)
        val playlist = Net.withTimeouts(20, 120)
        assertNotSame(AuthDns, playlist.dns)
        assertSame("newBuilder must not mutate the shared client", Net.base.dns, playlist.dns)
    }

    @Test fun preferIpv4PutsV4First() {
        val v4 = InetAddress.getByName("1.2.3.4")
        val v6 = InetAddress.getByName("2001:db8::1")
        assertTrue(v4 is Inet4Address)
        assertTrue(v6 is Inet6Address)
        val out = AuthLogic.preferIpv4(listOf(v6, v4))
        assertEquals(v4, out.first())
        assertEquals(v6, out.last())
    }

    @Test fun dnsTimeoutThrowsWithoutWaitingForSlowResolver() {
        val start = System.nanoTime()
        try {
            AuthLogic.lookup("example.invalid", timeoutMs = 80) {
                Thread.sleep(5_000)
                emptyList()
            }
            fail("expected UnknownHostException")
        } catch (e: UnknownHostException) {
            assertTrue(e.message!!.contains("timed out"))
            assertTrue(AuthLogic.isTimeout(e))
            assertEquals(AuthLogic.MSG, AuthLogic.messageFor(e))
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("DNS bound took ${ms}ms", ms < 1_000)
    }

    @Test fun watchdogExpiresAndMapsTimeouts() {
        assertFalse(AuthLogic.watchdogExpired(0, 24_999))
        assertTrue(AuthLogic.watchdogExpired(0, 25_000))
        assertEquals(AuthLogic.MSG, AuthLogic.messageFor(SocketTimeoutException("read")))
        val cancelled = AtomicBoolean(false)
        val start = System.nanoTime()
        try {
            AuthLogic.withWatchdog(60, cancel = { cancelled.set(true) }) {
                Thread.sleep(5_000)
                "ok"
            }
            fail("expected PlaylistError")
        } catch (e: PlaylistError) {
            assertEquals(AuthLogic.MSG, e.message)
        }
        assertTrue(cancelled.get())
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("watchdog took ${ms}ms", ms < 1_000)
    }

    @Test fun watchdogDoesNotOverrideRejectedLogin() {
        try {
            AuthLogic.withWatchdog(2_000, cancel = {}) {
                throw PlaylistError("Zugang abgelehnt. Benutzername, Passwort oder Abo prüfen.")
            }
            fail("expected PlaylistError")
        } catch (e: PlaylistError) {
            assertEquals("Zugang abgelehnt. Benutzername, Passwort oder Abo prüfen.", e.message)
        }
    }

    @Test fun authBodyIsCapped() {
        val small = "ok".toByteArray().toResponseBody("application/json".toMediaType())
        assertEquals("ok", AuthLogic.readCapped(small))
        val big = ByteArray(AuthLogic.MAX_BODY + 8) { 'x'.code.toByte() }.toResponseBody("application/json".toMediaType())
        try {
            AuthLogic.readCapped(big)
            fail("expected PlaylistError")
        } catch (e: PlaylistError) {
            assertEquals("Die Schnittstelle des Anbieters antwortet nicht wie erwartet.", e.message)
        }
    }
}
