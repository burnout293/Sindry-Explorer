package io.github.burnout293.explorer.cloud

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.burnout293.explorer.files.Clash
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.Transfer
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.web.unescaped
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Small copies of the three services, written from their public documentation: they check what Explorer sends.
 * They do not prove that the real ones agree.
 */
class CloudTest {
    @get:Rule val folder = TemporaryFolder()
    private val port = ServerSocket(0).use { it.localPort }
    private val base = "http://127.0.0.1:$port"
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0).apply { executor = Executors.newCachedThreadPool() }
    private var tokens = 0
    private var hiccups = 0
    private val forms = mutableListOf<Map<String, String>>()

    /** A file of the fake services. */
    private class Item(val id: String, var name: String, var parent: String, val dir: Boolean, var bytes: ByteArray = ByteArray(0), var kind: String = "text/plain", var time: String = "2026-01-02T03:04:05Z", var trashed: Boolean = false)
    private val items = LinkedHashMap<String, Item>()
    private var next = 1
    private fun add(name: String, parent: String, dir: Boolean, bytes: ByteArray = ByteArray(0), kind: String = "text/plain") = Item("i${next++}", name, parent, dir, bytes, kind).also { items[it.id] = it }

    private fun HttpExchange.say(code: Int, body: ByteArray = ByteArray(0), vararg headers: Pair<String, String>) {
        headers.forEach { (k, v) -> responseHeaders.add(k, v) }
        sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) responseBody.write(body)
        close()
    }
    private fun HttpExchange.say(code: Int, json: JsonObject) = say(code, json.toString().encodeToByteArray(), "Content-Type" to "application/json")
    private fun query(text: String?) = text.orEmpty().split('&').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=').replace("+", " ").unescaped() }
    private fun json(bytes: ByteArray) = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    private fun JsonObject.s(name: String) = get(name)?.jsonPrimitive?.content

    /** Every request passes here first: a pass that expires, a busy service. */
    private fun start(answer: (HttpExchange, String, ByteArray) -> Unit) {
        server.createContext("/") { x ->
            val body = x.requestBody.readBytes()
            try {
                when {
                    x.requestURI.path == "/token" -> {
                        val form = query(body.decodeToString())
                        synchronized(forms) { forms += form }
                        if (form["refresh_token"] == "dead") x.say(400, buildJsonObject { put("error", "invalid_grant") })
                        else x.say(200, buildJsonObject { put("access_token", "t${++tokens}"); put("expires_in", 3600); put("refresh_token", "r$tokens") })
                    }
                    x.requestURI.path.startsWith("/session") -> answer(x, x.requestURI.path, body)
                    x.requestHeaders.getFirst("Authorization") != "Bearer t$tokens" -> x.say(401)
                    hiccups > 0 -> { hiccups--; x.say(429, ByteArray(0), "Retry-After" to "0") }
                    else -> answer(x, x.requestURI.path, body)
                }
            } catch (e: Throwable) {
                e.printStackTrace()
                x.say(500)
            }
        }
        server.start()
    }

    @After fun stop() = server.stop(0)

    private fun HttpExchange.bytes(all: ByteArray) {
        val from = requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
        if (from == null) say(200, all) else if (from >= all.size) say(416) else say(206, all.copyOfRange(from, all.size))
    }

    /** The same demands for the three. */
    private fun demands(drive: Drive) {
        val here = LocalDrive("here", "Ici", folder.newFolder("here"))
        val big = ByteArray(20_000_000) { (it * 7 + it / 1000).toByte() }
        File(here.root, "Dossier/sous").mkdirs()
        File(here.root, "Dossier/l'été & #1 100%.txt").writeText("bonjour")
        File(here.root, "Dossier/sous/gros.bin").writeBytes(big)
        File(here.root, "Dossier/vide").writeBytes(ByteArray(0))
        assertEquals(Report(1, 0, emptyList()), Transfer(here, listOf("Dossier"), drive, "", false).run())
        assertEquals(listOf("l'été & #1 100%.txt", "sous", "vide"), drive.list("Dossier").map { it.name }.sorted())
        assertEquals(20_000_000L, drive.stat("Dossier/sous/gros.bin")!!.size)
        assertNull(drive.stat("Dossier/absent"))
        assertNull(drive.stat("absent/absent"))
        assertArrayEquals(big, drive.read("Dossier/sous/gros.bin").use { it.readBytes() })
        assertArrayEquals(big.copyOfRange(19_999_000, big.size), drive.read("Dossier/sous/gros.bin", 19_999_000).use { it.readBytes() })
        assertEquals(0, drive.read("Dossier/vide").use { it.readBytes() }.size)
        assertEquals(Trouble.MISSING, assertThrows(FilesException::class.java) { drive.read("Dossier/absent").close() }.trouble)
        assertEquals(Trouble.EXISTS, assertThrows(FilesException::class.java) { drive.makeDir("Dossier") }.trouble)

        // Written again: replaced, not doubled.
        drive.write("Dossier/vide", 3).use { it.write("abc".encodeToByteArray()) }
        assertEquals("abc", drive.read("Dossier/vide").use { it.readBytes().decodeToString() })
        assertEquals(3, drive.list("Dossier").size)

        drive.rename("Dossier/vide", "Dossier/sous/plein.txt")
        assertEquals(listOf("gros.bin", "plein.txt"), drive.list("Dossier/sous").map { it.name }.sorted())
        assertEquals(Trouble.EXISTS, assertThrows(FilesException::class.java) { drive.rename("Dossier/sous/plein.txt", "Dossier/sous/gros.bin") }.trouble)
        drive.rename("Dossier/sous", "Dossier/ailleurs")
        assertEquals(2, drive.list("Dossier/ailleurs").size)
        assertNull(drive.stat("Dossier/sous"))

        // The pass expires in the middle, then the service is busy: nobody notices.
        tokens++
        assertEquals(2, drive.list("Dossier/ailleurs").size)
        hiccups = 2
        assertEquals(2, drive.list("Dossier/ailleurs").size)
        assertTrue(drive.space()!!.total > 0)

        drive.delete("Dossier/ailleurs/plein.txt")
        assertEquals(listOf("gros.bin"), drive.list("Dossier/ailleurs").map { it.name })
        assertEquals(Report(1, 0, emptyList()), Transfer(drive, listOf("Dossier"), here, "", false, Clash.BOTH).run())
    }

    private fun account(service: Service, pass: String = "r0") = Account(service, "key", "", pass, "$base/token")

    @Test fun google() {
        val sessions = HashMap<String, Pair<Item, java.io.ByteArrayOutputStream>>()
        fun show(i: Item) = buildJsonObject { put("id", i.id); put("name", i.name); put("mimeType", if (i.dir) "application/vnd.google-apps.folder" else i.kind); if (!i.dir && "google-apps" !in i.kind) put("size", "${i.bytes.size}"); put("modifiedTime", i.time) }
        start { x, path, body ->
            val q = query(x.requestURI.rawQuery)
            val id = path.substringAfter("/files/", "").substringBefore('/')
            val item = items[id]
            when {
                path == "/drive/v3/about" -> x.say(200, buildJsonObject { putJsonObject("storageQuota") { put("limit", "1000000000"); put("usage", "10") } })
                path.startsWith("/session/") -> {
                    val (target, sent) = sessions.getValue(path)
                    val (span, total) = x.requestHeaders.getFirst("Content-Range").removePrefix("bytes ").split('/')
                    if (span != "*") assertEquals(sent.size(), span.substringBefore('-').toInt())
                    sent.write(body)
                    if (total == "*") { assertEquals(0, body.size % (256 * 1024)); x.say(308) } else { assertEquals(total.toInt(), sent.size()); target.bytes = sent.toByteArray(); items[target.id] = target; x.say(200, show(target)) }
                }
                path.startsWith("/upload/") -> {
                    val target = if (x.requestMethod == "PATCH" || x.requestHeaders.getFirst("X-HTTP-Method-Override") == "PATCH") item!! else json(body).let { Item("i${next++}", it.s("name")!!, (it["parents"] as JsonArray)[0].jsonPrimitive.content, false) }
                    val key = "/session/${sessions.size}"
                    sessions[key] = target to java.io.ByteArrayOutputStream()
                    x.say(200, ByteArray(0), "Location" to base + key)
                }
                path == "/drive/v3/files" && x.requestMethod == "GET" -> {
                    val m = Regex("'(\\w+)' in parents and trashed = false(?: and name = '((?:[^'\\\\]|\\\\.)*)')?").matchEntire(q.getValue("q"))!!
                    val name = m.groups[2]?.value?.replace("\\'", "'")?.replace("\\\\", "\\")
                    val all = items.values.filter { !it.trashed && it.parent == m.groupValues[1] && (name == null || it.name == name) }
                    // Two at a time, to check that the following pages are asked for.
                    val at = q["pageToken"]?.toInt() ?: 0
                    x.say(200, buildJsonObject { if (at + 2 < all.size) put("nextPageToken", "${at + 2}"); put("files", JsonArray(all.drop(at).take(2).map(::show))) })
                }
                path == "/drive/v3/files" -> json(body).let { x.say(200, show(add(it.s("name")!!, (it["parents"] as JsonArray)[0].jsonPrimitive.content, true))) }
                item == null -> x.say(404)
                path.endsWith("/export") -> x.say(200, "docx:${q["mimeType"]?.takeLast(8)}".encodeToByteArray())
                x.requestMethod == "GET" -> x.bytes(item.bytes)
                else -> {
                    val change = json(body)
                    change.s("name")?.let { item.name = it }
                    change.s("trashed")?.let { item.trashed = it.toBoolean() }
                    change.s("modifiedTime")?.let { item.time = it }
                    q["addParents"]?.let { item.parent = it }
                    x.say(200, show(item))
                }
            }
        }
        val drive = GoogleDrive("g", "Google Drive", account(Service.GOOGLE), base)
        demands(drive)
        assertEquals(1, items.values.count { it.trashed })

        // What only Google does: twins, slashes in names, documents without bytes.
        add("double.txt", "root", false, "un".encodeToByteArray())
        add("double.txt", "root", false, "deux".encodeToByteArray())
        add("a/b", "root", false)
        add("Lettre", "root", false, kind = "application/vnd.google-apps.document")
        add("Carte", "root", false, kind = "application/vnd.google-apps.map")
        val names = drive.list("").map { it.name }
        assertTrue("$names", "double.txt" in names && "double (2).txt" in names && "a∕b" in names && "Lettre.docx" in names && names.none { it.startsWith("Carte") })
        assertEquals(setOf("un", "deux"), listOf("double.txt", "double (2).txt").map { drive.read(it).use { s -> s.readBytes().decodeToString() } }.toSet())
        assertEquals("docx:document", drive.read("Lettre.docx").use { it.readBytes().decodeToString() })
        drive.delete("double (2).txt")
        assertEquals(1, drive.list("").count { it.name.startsWith("double") })
    }

    private fun byPath(path: String): Item? = path.split('/').filter { it.isNotEmpty() }.fold(Item("root", "", "", true) as Item?) { at, step -> at?.let { p -> items.values.firstOrNull { it.parent == p.id && it.name.equals(step, true) } } }
    private fun parentOf(path: String) = byPath(path.substringBeforeLast('/', ""))
    private fun drop(item: Item) { items.values.filter { it.parent == item.id }.forEach(::drop); items.remove(item.id) }

    @Test fun onedrive() {
        val sent = java.io.ByteArrayOutputStream()
        var target = ""
        fun show(i: Item) = buildJsonObject { put("id", i.id); put("name", i.name); put("size", i.bytes.size); if (i.dir) putJsonObject("folder") { put("childCount", 0) }; putJsonObject("fileSystemInfo") { put("lastModifiedDateTime", i.time) } }
        fun put(path: String, bytes: ByteArray): Item = (byPath(path) ?: add(path.substringAfterLast('/'), parentOf(path)!!.id, false)).also { it.bytes = bytes }
        start { x, path, body ->
            val rest = path.removePrefix("/v1.0/me/drive")
            val inner = rest.removePrefix("/root").removePrefix(":")
            val what = if (":/" in inner) inner.substringAfterLast(":/") else if (inner == "/children" && !rest.startsWith("/root:")) "children" else ""
            val where = if (rest.startsWith("/root:")) inner.substringBeforeLast(":/").trim('/') else ""
            val item = byPath(where)
            when {
                path == "/session" -> {
                    val (span, total) = x.requestHeaders.getFirst("Content-Range").removePrefix("bytes ").split('/')
                    assertEquals(sent.size(), span.substringBefore('-').toInt())
                    assertNull(x.requestHeaders.getFirst("Authorization"))
                    sent.write(body)
                    if (sent.size() == total.toInt()) x.say(201, show(put(target, sent.toByteArray()))) else { assertEquals(0, body.size % (320 * 1024)); x.say(202, buildJsonObject { put("expirationDateTime", "x") }) }
                }
                rest == "" -> x.say(200, buildJsonObject { putJsonObject("quota") { put("total", 1000000000); put("remaining", 900000000) } })
                what == "createUploadSession" -> { target = where; sent.reset(); x.say(200, buildJsonObject { put("uploadUrl", "$base/session") }) }
                what == "content" && x.requestMethod == "PUT" -> x.say(201, show(put(where, body)))
                item == null -> x.say(404, buildJsonObject { putJsonObject("error") { put("code", "itemNotFound") } })
                what == "content" -> x.bytes(item.bytes)
                what == "children" && x.requestMethod == "GET" -> {
                    val at = query(x.requestURI.rawQuery)["skip"]?.toInt() ?: 0
                    val all = items.values.filter { it.parent == item.id }
                    x.say(200, buildJsonObject { put("value", JsonArray(all.drop(at).take(2).map(::show))); if (at + 2 < all.size) put("@odata.nextLink", "$base${URI(null, null, path, null).rawPath}?skip=${at + 2}") })
                }
                what == "children" -> json(body).s("name")!!.let { n -> if (items.values.any { it.parent == item.id && it.name == n }) x.say(409, buildJsonObject { putJsonObject("error") { put("code", "nameAlreadyExists") } }) else x.say(201, show(add(n, item.id, true))) }
                x.requestMethod == "DELETE" -> { drop(item); x.say(204) }
                x.requestMethod == "PATCH" -> {
                    val change = json(body)
                    val name = change.s("name") ?: item.name
                    val parent = change["parentReference"]?.jsonObject?.s("path")?.let { byPath(it.removePrefix("/drive/root:").unescaped())!!.id } ?: item.parent
                    if (items.values.any { it !== item && it.parent == parent && it.name == name }) x.say(409, buildJsonObject { putJsonObject("error") { put("code", "nameAlreadyExists") } })
                    else { item.name = name; item.parent = parent; change["fileSystemInfo"]?.jsonObject?.s("lastModifiedDateTime")?.let { item.time = it }; x.say(200, show(item)) }
                }
                else -> x.say(200, show(item))
            }
        }
        val drive = OneDrive("o", "OneDrive", account(Service.ONEDRIVE), "$base/v1.0")
        demands(drive)
        // Closed too early: no half file.
        runCatching { drive.write("coupé.bin", 30_000_000).use { it.write(ByteArray(9_000_000)) } }
        assertNull(drive.stat("coupé.bin"))
    }

    @Test fun dropbox() {
        val sent = java.io.ByteArrayOutputStream()
        fun show(i: Item) = buildJsonObject { put(".tag", if (i.dir) "folder" else "file"); put("name", i.name); if (!i.dir) { put("size", i.bytes.size); put("client_modified", i.time) } }
        fun no(x: HttpExchange, why: String) = x.say(409, buildJsonObject { put("error_summary", why) })
        fun put(path: String, bytes: ByteArray) = (byPath(path) ?: add(path.substringAfterLast('/'), parentOf(path)!!.id, false)).also { it.bytes = bytes }
        start { x, path, body ->
            val header = x.requestHeaders.getFirst("Dropbox-API-Arg")
            header?.let { h -> assertTrue(h.all { it.code in 32..126 }) }
            val arg = if (header != null) json(header.encodeToByteArray()) else (Json.parseToJsonElement(body.decodeToString()).takeIf { it !is JsonNull } ?: JsonObject(emptyMap())).jsonObject
            val item = arg.s("path")?.let(::byPath)
            fun page(all: List<Item>, dir: String, at: Int) = buildJsonObject { putJsonArray("entries") { all.drop(at).take(2).forEach { add(show(it)) } }; put("has_more", at + 2 < all.size); put("cursor", "$dir:${at + 2}") }
            when (path.removePrefix("/2/")) {
                "files/list_folder" -> if (item == null) no(x, "path/not_found/") else x.say(200, page(items.values.filter { it.parent == item.id }, item.id, 0))
                "files/list_folder/continue" -> arg.s("cursor")!!.split(':').let { (d, at) -> x.say(200, page(items.values.filter { it.parent == d }, d, at.toInt())) }
                "files/get_metadata" -> if (item == null) no(x, "path/not_found/") else x.say(200, show(item))
                "files/download" -> if (item == null) no(x, "path/not_found/") else x.bytes(item.bytes)
                "files/upload" -> x.say(200, show(put(arg.s("path")!!, body)))
                "files/upload_session/start" -> { sent.reset(); sent.write(body); x.say(200, buildJsonObject { put("session_id", "s") }) }
                "files/upload_session/append_v2" -> { assertEquals(sent.size(), arg["cursor"]!!.jsonObject.s("offset")!!.toInt()); sent.write(body); x.say(200) }
                "files/upload_session/finish" -> { assertEquals(sent.size(), arg["cursor"]!!.jsonObject.s("offset")!!.toInt()); sent.write(body); x.say(200, show(put(arg["commit"]!!.jsonObject.s("path")!!, sent.toByteArray()))) }
                "files/create_folder_v2" -> if (item != null) no(x, "path/conflict/folder/") else arg.s("path")!!.let { p -> add(p.substringAfterLast('/'), parentOf(p)!!.id, true); x.say(200, JsonObject(emptyMap())) }
                "files/move_v2" -> { val to = arg.s("to_path")!!; if (byPath(to) != null) no(x, "to/conflict/file/") else { val it = byPath(arg.s("from_path")!!)!!; it.parent = parentOf(to)!!.id; it.name = to.substringAfterLast('/'); x.say(200, JsonObject(emptyMap())) } }
                "files/delete_v2" -> { drop(item!!); x.say(200, JsonObject(emptyMap())) }
                "users/get_space_usage" -> x.say(200, buildJsonObject { put("used", 5); putJsonObject("allocation") { put("allocated", 2000000000) } })
                else -> x.say(404)
            }
        }
        demands(Dropbox("d", "Dropbox", account(Service.DROPBOX), base, base))
    }

    @Test fun signs_in_and_keeps_the_pass_fresh() {
        start { x, _, _ -> x.say(200, buildJsonObject { putJsonArray("value") { addJsonObject { put("name", "a.txt"); put("size", 1) } } }) }
        val door = SignIn(Service.GOOGLE, "mon-id", "sel", "$base/token")
        val sent = query(URI(door.page).rawQuery)
        assertEquals("S256", sent["code_challenge_method"])
        assertEquals(door.state, sent["state"])
        assertNotEquals(door.state, SignIn(Service.GOOGLE, "mon-id", "sel").state)

        val free = ServerSocket(0).use { it.localPort }
        fun knock(what: String) = Socket("127.0.0.1", free).use { s -> s.getOutputStream().write("GET $what HTTP/1.1\r\nHost: localhost\r\n\r\n".encodeToByteArray()); s.getInputStream().readBytes().decodeToString() }
        Return(free).use { door2 ->
            val pages = mutableListOf<String>()
            val browser = thread { Thread.sleep(200); pages += knock("/favicon.ico"); pages += knock("/?code=volé&state=autre"); pages += knock("/?state=${door.state}&code=4%2Fabc") }
            assertEquals("4/abc", door2.wait(door.state, { false }, 10_000))
            browser.join()
            assertTrue(pages[2].contains("C’est fait") && !pages[1].contains("C’est fait"))
        }
        Return(free).use { thread { Thread.sleep(200); knock("/?state=${door.state}&error=access_denied") }; val r = it; assertThrows(FilesException::class.java) { r.wait(door.state, { false }, 10_000) } }
        Return(free).use { assertNull(it.wait(door.state, { true })) }

        assertEquals("r1", door.finish("4/abc"))
        assertEquals("authorization_code", forms.last()["grant_type"])
        assertEquals("sel", forms.last()["client_secret"])
        assertTrue(forms.last().getValue("code_verifier").length >= 43)
        // Microsoft changes the pass each time: the new one must be kept.
        var kept = ""
        assertEquals(1, OneDrive("o", "O", Account(Service.ONEDRIVE, "k", "", "r1", "$base/token") { kept = it }, "$base/v1.0").list("").size)
        assertEquals("r2", kept)
        val tired = assertThrows(FilesException::class.java) { OneDrive("o", "O", account(Service.ONEDRIVE, "dead"), "$base/v1.0").list("") }
        assertEquals(Trouble.LOGIN, tired.trouble)
        assertTrue(tired.message!!.contains("reconnecte-toi"))
    }
}
