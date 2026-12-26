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
        if (key.isNotEmpty()) b.header("Cookie", "explorer=$key")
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

    @Test fun wrong_codes_close_the_door_then_turn_everything_off() {
        var siege = 0
        site.onSiege = { siege++ }
        repeat(4) {
            repeat(5) { assertEquals(401, login(wrong()).code) }
            assertEquals(429, login(site.code).code)
            now += 31_000
        }
        assertEquals(1, siege)
        assertEquals(200, login(site.code).code)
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
        ZipInputStream(ask("GET", "/zip?d=phone&p=dos%20sier&p=vide.txt").bytes.inputStream()).use { zip -> while (true) { val e = zip.nextEntry ?: break; names[e.name] = zip.readBytes().size } }
        assertEquals(mapOf("dos sier/" to 0, "dos sier/été #1.bin" to 700_000, "vide.txt" to 0), names)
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
        key = got.headers["Set-Cookie"]!!.substringAfter("explorer=").substringBefore(';')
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
        val dav = DavDrive(Server("t", Protocol.DAV, "Test", "127.0.0.1", server.actual, "moi", "", "dav", false, ""), site.word)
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
        val dir = System.getenv("WEB_DEMO")?.let(::File)
        assumeTrue(dir != null)
        val phone = LocalDrive("phone", "Stockage interne", dir!!.resolve("phone"), hasBin = true)
        val site = Site(TestHost(listOf(phone, LocalDrive("usb", "Clé USB", dir.resolve("usb"), hasBin = true))))
        site.gifts = listOf("Download/Film.mp4", "DCIM/Camera/Photo 1.jpg", "Documents").mapNotNull { p -> phone.stat(p)?.let { Gift(phone, p, it) } }
        HttpServer(18080) { site.answer(it) }.use {
            it.start()
            site.remember = true
            while (!dir.resolve("stop").exists()) { 
                site.readOnly = dir.resolve("readonly").exists()
                site.word = dir.resolve("word").takeIf { f -> f.exists() }?.readText().orEmpty()
                dir.resolve("code").writeText("${site.code} ${site.token} ${it.actual}")
                Thread.sleep(500)
             }
        }
    }
}
