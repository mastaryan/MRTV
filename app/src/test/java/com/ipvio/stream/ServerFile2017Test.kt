package com.ipvio.stream

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

/**
 * 2.0.17: signed remote server-address file (mrtv2-server.json). Keys here are made for the test; the real private key
 * never appears in the repository. Addresses used are local test addresses only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ServerFile2017Test {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var kp: KeyPair
    private val built = "http://192.0.2.1:8000"   // test-only built-in address

    private fun kpGen() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun sign(addr: String, issued: Long, signer: KeyPair = kp, v: Int = 1, tamper: (String, String) -> Pair<String, String> = { x, k -> x to k }): String {
        val key = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val x0 = ServerObf.encode(addr, key); val k0 = ServerObf.hex(key)
        val s = Signature.getInstance("SHA256withECDSA").apply { initSign(signer.private); update(ServerFile.payload(v, issued, x0, k0)) }
        val (x, k) = tamper(x0, k0)
        return """{"v":$v,"issued":$issued,"x":"$x","k":"$k","sig":"${Base64.getEncoder().encodeToString(s.sign())}"}"""
    }

    @Before fun setUp() {
        kp = kpGen()
        ServerAddress.key = kp.public
        ServerAddress.builtInOverride = built
        ServerAddress.fetcher = null
        ServerAddress.remoteUrl = ServerAddress.REMOTE_URL
        ctx.getSharedPreferences("mrtv_server", Context.MODE_PRIVATE).edit().clear().commit()
        ServerAddress.init(ctx)
    }

    @After fun tearDown() {
        ServerAddress.key = null; ServerAddress.builtInOverride = null; ServerAddress.fetcher = null
        ServerAddress.remoteUrl = ServerAddress.REMOTE_URL
    }

    // ---- file format -------------------------------------------------------------------------------------------------
    @Test fun validSignedFileIsAccepted() {
        val s = ServerFile.verify(sign("http://203.0.113.5:8080/", 1000), kp.public)
        assertNotNull(s)
        assertTrue(s!!.base == "http://203.0.113.5:8080")
        assertEquals(1000L, s.issued)
    }

    @Test fun addressIsScrambledNotPlain() {
        val j = sign("http://203.0.113.5:8080", 1000)
        assertFalse(j.contains("203.0.113.5"))
        assertTrue(j.contains("\"x\":") && j.contains("\"k\":") && j.contains("\"sig\":"))
    }

    @Test fun wrongSignatureIsRejected() {
        val other = kpGen()
        assertNull(ServerFile.verify(sign("http://203.0.113.5:8080", 1000, signer = other), kp.public))
    }

    @Test fun tamperedPayloadIsRejected() {
        val j = sign("http://203.0.113.5:8080", 1000)
        // change the address (a different valid, correctly scrambled one) under the same signature
        val key = ByteArray(32) { 7 }
        val evil = ServerObf.encode("http://198.51.100.9:80", key)
        val x = Regex("\"x\":\"([0-9a-f]+)\"").find(j)!!.groupValues[1]
        val k = Regex("\"k\":\"([0-9a-f]+)\"").find(j)!!.groupValues[1]
        assertNull(ServerFile.verify(j.replace(x, evil).replace(k, ServerObf.hex(key)), kp.public))
        assertNull(ServerFile.verify(j.replace("\"issued\":1000", "\"issued\":2000"), kp.public))
        assertNull(ServerFile.verify(j.replace("\"v\":1", "\"v\":2"), kp.public))
        assertNull(ServerFile.verify(sign("http://203.0.113.5:8080", 1000, tamper = { a, b -> a to b.replaceFirst(b[0], if (b[0] == 'a') 'b' else 'a') }), kp.public))
    }

    @Test fun garbageIsIgnored() {
        for (g in listOf("", "   ", "not json", "{}", "[]", "null", "<html>502 Bad Gateway</html>", "{\"server\":\"http://203.0.113.5\"}",
            "{\"v\":1,\"issued\":5,\"x\":\"zz\",\"k\":\"zz\",\"sig\":\"!!!\"}", "{\"v\":1}", "x".repeat(20_000)))
            assertNull(g.take(30), ServerFile.verify(g, kp.public))
        assertNull(ServerFile.verify(null, kp.public))
    }

    @Test fun invalidAddressesAreIgnoredEvenWhenSigned() {
        for (a in listOf("ftp://203.0.113.5", "javascript:alert(1)", "http://", "https:///path", "203.0.113.5:8080", "http://user:pw@203.0.113.5",
            "http://203.0.113.5 8080", "file:///etc/passwd", "http://203.0.113.5?x=1", "", "  "))
            assertNull(a, ServerFile.verify(sign(a, 1000), kp.public))
        assertEquals("https://example.test", ServerFile.validUrl(" https://example.test/ "))
        assertEquals("http://203.0.113.5:8080/panel", ServerFile.validUrl("http://203.0.113.5:8080/panel/"))
    }

    // ---- fetch, cache, fallback ----------------------------------------------------------------------------------------
    @Test fun missingFileKeepsTheBuiltInAddress() {
        ServerAddress.fetcher = { null }
        assertNull(ServerAddress.fetch(ctx))
        assertFalse(ServerAddress.adoptLatest(ctx))
        assertEquals(built, ServerAddress.current())
    }

    @Test fun cachedAddressIsUsedWhenTheSiteIsDown() {
        ServerAddress.fetcher = { sign("http://203.0.113.5:8080", 1000) }
        assertNotNull(ServerAddress.fetch(ctx))
        // a fetched value is picked up at the next launch (or sign-in), not in the middle of a session
        assertEquals(built, ServerAddress.current())
        // next launch, website down
        ServerAddress.fetcher = { null }
        ServerAddress.init(ctx)
        assertEquals("http://203.0.113.5:8080", ServerAddress.current())
        assertNull(ServerAddress.fetch(ctx))
        assertEquals("http://203.0.113.5:8080", ServerAddress.current())
    }

    @Test fun badCacheFallsBackToBuiltIn() {
        ctx.getSharedPreferences("mrtv_server", Context.MODE_PRIVATE).edit().putString("file", sign("http://203.0.113.5:8080", 5, signer = kpGen())).commit()
        ServerAddress.init(ctx)
        assertEquals(built, ServerAddress.current())
    }

    @Test fun olderFileThanTheCachedOneIsRejected() {
        ServerAddress.fetcher = { sign("http://203.0.113.5:8080", 2000) }
        assertNotNull(ServerAddress.fetch(ctx))
        ServerAddress.fetcher = { sign("http://198.51.100.9:80", 1500) }
        assertNull(ServerAddress.fetch(ctx))
        ServerAddress.adoptLatest(ctx)
        assertEquals("http://203.0.113.5:8080", ServerAddress.current())
        ServerAddress.fetcher = { sign("http://198.51.100.9:80", 2500) }
        assertNotNull(ServerAddress.fetch(ctx))
        ServerAddress.adoptLatest(ctx)
        assertEquals("http://198.51.100.9:80", ServerAddress.current())
    }

    @Test fun fileNamingTheBuiltInAddressChangesNothing() {
        ServerAddress.fetcher = { sign("$built/", 1000) }
        ServerAddress.fetch(ctx)
        assertFalse(ServerAddress.adoptLatest(ctx))
        assertFalse(ServerAddress.repointed)
    }

    // ---- the address saved with a login follows the new one ---------------------------------------------------------------
    @Test fun savedAddressesFollowTheNewServer() {
        val login = "$built/get.php?username=u&password=p&type=m3u_plus&output=ts"
        assertEquals(login, ServerAddress.rebase(login))
        ServerAddress.fetcher = { sign("http://203.0.113.5:8080", 1000) }
        ServerAddress.fetch(ctx); ServerAddress.adoptLatest(ctx)
        assertEquals("http://203.0.113.5:8080/get.php?username=u&password=p&type=m3u_plus&output=ts", ServerAddress.rebase(login))
        assertEquals("http://203.0.113.5:8080/live/u/p/12.ts", ServerAddress.rebase("$built/live/u/p/12.ts"))
        assertEquals("http://203.0.113.5:8080", ServerAddress.rebase(built))
        // other hosts, look-alikes and the new address itself stay as they are
        assertEquals("http://198.51.100.9/live/u/p/1.ts", ServerAddress.rebase("http://198.51.100.9/live/u/p/1.ts"))
        assertEquals("$built.evil.test/x", ServerAddress.rebase("$built.evil.test/x"))
        assertEquals("http://203.0.113.5:8080/live/u/p/1.ts", ServerAddress.rebase("http://203.0.113.5:8080/live/u/p/1.ts"))
        // a second move: entries saved under the first new address follow too, and so does the built-in one
        ServerAddress.fetcher = { sign("http://198.51.100.9:80", 2000) }
        ServerAddress.fetch(ctx); ServerAddress.adoptLatest(ctx)
        assertEquals("http://198.51.100.9:80/live/u/p/1.ts", ServerAddress.rebase("http://203.0.113.5:8080/live/u/p/1.ts"))
        assertEquals("http://198.51.100.9:80/live/u/p/1.ts", ServerAddress.rebase("$built/live/u/p/1.ts"))
        // back to the built-in address
        ServerAddress.fetcher = { sign(built, 3000) }
        ServerAddress.fetch(ctx); ServerAddress.adoptLatest(ctx)
        assertEquals("$built/live/u/p/1.ts", ServerAddress.rebase("http://198.51.100.9:80/live/u/p/1.ts"))
    }

    @Test fun builtInCheckRecognizesTheServerInUse() {
        assertTrue(Rebrand.isBuiltInServer("$built/get.php?username=u&password=p"))
        ServerAddress.fetcher = { sign("http://203.0.113.5:8080", 1000) }
        ServerAddress.fetch(ctx); ServerAddress.adoptLatest(ctx)
        assertTrue(Rebrand.isBuiltInServer("http://203.0.113.5:8080/get.php?username=u&password=p"))
        assertTrue(Rebrand.isBuiltInServer("$built/get.php?username=u&password=p"))
        assertFalse(Rebrand.isBuiltInServer("http://198.51.100.9/get.php?username=u&password=p"))
    }

    @Test fun reportsNeverCarryAnAddress() {
        ServerAddress.fetcher = { sign("http://203.0.113.5:8080", 1000) }
        ServerAddress.fetch(ctx); ServerAddress.adoptLatest(ctx)
        val t = ServerAddress.scrub("failed http://203.0.113.5:8080/live/1.ts and $built/x")
        assertFalse(t.contains("203.0.113.5")); assertFalse(t.contains("192.0.2.1"))
    }

    // ---- real HTTP: the acceptance checks ---------------------------------------------------------------------------------
    private fun server(body: AtomicReference<String?>, delayMs: Long = 0): HttpServer {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/mrtv2-server.json") { ex ->
            if (delayMs > 0) Thread.sleep(delayMs)
            val b = body.get()
            if (b == null) { ex.sendResponseHeaders(404, -1) } else {
                val d = b.toByteArray(); ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, d.size.toLong()); ex.responseBody.write(d)
            }
            ex.close()
        }
        s.start()
        return s
    }

    @Test fun acceptanceChecksAgainstALocalWebsite() {
        val body = AtomicReference<String?>(sign(built, 1000))
        val srv = server(body)
        try {
            ServerAddress.remoteUrl = "http://127.0.0.1:${srv.address.port}/mrtv2-server.json"
            // 1. file with the current address: behaves as today
            assertNotNull(ServerAddress.fetch(ctx)); ServerAddress.adoptLatest(ctx)
            assertEquals(built, ServerAddress.current())
            // 2. a different valid address: used after relaunch (or the next sign-in)
            body.set(sign("http://203.0.113.5:8080", 2000))
            assertNotNull(ServerAddress.fetch(ctx))
            ServerAddress.init(ctx)
            assertEquals("http://203.0.113.5:8080", ServerAddress.current())
            // 3. file deleted / blocked: the cached verified address still holds; with an empty cache the built-in one is used
            body.set(null)
            assertNull(ServerAddress.fetch(ctx))
            ServerAddress.init(ctx)
            assertEquals("http://203.0.113.5:8080", ServerAddress.current())
            ctx.getSharedPreferences("mrtv_server", Context.MODE_PRIVATE).edit().clear().commit()
            ServerAddress.init(ctx)
            assertEquals(built, ServerAddress.current())
            // 4. garbage in the file: ignored
            body.set("<<<garbage>>>")
            assertNull(ServerAddress.fetch(ctx))
            body.set(sign("http://203.0.113.5:8080", 3000, signer = kpGen()))   // properly formed but not signed by our key
            assertNull(ServerAddress.fetch(ctx))
            ServerAddress.init(ctx)
            assertEquals(built, ServerAddress.current())
        } finally { srv.stop(0) }
    }

    @Test fun slowWebsiteNeverHoldsUpTheApp() {
        val srv = server(AtomicReference(sign("http://203.0.113.5:8080", 1000)), delayMs = 9_000)
        try {
            ServerAddress.remoteUrl = "http://127.0.0.1:${srv.address.port}/mrtv2-server.json"
            val t0 = System.currentTimeMillis()
            assertNull(ServerAddress.fetch(ctx))
            val took = System.currentTimeMillis() - t0
            assertTrue("took $took ms", took < 8_000)
            assertEquals(built, ServerAddress.current())
            // launch-time fetch is off the calling thread
            val t1 = System.currentTimeMillis()
            ServerAddress.fetchAsync(ctx)
            assertTrue(System.currentTimeMillis() - t1 < 500)
        } finally { srv.stop(0) }
    }

    // ---- sign-in: connection error -> read the file again -> retry with the fresh address -----------------------------------
    private fun fakeXtream(hits: java.util.concurrent.atomic.AtomicInteger): HttpServer {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex ->
            hits.incrementAndGet()
            val q = ex.requestURI.query.orEmpty()
            val out = when {
                q.contains("action=get_live_categories") -> """[{"category_id":"1","category_name":"News"}]"""
                q.contains("action=get_live_streams") -> """[{"stream_id":"7","name":"Test One","category_id":"1","epg_channel_id":"t1"}]"""
                q.contains("action=") -> "[]"
                else -> """{"user_info":{"auth":1,"status":"Active"}}"""
            }.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.write(out); ex.close()
        }
        s.start()
        return s
    }

    @Test fun loginRetriesWithTheFreshAddressBeforeShowingAnError() {
        val hits = java.util.concurrent.atomic.AtomicInteger()
        val srv = fakeXtream(hits)
        val fetches = java.util.concurrent.atomic.AtomicInteger()
        try {
            val good = "http://127.0.0.1:${srv.address.port}"
            // the built-in address is dead (connection refused); the website file now names the working one
            val dead = java.net.ServerSocket(0).use { it.localPort }
            ServerAddress.builtInOverride = "http://127.0.0.1:$dead"
            ServerAddress.init(ctx)
            ServerAddress.fetcher = { fetches.incrementAndGet(); sign(good, 5000) }
            val url = PlaylistStore.xtreamUrl("http://127.0.0.1:$dead", "demo", "demo")!!
            val ok = runBlocking { PlaylistStore.load(ctx, url, true) }
            assertNull(PlaylistStore.error)
            assertTrue(ok)
            assertEquals(good, ServerAddress.current())
            assertTrue("file read again", fetches.get() >= 1)
            assertTrue(hits.get() > 0)
            assertTrue(PlaylistStore.channels.any { it.url.startsWith("$good/live/demo/demo/") })
            // the saved login keeps its stable address; streams follow the address in use
            assertTrue(PlaylistStore.savedUrl(ctx)!!.startsWith("http://127.0.0.1:$dead/"))
        } finally { srv.stop(0); PlaylistStore.clear(ctx) }
    }

    @Test fun loginStillFailsCleanlyWhenTheFileHasNothingNew() {
        val dead = java.net.ServerSocket(0).use { it.localPort }
        ServerAddress.builtInOverride = "http://127.0.0.1:$dead"
        ServerAddress.init(ctx)
        val fetches = java.util.concurrent.atomic.AtomicInteger()
        ServerAddress.fetcher = { fetches.incrementAndGet(); null }
        val url = PlaylistStore.xtreamUrl("http://127.0.0.1:$dead", "demo", "demo")!!
        val ok = runBlocking { PlaylistStore.load(ctx, url, true) }
        assertFalse(ok)
        assertNotNull(PlaylistStore.error)
        assertEquals(1, fetches.get())          // read once, not in a loop
        assertEquals("http://127.0.0.1:$dead", ServerAddress.current())
        PlaylistStore.clear(ctx)
    }

    @Test fun onlyConnectionErrorsTriggerTheRetry() {
        assertTrue(ServerAddress.isConnectionFailure(java.net.ConnectException()))
        assertTrue(ServerAddress.isConnectionFailure(java.net.UnknownHostException()))
        assertTrue(ServerAddress.isConnectionFailure(java.net.SocketTimeoutException()))
        assertTrue(ServerAddress.isConnectionFailure(PlaylistError(AuthLogic.MSG)))
        assertFalse(ServerAddress.isConnectionFailure(PlaylistError("Zugang abgelehnt. Benutzername, Passwort oder Abo prüfen.")))
        assertFalse(ServerAddress.isConnectionFailure(java.io.IOException("No space left on device")))
        assertFalse(ServerAddress.isConnectionFailure(kotlinx.coroutines.CancellationException("x")))
    }

    // ---- the signing tool and the delivered day-one file -----------------------------------------------------------------------
    @Test fun toolOutputVerifiesInTheApp() {
        val tool = File("/workspace/mrtv-keys/make_server_file.py")
        assumeTrue(tool.exists())
        val dir = java.nio.file.Files.createTempDirectory("sf").toFile()
        val pem = File(dir, "k.pem")
        assumeTrue(ProcessBuilder("openssl", "genpkey", "-algorithm", "EC", "-pkeyopt", "ec_paramgen_curve:P-256", "-out", pem.path).start().waitFor() == 0)
        val der = ProcessBuilder("openssl", "pkey", "-in", pem.path, "-pubout", "-outform", "DER").start().inputStream.readBytes()
        val pub = java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(der))
        val pb = ProcessBuilder("python3", tool.path, "-", dir.path).redirectErrorStream(true)
        pb.environment()["MRTV_SIGNING_KEY"] = pem.path
        val p = pb.start()
        p.outputStream.use { it.write("http://203.0.113.5:8080/".toByteArray()) }
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        assertEquals(0, p.waitFor())
        assertFalse(out.contains("203.0.113.5"))
        val s = ServerFile.verify(File(dir, "mrtv2-server.json").readText(), pub)
        assertNotNull(s)
        assertEquals("http://203.0.113.5:8080", s!!.base)
        // an invalid address writes nothing
        val bad = ProcessBuilder("python3", tool.path, "ftp://x", File(dir, "o2").path).redirectErrorStream(true).also { it.environment()["MRTV_SIGNING_KEY"] = pem.path }.start()
        bad.inputStream.readBytes()
        assertNotEquals(0, bad.waitFor())
        assertFalse(File(dir, "o2/mrtv2-server.json").exists())
    }

    @Test fun deliveredDayOneFileVerifiesAgainstTheEmbeddedKeyAndNamesTheBuiltInAddress() {
        val f = File("/workspace/deliverables/mrtv2-server.json")
        assumeTrue(f.exists())
        ServerAddress.key = null; ServerAddress.builtInOverride = null
        val s = ServerFile.verify(f.readText(), ServerFile.publicKey())
        assertNotNull(s)
        assumeTrue(BuildConfig.SERVER_X.isNotEmpty())
        // compared without ever putting an address into a message
        assertTrue(s!!.base == Rebrand.SERVER_URL)
    }
}
