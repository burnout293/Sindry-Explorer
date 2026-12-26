package io.github.burnout293.explorer.web

import io.github.burnout293.explorer.files.Bin
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.trouble
import io.github.burnout293.explorer.jobs.Job
import io.github.burnout293.explorer.jobs.Outcome
import io.github.burnout293.explorer.net.DavDrive
import io.github.burnout293.explorer.net.Protocol
import io.github.burnout293.explorer.net.Server
import java.io.File
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request.Builder
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class TestHost(private val all: List<Drive>) : Host {
    @Volatile var slow = 0L
    private val ids = AtomicInteger()
    override var version = 0
    override fun drives() = all
    override fun start(title: String, work: (Job) -> Report): Job = Job(ids.incrementAndGet(), title).also { job ->
        thread {
            Thread.sleep(slow)
            job.outcome = try { Outcome.Done(work(job)) } catch (_: java.util.concurrent.CancellationException) { Outcome.Cancelled } catch (e: Exception) { Outcome.Failed(e.trouble()) }
            version++
        }
    }
    override fun changed(drive: Drive, paths: List<String>) { version++ }
    override fun look(out: JsonObjectBuilder) { out.put("name", "Téléphone d’essai"); out.put("style", "GLASS"); out.put("battery", 82) }
    override fun asset(path: String) = (if (path == "web/archivo.ttf") File("src/main/res/font/archivo.ttf") else File("src/main/assets", path)).takeIf { it.isFile }?.inputStream()
    override fun thumb(drive: Drive, path: String, entry: Entry): ByteArray? = if (path.endsWith(".jpg")) drive.read(path).use { it.readBytes() } else null
    override fun wallpaper(): ByteArray? = if (photo > 0) byteArrayOf(1, 2, 3) else null
    override var wall = "lagon"
    override var photo = 0L
    val kept: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
    override fun known(mark: String) = kept.containsKey(mark)
    override fun keep(mark: String, name: String) { kept[mark] = name }
    override fun forget(mark: String) { kept -= mark }
    val banned: MutableList<Who> = java.util.Collections.synchronizedList(mutableListOf())
    val told: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    val waiting: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    override fun blocked(who: Who) = banned.any { it.from == who.from || (who.mark.isNotEmpty() && it.mark == who.mark) }
    override fun block(who: Who) { banned += who; told += "blocked" }
    override fun paused(who: Who) { told += "paused" }
    override fun came(who: Who) { told += "came ${who.name}" }
    override fun clip(text: String) { told += text }
    override fun pending(drive: Drive, path: String, on: Boolean) { if (on) waiting += path else waiting -= path }
    @Volatile var cert: Cert? = null
    override fun certificate() = cert?.certificate?.encoded
}

/** The server as a browser, a network drive or an intruder meets it. */
class WebTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var root: File
    private lateinit var phone: LocalDrive
    private lateinit var site: Site
    private lateinit var host: TestHost
    private lateinit var server: HttpServer
    private val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
    private var key = ""
    @Volatile private var now = 1_800_000_000_000L

    @Before fun setUp() {
        root = folder.newFolder("phone")
        phone = LocalDrive("phone", "Stockage interne", root, hasBin = true)
        host = TestHost(listOf(phone, LocalDrive("usb", "Clé USB", folder.newFolder("usb"), hasBin = true)))
        site = Site(host, clock = { now })
        server = HttpServer(0) { site.answer(it) }
        server.start()
        folder.root.resolve("dehors.txt").writeText("secret")
    }

    @After fun tearDown() = server.close()

    private class Got(val code: Int, val bytes: ByteArray, val headers: okhttp3.Headers) { val text get() = bytes.decodeToString() }

    private fun ask(method: String, path: String, body: ByteArray? = null, headers: Map<String, String> = mapOf("X-Explorer" to "1")): Got {
        val b = Builder().url("http://127.0.0.1:${server.actual}$path").method(method, if (method in setOf("GET", "HEAD")) null else (body ?: ByteArray(0)).toRequestBody())
        if (key.isNotEmpty()) b.header("Cookie", "explorer=$key; partage=$key")
        headers.forEach { (k, v) -> b.header(k, v) }
        return http.newCall(b.build()).execute().use { Got(it.code, it.body.bytes(), it.headers) }
    }
    private fun post(path: String, json: String) = ask("POST", path, json.encodeToByteArray())
    private fun enter() {
        val got = post("/api/login", """{"code":"${site.code}"}""")
        assertEquals(200, got.code)
        key = got.headers["Set-Cookie"]!!.substringAfter("explorer=").substringBefore(';')
    }

    /** Exactly these bytes, without a client that cleans them. */
    private fun raw(text: String): String = Socket("127.0.0.1", server.actual).use { s ->
        s.soTimeout = 5000
        s.getOutputStream().write(text.encodeToByteArray())
        s.getOutputStream().flush()
        s.shutdownOutput()
        s.getInputStream().readBytes().decodeToString()
    }

    @Test fun nothing_is_seen_without_the_code() {
        root.resolve("a.txt").writeText("moi")
        for (path in listOf("/api/state", "/api/list?d=phone&p=", "/file?d=phone&p=a.txt", "/zip?d=phone&p=a.txt", "/wall", "/api/bin", "/gift/all", "/api/gift")) assertEquals(path, 401, ask("GET", path).code)
        assertEquals(401, ask("PUT", "/upload?d=phone&p=b.txt", byteArrayOf(1)).code)
        assertFalse(root.resolve("b.txt").exists())
        // The pages themselves hold nothing private.
        assertEquals(200, ask("GET", "/").code)
        assertEquals(404, ask("GET", "/dav/").code)
    }

    private fun login(code: String, word: String = "", keep: Boolean = false) = post("/api/login", """{"code":"$code","word":"$word","keep":$keep}""")
    private fun wrong() = generateSequence(0) { it + 1 }.map { "%06d".format(it) }.first { c -> (-1L..1L).none { Totp.code(site.seed, Totp.turn(now) + it) == c } }

    @Test fun five_wrong_codes_wait_and_ten_block_the_device() {
        repeat(4) { assertTrue("Encore ${4 - it} essai" in login(wrong()).also { got -> assertEquals(401, got.code) }.text) }
        val fifth = login(wrong())
        assertEquals(429, fifth.code)
        assertTrue(fifth.text, "\"wait\":300" in fifth.text)
        assertEquals("even the right code waits", 429, login(site.code).code)
        assertTrue("\"wait\":" in ask("GET", "/api/door").text)
        now += 301_000
        repeat(4) { assertEquals(401, login(wrong()).code) }
        assertEquals(listOf("paused"), host.told)
        assertTrue("\"blocked\":true" in login(wrong()).text)
        now += 86_400_000
        assertEquals(403, login(site.code).code)
        assertTrue("\"blocked\":true" in ask("GET", "/api/door").text)
        // The owner forgives.
        host.banned.clear()
        assertEquals(200, login(site.code).code)
    }

    @Test fun the_right_code_forgets_the_mistakes() {
        repeat(3) {
            repeat(4) { assertEquals(401, login(wrong()).code) }
            assertEquals(200, login(site.code).code)
            now += 60_000
        }
        assertTrue(host.banned.isEmpty())
    }

    @Test fun a_blocked_browser_is_known_at_another_address() {
        val gate = Gate { now }
        val mark = "m".repeat(64)
        repeat(4) { gate.attempt("page", Who("10.0.0.1", mark, ""), host) { false } }
        assertTrue(runCatching { gate.attempt("page", Who("10.0.0.2", mark, ""), host) { false } }.isFailure)
        // Another device is not punished.
        assertNull(gate.attempt("page", Who("10.0.0.3", "", ""), host) { true })
        gate.forgive("10.0.0.2", mark)
        assertNull(gate.attempt("page", Who("10.0.0.2", mark, ""), host) { true })
        // Many addresses at once: everyone waits.
        repeat(29) { gate.attempt("page", Who("10.0.1.$it", "", ""), host) { false } }
        assertTrue(runCatching { gate.attempt("page", Who("10.0.1.99", "", ""), host) { false } }.isFailure)
        assertTrue(runCatching { gate.attempt("page", Who("10.0.2.1", "", ""), host) { true } }.isFailure)
    }

    @Test fun mistakes_of_others_do_not_shut_out_who_is_in() {
        enter()
        host.banned += Who("127.0.0.1", "", "")
        assertEquals(200, ask("GET", "/api/state").code)
    }

    @Test fun computers_are_seen_sent_out_and_forgotten_in_time() {
        enter()
        val one = site.seen().single()
        assertEquals("127.0.0.1", one.who.from)
        assertTrue(host.told.single().startsWith("came"))
        site.cut(one.mark)
        assertEquals(401, ask("GET", "/api/state").code)
        now += 30_000
        enter()
        now += 11 * 3_600_000L
        assertEquals(200, ask("GET", "/api/state").code)
        now += 2 * 3_600_000L
        assertEquals(401, ask("GET", "/api/state").code)
        assertTrue(site.seen().isEmpty())
        site.remember = true
        key = login(site.code, keep = true).headers["Set-Cookie"]!!.substringAfter("explorer=").substringBefore(';')
        ask("GET", "/api/state")
        assertTrue(site.seen().single().known)
        site.cut(site.seen().single().mark)
        assertEquals(401, ask("GET", "/api/state").code)
    }

    private fun up(path: String, size: Int, u: String = "") = Regex("\"id\":\"(\\w+)\"").find(post("/api/up", """{"d":"phone","p":"$path","s":$size,"t":1700000000000,"u":"$u"}""").text)!!.groupValues[1]
    private fun print(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun piece(id: String, at: Int, bytes: ByteArray, print: String = print(bytes)) = ask("PUT", "/up/piece?id=$id&at=$at&h=$print", bytes).code

    @Test fun a_big_file_comes_in_checked_pieces() {
        enter()
        val all = ByteArray(9_000_000) { (it * 7 + it / 1000).toByte() }
        val cuts = listOf(0, 4_194_304, 8_388_608, all.size)
        val pieces = cuts.zipWithNext { a, b -> a to all.copyOfRange(a, b) }
        val id = up("gros/film.bin", all.size, "u1")
        assertEquals("asked twice, opened once", id, up("gros/film.bin", all.size, "u1"))
        assertEquals("damaged", 422, piece(id, 0, pieces[0].second.copyOf().also { it[5]++ }, print(pieces[0].second)))
        assertEquals(409, ask("POST", "/up/end?id=$id").code)
        // The second one arrives first, and waits.
        val early = java.util.concurrent.CompletableFuture.supplyAsync { piece(id, pieces[1].first, pieces[1].second) }
        Thread.sleep(200)
        assertFalse(early.isDone)
        assertEquals(200, piece(id, 0, pieces[0].second))
        assertEquals(200, early.get())
        assertEquals("the answer was lost: sent again", 200, piece(id, 0, pieces[0].second))
        assertEquals(200, piece(id, pieces[2].first, pieces[2].second))
        assertFalse(root.resolve("gros/film.bin").exists())
        assertEquals(1, host.waiting.size)
        val end = ask("POST", "/up/end?id=$id")
        assertEquals(end.text, 200, end.code)
        assertEquals("the same end, not another file", end.text, ask("POST", "/up/end?id=$id").text)
        assertArrayEquals(all, root.resolve("gros/film.bin").readBytes())
        assertEquals(1_700_000_000_000, root.resolve("gros/film.bin").lastModified())
        assertEquals(listOf("film.bin"), root.resolve("gros").list()!!.toList())
        assertTrue(host.waiting.isEmpty())
    }

    @Test fun pieces_left_or_refused_leave_nothing() {
        enter()
        val id = up("a.bin", 5_000_000)
        assertEquals(200, piece(id, 0, ByteArray(1000)))
        assertEquals(200, ask("POST", "/up/drop?id=$id").code)
        assertEquals(404, piece(id, 1000, ByteArray(1000)))
        up("b.bin", 5_000_000)
        assertEquals(400, piece(up("c.bin", 5_000_000), 4_999_999, ByteArray(1000)))
        site.shut()
        assertEquals(emptyList<String>(), root.list()!!.toList())
        site.full = true
        site.readOnly = true
        now += 60_000
        enter()
        assertEquals(403, post("/api/up", """{"d":"phone","p":"d.bin","s":5}""").code)
    }

    @Test fun a_small_file_is_checked_and_sent_once() {
        enter()
        val bytes = "bonjour".encodeToByteArray()
        assertEquals(422, ask("PUT", "/upload?d=phone&p=a.txt&h=${print(byteArrayOf(1))}", bytes).code)
        assertEquals(emptyList<String>(), root.list()!!.toList())
        repeat(2) { assertEquals(200, ask("PUT", "/upload?d=phone&p=a.txt&clash=BOTH&u=x1&h=${print(bytes)}", bytes).code) }
        assertEquals(listOf("a.txt"), root.list()!!.toList())
        assertTrue(print(bytes) in post("/api/hash", """{"d":"phone","p":"a.txt"}""").text)
    }

    @Test fun strange_questions_get_an_answer() {
        for (body in listOf("x", "[]", """{"code":{}}""", """{"token":[]}""", "", "[".repeat(4000), """{"code":null}""")) assertTrue(body.take(20), post("/api/login", body).code in 400..429)
        host.banned.clear()
        now += 86_400_000
        enter()
        root.resolve("a.txt").writeText("abc")
        for (range in listOf("bytes=99999999999999999999-", "bytes=-99999999999999999999", "bytes=0-99999999999999999999", "bytes=-")) assertTrue(range, ask("GET", "/file?d=phone&p=a.txt", headers = mapOf("Range" to range)).code in setOf(200, 206, 416))
        for (path in listOf("/api/delete", "/api/transfer", "/api/mkdir", "/api/up", "/api/zip", "/api/bin/erase")) for (body in listOf("[]", """{"d":[],"ps":{}}""", """{"d":"phone","ps":"a.txt"}""", "zz")) assertTrue("$path $body", post(path, body).code in 200..499)
        assertEquals("abc", root.resolve("a.txt").readText())
    }

    @Test fun one_device_cannot_take_every_place() {
        val all = List(40) { Socket("127.0.0.1", server.actual) }
        Thread.sleep(300)
        val left = all.count { s -> s.soTimeout = 50; try { s.getInputStream().read() == -1 } catch (_: java.net.SocketTimeoutException) { false } catch (_: java.io.IOException) { true } }
        all.forEach { it.close() }
        assertEquals(16, left)
        Thread.sleep(200)
        assertEquals(200, ask("GET", "/").code)
    }

    @Test fun a_changed_file_is_not_resumed_nor_overwritten() {
        enter()
        root.resolve("a.txt").writeText("un\n")
        val tag = ask("GET", "/file?d=phone&p=a.txt").headers["ETag"]!!
        assertEquals(206, ask("GET", "/file?d=phone&p=a.txt", headers = mapOf("Range" to "bytes=1-", "If-Range" to tag)).code)
        val v = Regex("\"v\":\"([^\"]+)\"").find(ask("GET", "/text?d=phone&p=a.txt").text)!!.groupValues[1]
        root.resolve("a.txt").writeText("changé\n")
        assertEquals(200, ask("GET", "/file?d=phone&p=a.txt", headers = mapOf("Range" to "bytes=1-", "If-Range" to tag)).code)
        assertEquals(412, ask("PUT", "/text?d=phone&p=a.txt&v=$v", "deux".encodeToByteArray()).code)
        assertEquals("changé\n", root.resolve("a.txt").readText())
        assertEquals(200, ask("PUT", "/text?d=phone&p=a.txt&copy=1", "deux".encodeToByteArray()).code)
        assertEquals("deux", root.resolve("a (2).txt").readText())
        assertEquals(200, ask("PUT", "/text?d=phone&p=a.txt", "trois".encodeToByteArray()).code)
        assertEquals("trois", root.resolve("a.txt").readText())
    }

    @Test fun texts_go_both_ways() {
        enter()
        assertEquals(200, post("/api/clip", """{"text":"du PC"}""").code)
        assertTrue("du PC" in host.told)
        site.offerText("du téléphone")
        assertTrue("\"clip\":$now" in ask("GET", "/api/state").text)
        assertTrue("du téléphone" in ask("GET", "/api/clip").text)
        now += 301_000
        assertTrue("\"clip\":0" in ask("GET", "/api/state").text)
        assertFalse("du téléphone" in ask("GET", "/api/clip").text)
        key = ""
        assertEquals(401, ask("GET", "/api/clip").code)
    }

    @Test fun known_things_do_not_travel_again() {
        val first = ask("GET", "/web/app.js")
        assertEquals(304, ask("GET", "/web/app.js", headers = mapOf("If-None-Match" to first.headers["ETag"]!!)).code)
    }

    @Test fun everything_is_encrypted_with_the_certificate_of_the_phone() {
        val cert = Cert.make(LocalName.NAMES, listOf(java.net.InetAddress.getByName("127.0.0.1")))
        host.cert = Cert.read(cert.certificate.encoded, cert.key.encoded)
        cert.certificate.verify(cert.certificate.publicKey)
        assertEquals(32 * 3 - 1, cert.print.length)
        assertEquals(-1, cert.certificate.basicConstraints)
        val trust = object : javax.net.ssl.X509TrustManager {
            override fun getAcceptedIssuers() = arrayOf(cert.certificate)
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, type: String) = Unit
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, type: String) { if (chain[0] != cert.certificate) throw java.security.cert.CertificateException() }
        }
        val client = http.newBuilder().sslSocketFactory(javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust).followRedirects(false).proxy(java.net.Proxy.NO_PROXY)
            .dns { listOf(java.net.InetAddress.getByName("127.0.0.1")) }.build()
        HttpServer(0, cert.context()) { site.answer(it) }.use { safe ->
            safe.start()
            site.safePort = safe.actual
            fun go(url: String, cookie: String = "", body: String? = null, more: Map<String, String> = emptyMap()) = client.newCall(Builder().url(url).header("X-Explorer", "1").header("Cookie", cookie).apply { more.forEach { (k, v) -> header(k, v) } }.method(if (body == null) "GET" else "POST", body?.toByteArray()?.toRequestBody()).build()).execute().use { Got(it.code, it.body.bytes(), it.headers) }
            for (name in listOf("127.0.0.1", "sindry.local")) assertEquals(name, 200, go("https://$name:${safe.actual}/").code)
            assertEquals(403, go("https://sindry-9.local:${safe.actual}/".replace("sindry-9.local", "127.0.0.1"), more = mapOf("Host" to "autre.local")).code)
            // Without encryption, the page only shows the way.
            val plain = go("http://127.0.0.1:${server.actual}/")
            assertEquals(307, plain.code)
            assertEquals("https://127.0.0.1:${safe.actual}/", plain.headers["Location"])
            assertEquals(403, post("/api/login", """{"code":"${site.code}"}""").code)
            val got = go("https://127.0.0.1:${safe.actual}/api/login", body = """{"code":"${site.code}"}""")
            val cookie = got.headers["Set-Cookie"]!!
            assertTrue(cookie, "Secure" in cookie)
            val own = cookie.substringBefore(';')
            assertEquals(200, go("https://127.0.0.1:${safe.actual}/api/state", own).code)
            assertEquals(307, go("http://127.0.0.1:${server.actual}/api/state", own).code)
            // Another phone sends big files without encryption, and only that.
            site.gifts = emptyList()
            key = post("/api/login", """{"token":"${site.token}"}""").headers["Set-Cookie"]!!.substringAfter("partage=").substringBefore(';')
            val way = Regex("\"id\":\"(\\w+)\"").find(post("/gift/up", """{"p":"gros.bin","s":3}""").text)!!.groupValues[1]
            assertEquals(200, piece(way, 0, byteArrayOf(1, 2, 3)))
            assertEquals(200, ask("POST", "/up/end?id=$way").code)
            assertEquals(403, post("/api/up", """{"d":"phone","p":"x","s":3}""").code)
            assertArrayEquals(cert.certificate.encoded, go("https://127.0.0.1:${safe.actual}/certificat", own).bytes)
            // The network drive: Basic only here, nothing at all without encryption.
            site.dav = true
            site.word = "mot de passe du lecteur"
            val basic = mapOf("Authorization" to okhttp3.Credentials.basic("moi", site.word))
            root.resolve("a.txt").writeText("x")
            assertEquals("x", go("https://127.0.0.1:${safe.actual}/dav/Stockage%20interne/a.txt", more = basic).text)
            assertEquals(307, go("http://127.0.0.1:${server.actual}/dav/Stockage%20interne/a.txt", more = basic).code)
            site.safePort = 0
            assertEquals(401, go("http://127.0.0.1:${server.actual}/dav/Stockage%20interne/a.txt", more = basic).code)
        }
    }

    @Test fun a_copied_signature_opens_nothing() {
        site.dav = true
        site.word = "mot de passe du lecteur"
        root.resolve("a.txt").writeText("x")
        val path = "/dav/Stockage%20interne/a.txt"
        fun md5(s: String) = java.security.MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        fun sign(nonce: String, nc: String, uri: String = path) = "Digest username=\"moi\", realm=\"Sindry Explorer\", nonce=\"$nonce\", uri=\"$uri\", qop=auth, nc=$nc, cnonce=\"c\", response=\"${md5("${md5("moi:Sindry Explorer:${site.word}")}:$nonce:$nc:c:auth:${md5("GET:$uri")}")}\""
        val ask = ask("GET", path).headers["WWW-Authenticate"]!!
        assertFalse("Basic" in ask)
        val nonce = ask.substringAfter("nonce=\"").substringBefore('"')
        fun go(auth: String) = ask("GET", path, headers = mapOf("Authorization" to auth))
        assertEquals(200, go(sign(nonce, "00000001")).code)
        assertEquals("copied", 401, go(sign(nonce, "00000001")).code)
        assertEquals("in disorder", 200, go(sign(nonce, "00000003")).code)
        assertEquals(200, go(sign(nonce, "00000002")).code)
        assertEquals("for another file", 401, go(sign(nonce, "00000004", "/dav/")).code)
        now += 6 * 60_000
        val late = go(sign(nonce, "00000005"))
        assertTrue("stale=true" in late.headers["WWW-Authenticate"]!!)
        // The drive follows the same rules, by its own count.
        val fresh = late.headers["WWW-Authenticate"]!!.substringAfter("nonce=\"").substringBefore('"')
        fun faux(n: Int) = go(sign(fresh, "%08x".format(n)).replace("response=\"", "response=\"0"))
        repeat(4) { assertEquals(401, faux(it + 1).code) }
        assertEquals(429, faux(5).code)
        assertEquals(429, go(sign(fresh, "00000009")).code)
        assertEquals(200, login(site.code, site.word).code)
    }

    @Test fun a_code_is_good_for_one_use_and_a_short_time() {
        val old = site.code
        now += 30_000
        assertEquals(200, login(old).code)
        assertEquals(401, login(old).code)
        assertEquals(200, login(site.code.chunked(3).joinToString(" ")).code)
        val late = site.code.also { now += 60_000 }
        assertEquals(401, login(late).code)
    }

    @Test fun the_password_is_asked_with_the_code() {
        site.word = "un long mot de passe"
        assertTrue("\"word\":true" in ask("GET", "/api/door").text)
        assertEquals(401, login(site.code).code)
        assertEquals(401, login(site.code, "un long mot").code)
        assertEquals(401, login(wrong(), site.word).code)
        // The mistakes above did not use up the code.
        assertEquals(200, login(site.code, site.word).code)
    }

    @Test fun a_known_computer_comes_back_without_a_code() {
        assertFalse("not offered" , login(site.code, keep = true).headers["Set-Cookie"]!!.contains("Max-Age"))
        assertTrue(host.kept.isEmpty())
        now += 30_000
        site.remember = true
        val got = login(site.code, keep = true)
        val cookie = got.headers["Set-Cookie"]!!
        assertTrue("Max-Age=2592000" in cookie)
        key = cookie.substringAfter("explorer=").substringBefore(';')
        assertFalse("only a print is kept", key in host.kept.keys)
        site.renew()
        assertEquals(200, ask("GET", "/api/state").code)
        // The print itself opens nothing.
        val real = key
        key = host.kept.keys.first()
        assertEquals(401, ask("GET", "/api/state").code)
        key = real
        site.remember = false
        assertEquals(401, ask("GET", "/api/state").code)
        site.remember = true
        assertEquals(200, post("/api/logout", "{}").code)
        assertEquals(401, ask("GET", "/api/state").code)
    }

    @Test fun the_background_is_chosen_from_the_list() {
        enter()
        assertEquals(200, post("/api/wall", """{"name":"dunes"}""").code)
        assertEquals("dunes", host.wall)
        for (name in listOf("photo", "../../x", "")) assertEquals(400, post("/api/wall", """{"name":"$name"}""").code)
        assertEquals(404, ask("GET", "/wall").code)
        host.photo = 5
        assertEquals(200, post("/api/wall", """{"name":"photo"}""").code)
        assertEquals(3, ask("GET", "/wall").bytes.size)
        // Before the code, nobody learns that there is a photo.
        assertTrue("\"wall\":\"lagon\"" in ask("GET", "/api/door").text)
        key = ""
        assertEquals(401, post("/api/wall", """{"name":"lagon"}""").code)
        for (name in Site.WALLS) assertEquals(200, ask("GET", "/web/$name.webp").code)
    }

    @Test fun nothing_answers_once_shut() {
        enter()
        site.remember = true
        host.keep(Site.mark(key), "")
        site.shut()
        assertEquals(401, ask("GET", "/api/state").code)
    }

    @Test fun browsers_are_named() {
        assertEquals("Edge, Windows", Site.browser("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36 Edg/140.0"))
        assertEquals("Safari, Mac", Site.browser("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18 Safari/605.1.15"))
        assertEquals("Navigateur", Site.browser(""))
    }

    @Test fun nothing_outside_the_drive_can_be_reached() {
        enter()
        for (p in listOf("..%2Fdehors.txt", "%2e%2e/dehors.txt", "a/../../dehors.txt", "..", "a/..%2F..", "/../dehors.txt", "%00")) {
            val got = ask("GET", "/file?d=phone&p=$p")
            assertTrue("$p ${got.code}", got.code >= 400 && "secret" !in got.text)
        }
        assertTrue(ask("PUT", "/upload?d=phone&p=..%2Fintrus.txt", byteArrayOf(1)).code >= 400)
        assertFalse(folder.root.resolve("intrus.txt").exists())
        assertEquals(404, ask("GET", "/web/..%2F..%2FAndroidManifest.xml").code)
        assertEquals(404, ask("GET", "/ruffle/../../AndroidManifest.xml").code)
        root.resolve("a.txt").writeText("x")
        Bin(phone).put("a.txt")
        assertEquals(404, ask("GET", "/api/list?d=phone&p=" + Bin.FOLDER).code)
    }

    @Test fun another_site_cannot_use_the_session() {
        enter()
        root.resolve("a.txt").writeText("x")
        assertEquals(403, ask("POST", "/api/delete", """{"d":"phone","ps":["a.txt"]}""".encodeToByteArray(), emptyMap()).code)
        assertTrue(root.resolve("a.txt").exists())
        // A name that resolves to the phone: a web page trying to pass for it.
        assertEquals(403, ask("GET", "/api/state", headers = mapOf("Host" to "exemple.test")).code)
    }

    @Test fun files_come_whole_in_part_and_in_zip() {
        enter()
        val bytes = ByteArray(700_000) { (it * 31).toByte() }
        root.resolve("dos sier").mkdir()
        root.resolve("dos sier/été #1.bin").writeBytes(bytes)
        root.resolve("vide.txt").createNewFile()
        val path = "/file?d=phone&p=" + "dos sier/été #1.bin".escaped()
        val whole = ask("GET", path)
        assertArrayEquals(bytes, whole.bytes)
        assertTrue(whole.headers["Content-Disposition"]!!.startsWith("attachment"))
        val part = ask("GET", path, headers = mapOf("Range" to "bytes=1000-1999"))
        assertEquals(206, part.code)
        assertEquals("bytes 1000-1999/700000", part.headers["Content-Range"])
        assertArrayEquals(bytes.copyOfRange(1000, 2000), part.bytes)
        assertArrayEquals(bytes.copyOfRange(699_500, 700_000), ask("GET", path, headers = mapOf("Range" to "bytes=-500")).bytes)
        assertEquals(416, ask("GET", path, headers = mapOf("Range" to "bytes=900000-")).code)
        assertEquals(0, ask("GET", "/file?d=phone&p=vide.txt", headers = mapOf("Range" to "bytes=0-")).bytes.size)
        assertEquals(404, ask("GET", "/file?d=phone&p=rien").code)
        val names = mutableMapOf<String, Int>()
        ZipInputStream(ask("GET", "/zip?d=phone&p=dos%20sier&p=vide.txt").also { assertEquals(it.bytes.size, it.headers["Content-Length"]!!.toInt()) }.bytes.inputStream()).use { zip -> while (true) { val e = zip.nextEntry ?: break; names[e.name] = zip.readBytes().size } }
        assertEquals(mapOf("dos sier/" to 0, "dos sier/été #1.bin" to 700_000, "vide.txt" to 0), names)
    }

    @Test fun archives_are_whole_for_other_tools() {
        enter()
        root.resolve("d/sous").mkdirs()
        val sizes = listOf(0, 1, 65534, 65535, 65536, 131070, 200_001)
        sizes.forEach { root.resolve("d/sous/é $it.bin").writeBytes(ByteArray(it) { i -> (i * 13).toByte() }) }
        root.resolve("seul.txt").writeText("x")
        val id = Regex("\"id\":\"(\\w+)\"").find(post("/api/zip", """{"d":"phone","ps":["d","seul.txt"]}""").text)!!.groupValues[1]
        val got = ask("GET", "/zip?id=$id")
        assertEquals(got.bytes.size, got.headers["Content-Length"]!!.toInt())
        val file = folder.root.resolve("a.zip").apply { writeBytes(got.bytes) }
        java.util.zip.ZipFile(file).use { zip -> sizes.forEach { n -> assertEquals(n, zip.getInputStream(zip.getEntry("d/sous/é $n.bin")).readBytes().size) } }
        val check = try { ProcessBuilder("python3", "-I", "-c", "import zipfile,sys;z=zipfile.ZipFile(sys.argv[1]);print(z.testzip(),len(z.namelist()))", file.path).start().inputStream.readBytes().decodeToString().trim() } catch (_: java.io.IOException) { "None 10" }
        assertEquals("None ${sizes.size + 3}", check)
        key = ""
        assertEquals(401, ask("GET", "/zip?id=$id").code)
    }

    /** More than 4 GB, counted but not written on the disk. */
    @Test fun a_huge_archive_has_the_length_it_says() {
        val zeros = { object : java.io.InputStream() { override fun read() = 0; override fun read(b: ByteArray, off: Int, len: Int) = len } }
        val zip = Zipper(listOf(Packed("gros.bin", false, 4_400_000_000, 0, zeros), Packed("après.bin", false, 10, 0, zeros)))
        var size = 0L
        val tail = java.io.ByteArrayOutputStream()
        zip.write(object : java.io.OutputStream() {
            override fun write(b: Int) { size++ }
            override fun write(b: ByteArray, off: Int, len: Int) { size += len; if (size > 4_400_335_800) tail.write(b, off, len) }
        })
        assertEquals(zip.length, size)
        // The end record of the wide format is there.
        assertTrue(tail.toByteArray().toList().windowed(4).any { it == listOf<Byte>(0x50, 0x4b, 6, 6) })
    }

    @Test fun a_page_from_the_phone_is_never_run() {
        enter()
        root.resolve("piege.html").writeText("<script>alert(1)</script>")
        root.resolve("piege.svg").writeText("<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>")
        for (name in listOf("piege.html", "piege.svg")) {
            val got = ask("GET", "/file?d=phone&p=$name")
            assertTrue(got.headers["Content-Disposition"]!!.startsWith("attachment"))
            assertEquals("application/octet-stream", got.headers["Content-Type"])
            assertEquals("nosniff", got.headers["X-Content-Type-Options"])
        }
    }

    @Test fun an_upload_never_overwrites_by_itself() {
        enter()
        root.resolve("a.txt").writeText("ancien")
        assertEquals(409, ask("PUT", "/upload?d=phone&p=a.txt", "neuf".encodeToByteArray()).code)
        assertEquals("ancien", root.resolve("a.txt").readText())
        assertEquals(200, ask("PUT", "/upload?d=phone&p=a.txt&clash=BOTH", "neuf".encodeToByteArray()).code)
        assertEquals("ancien", root.resolve("a.txt").readText())
        assertEquals(1, root.listFiles()!!.count { it.name != "a.txt" && it.isFile && it.readText() == "neuf" })
        assertEquals(200, ask("PUT", "/upload?d=phone&p=a.txt&clash=REPLACE&t=1700000000000", "neuf".encodeToByteArray()).code)
        assertEquals("neuf", root.resolve("a.txt").readText())
        assertEquals(1_700_000_000_000, root.resolve("a.txt").lastModified())
        // The replaced one is in the bin.
        assertEquals(listOf("a.txt"), Bin(phone).list().map { it.from })
        assertEquals(200, ask("PUT", "/upload?d=phone&p=neuf/sous/b.txt", byteArrayOf(1, 2)).code)
        assertEquals(2, root.resolve("neuf/sous/b.txt").length())
    }

    @Test fun an_upload_cut_short_leaves_nothing() {
        enter()
        raw("PUT /upload?d=phone&p=coupe.bin HTTP/1.1\r\nHost: 127.0.0.1\r\nCookie: explorer=$key\r\nX-Explorer: 1\r\nContent-Length: 1000\r\n\r\nseulement ceci")
        Thread.sleep(200)
        assertEquals(emptyList<String>(), root.list()!!.toList())
    }

    @Test fun read_only_refuses_every_change() {
        enter()
        root.resolve("a.txt").writeText("x")
        site.readOnly = true
        assertEquals(403, ask("PUT", "/upload?d=phone&p=b.txt", byteArrayOf(1)).code)
        assertEquals(403, ask("PUT", "/text?d=phone&p=a.txt", byteArrayOf(65)).code)
        assertEquals(403, post("/api/delete", """{"d":"phone","ps":["a.txt"]}""").code)
        assertEquals(403, post("/api/mkdir", """{"d":"phone","p":"n"}""").code)
        assertEquals(403, post("/api/rename", """{"d":"phone","p":"a.txt","name":"b.txt"}""").code)
        assertEquals(403, post("/api/transfer", """{"fd":"phone","ps":["a.txt"],"td":"usb","tp":"","move":false}""").code)
        assertEquals("x", root.resolve("a.txt").readText())
        assertEquals(200, ask("GET", "/file?d=phone&p=a.txt").code)
    }

    @Test fun files_are_moved_binned_and_restored() {
        enter()
        root.resolve("a.txt").writeText("x")
        root.resolve("d").mkdir()
        assertEquals(200, post("/api/rename", """{"d":"phone","p":"a.txt","name":"b.txt"}""").code)
        assertTrue("\"done\"" in post("/api/transfer", """{"fd":"phone","ps":["b.txt"],"td":"phone","tp":"d","move":true}""").text)
        assertEquals("x", root.resolve("d/b.txt").readText())
        root.resolve("b.txt").writeText("autre")
        assertTrue("clashes" in post("/api/transfer", """{"fd":"phone","ps":["b.txt"],"td":"phone","tp":"d","move":false}""").text)
        assertEquals("x", root.resolve("d/b.txt").readText())
        val gone = post("/api/delete", """{"d":"phone","ps":["d/b.txt"]}""").text
        assertFalse(root.resolve("d/b.txt").exists())
        val id = Regex("\"ids\":\\[\"([^\"]+)\"").find(gone)!!.groupValues[1]
        assertEquals(200, post("/api/bin/restore", """{"ids":["$id"]}""").code)
        assertEquals("x", root.resolve("d/b.txt").readText())
        assertTrue("b.txt" in ask("GET", "/api/find?d=phone&p=&q=B.T").text)
    }

    @Test fun a_long_deletion_can_still_be_undone() {
        enter()
        host.slow = 700
        root.resolve("a.txt").writeText("x")
        val first = post("/api/delete", """{"d":"phone","ps":["a.txt"]}""").text
        assertTrue("\"end\":null" in first)
        val job = Regex("\"job\":(\\d+)").find(first)!!.groupValues[1]
        Thread.sleep(900)
        val last = ask("GET", "/api/job?id=$job").text
        assertTrue(last, "\"end\":\"done\"" in last && Regex("\"ids\":\\[\"").containsMatchIn(last))
    }

    @Test fun text_keeps_its_encoding() {
        enter()
        root.resolve("vieux.txt").writeBytes("été\r\n".toByteArray(Charsets.ISO_8859_1))
        assertTrue("été" in ask("GET", "/text?d=phone&p=vieux.txt").text)
        assertEquals(200, ask("PUT", "/text?d=phone&p=vieux.txt", "été là\n".encodeToByteArray()).code)
        assertArrayEquals("été là\r\n".toByteArray(Charsets.ISO_8859_1), root.resolve("vieux.txt").readBytes())
    }

    @Test fun strange_requests_do_not_break_the_server() {
        assertTrue(raw("BONJOUR\r\n\r\n").startsWith("HTTP/1.1 400"))
        assertTrue(raw("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 5\r\nTransfer-Encoding: chunked\r\n\r\n").startsWith("HTTP/1.1 400"))
        assertTrue(raw("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: -5\r\n\r\n").startsWith("HTTP/1.1 400"))
        assertTrue(raw("GET /%zz HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n").startsWith("HTTP/1.1 400"))
        assertTrue(raw("GET / HTTP/1.1\r\nX: " + "a".repeat(70_000) + "\r\n\r\n").let { it.isEmpty() || it.startsWith("HTTP/1.1 431") })
        val two = raw("GET /web/style.css HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\nGET / HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n")
        assertEquals(2, Regex("HTTP/1.1 200").findAll(two).count())
        assertEquals(200, ask("GET", "/").code)
    }

    @Test fun a_guest_only_sees_what_is_offered() {
        root.resolve("offert.txt").writeText("cadeau")
        root.resolve("prive.txt").writeText("non")
        site.full = false
        site.gifts = listOf(Gift(phone, "offert.txt", phone.stat("offert.txt")!!))
        assertEquals(401, post("/api/login", """{"code":"${site.code}"}""").code)
        assertEquals(401, post("/api/login", """{"token":"faux"}""").code)
        val got = post("/api/login", """{"token":"${site.token}"}""")
        key = got.headers["Set-Cookie"]!!.substringAfter("partage=").substringBefore(';')
        assertEquals("cadeau", ask("GET", "/gift/file?i=0").text)
        assertEquals(404, ask("GET", "/gift/file?i=1").code)
        assertEquals(401, ask("GET", "/file?d=phone&p=prive.txt").code)
        assertEquals(401, ask("GET", "/api/list?d=phone&p=").code)
        repeat(2) { assertEquals(200, ask("PUT", "/gift/give?n=..%2Fphoto.jpg", byteArrayOf(1)).code.let { if (it == 400) 200 else it }) }
        repeat(2) { assertEquals(200, ask("PUT", "/gift/give?n=photo.jpg", byteArrayOf(1)).code) }
        assertEquals(2, root.resolve(Site.RECEIVED).list()!!.size)
        site.gifts = null
        assertEquals(401, ask("GET", "/gift/file?i=0").code)
    }

    /** The drive that the app itself uses for WebDAV servers, against the server of the app. */
    @Test fun the_network_drive_works() {
        site.dav = true
        site.word = "mot de passe du lecteur"
        val cert = Cert.make(LocalName.NAMES, emptyList())
        val safe = HttpServer(0, cert.context()) { site.answer(it) }
        safe.start()
        val dav = DavDrive(Server("t", Protocol.DAV, "Test", "127.0.0.1", safe.actual, "moi", "", "dav", true, io.github.burnout293.explorer.net.Trust.of(cert.certificate.encoded)), site.word)
        assertEquals(setOf("Stockage interne", "Clé USB"), dav.list("").map { it.name }.toSet())
        dav.makeDir("Stockage interne/dos sier")
        dav.write("Stockage interne/dos sier/été & (b).txt").use { it.write("bonjour".encodeToByteArray()) }
        assertEquals("bonjour", root.resolve("dos sier/été & (b).txt").readText())
        assertEquals("jour", dav.read("Stockage interne/dos sier/été & (b).txt", 3).use { it.readBytes().decodeToString() })
        dav.rename("Stockage interne/dos sier/été & (b).txt", "Stockage interne/fin.txt")
        assertEquals("bonjour", root.resolve("fin.txt").readText())
        dav.delete("Stockage interne/fin.txt")
        assertNull(phone.stat("fin.txt"))
        assertEquals(listOf("fin.txt"), Bin(phone).list().map { it.from })
        site.readOnly = true
        assertTrue(runCatching { dav.makeDir("Stockage interne/non") }.isFailure)
        dav.close()
        safe.close()
    }

    /** Copies with curl's Digest answer, as Windows signs. */
    @Test fun the_network_drive_accepts_digest_and_copies() {
        site.dav = true
        site.word = "mot de passe du lecteur"
        root.resolve("a.txt").writeText("x")
        val base = "http://127.0.0.1:${server.actual}/dav/Stockage%20interne"
        fun curl(code: String, vararg more: String): String {
            val p = try { ProcessBuilder("curl", "-s", "--noproxy", "*", "-o", "/dev/null", "-w", "%{http_code}", "--digest", "-u", "moi:$code", *more).start() } catch (_: java.io.IOException) { assumeTrue("curl absent", false); error("") }
            return p.inputStream.readBytes().decodeToString().also { p.waitFor() }
        }
        assertEquals("201", curl(site.word, "-X", "COPY", "-H", "Destination: $base/b.txt", "$base/a.txt"))
        assertEquals("412", curl(site.word, "-X", "COPY", "-H", "Destination: $base/b.txt", "-H", "Overwrite: F", "$base/a.txt"))
        assertEquals("201", curl(site.word, "-X", "MOVE", "-H", "Destination: /dav/${"Clé USB".escaped()}/c.txt", "$base/b.txt"))
        assertEquals("x", folder.root.resolve("usb/c.txt").readText())
        assertEquals(setOf("a.txt"), root.list()!!.filter { it != Bin.FOLDER }.toSet())
        assertEquals("401", curl("faux", "$base/a.txt"))
        assertEquals("the code is not enough", "401", curl(site.code, "$base/a.txt"))
        assertEquals("403", curl(site.word, "-X", "DELETE", "$base/"))
        assertEquals("403", curl(site.word, "-X", "MOVE", "-H", "Destination: $base/a.txt", "$base/a.txt"))
    }

    /** Not a check: keeps the page open for a real browser. WEB_DEMO names a folder with « phone » and « usb ». */
    @Test fun demo() {
        val all = System.getenv("WEB_DEMO")?.split(':')?.map(::File)
        assumeTrue(all != null)
        all!!.map { dir -> thread { demo(dir) } }.forEach { it.join() }
    }

    /** One phone in a folder, driven by the files that a browser check leaves there. */
    private fun demo(dir: File) {
        val phone = LocalDrive("phone", "Stockage interne", dir.resolve("phone"), hasBin = true)
        val host = TestHost(listOf(phone, LocalDrive("usb", "Clé USB", dir.resolve("usb"), hasBin = true)))
        val ahead = java.util.concurrent.atomic.AtomicLong()
        val clock = { System.currentTimeMillis() + ahead.get() }
        val site = Site(host, gate = Gate(clock), clock = clock)
        site.gifts = listOf("Download/Film.mp4", "DCIM/Camera/Photo 1.jpg", "Documents").mapNotNull { p -> phone.stat(p)?.let { Gift(phone, p, it) } }
        val cert = Cert.make(LocalName.NAMES, listOf(java.net.InetAddress.getByName("127.0.0.1")))
        host.cert = cert
        val safe = HttpServer(0, cert.context()) { site.answer(it) }.also { it.start() }
        HttpServer(0) { site.answer(it) }.use {
            it.start()
            site.remember = true
            while (!dir.resolve("stop").exists()) {
                site.readOnly = dir.resolve("readonly").exists()
                site.word = dir.resolve("word").takeIf { f -> f.exists() }?.readText().orEmpty()
                site.safePort = if (dir.resolve("https").exists()) safe.actual else 0
                dir.resolve("texte").takeIf { f -> f.exists() }?.let { f -> site.offerText(f.readText()); f.delete() }
                if (dir.resolve("plus5min").delete()) ahead.addAndGet(301_000)
                if (dir.resolve("libre").delete()) host.banned.clear()
                if (dir.resolve("dehors").delete()) site.seen().forEach { one -> site.cut(one.mark) }
                dir.resolve("etat").writeText((host.told + "bloqués ${host.banned.size}").joinToString("\n"))
                dir.resolve("code.new").apply { writeText("${site.code} ${site.token} ${it.actual} ${safe.actual}") }.renameTo(dir.resolve("code"))
                Thread.sleep(200)
            }
            safe.close()
        }
    }
}
