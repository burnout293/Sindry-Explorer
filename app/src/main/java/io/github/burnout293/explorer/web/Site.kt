package io.github.burnout293.explorer.web

import io.github.burnout293.explorer.files.Bin
import io.github.burnout293.explorer.files.Clash
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.TextFile
import io.github.burnout293.explorer.files.Transfer
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.deleteTree
import io.github.burnout293.explorer.files.replace
import io.github.burnout293.explorer.files.trouble
import io.github.burnout293.explorer.files.walk
import io.github.burnout293.explorer.jobs.Job
import io.github.burnout293.explorer.jobs.Outcome
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What the site needs from the app around it. */
interface Host {
    fun drives(): List<Drive>
    fun start(title: String, work: (Job) -> Report): Job

    /** Something changed in the files: open pages must read again. */
    fun changed(drive: Drive, paths: List<String>)
    val version: Int

    /** Look of the page: style, accent, name of the phone, battery. */
    fun look(out: JsonObjectBuilder)
    fun asset(path: String): InputStream?
    fun thumb(drive: Drive, path: String, entry: Entry): ByteArray?
    /** The picture chosen on the phone for the page. */
    fun wallpaper(): ByteArray?

    /** The background of the page: one of [Site.WALLS], or [Site.PHOTO]. */
    var wall: String

    /** When the picture of the phone was chosen; 0 without one. */
    val photo: Long

    /** Computers that do not type the code any more, by the [Site.mark] of their key. */
    fun known(mark: String): Boolean
    fun keep(mark: String, name: String)
    fun forget(mark: String)
}

/** Files offered to another phone, which sees nothing else. */
class Gift(val drive: Drive, val path: String, val entry: Entry)

/**
 * The pages that a computer or another phone opens. Two kinds of visitors: the owner, who types the code shown
 * on the phone and sees the files; and a guest, who scanned a code and only sees what is offered.
 */
class Site(private val host: Host, @Volatile var full: Boolean = true, @Volatile var gifts: List<Gift>? = null, private val clock: () -> Long = System::currentTimeMillis) {
    @Volatile var readOnly = false
    @Volatile var dav = false

    /** Time of the last thing really asked, for the automatic stop. */
    @Volatile var used = System.currentTimeMillis()
        private set

    /** The key of the codes; an authenticator app may hold the same. */
    @Volatile var seed: ByteArray = Totp.newSeed()

    /** A password of the owner, asked with the code; the only key of the network drive, which cannot follow a code. */
    @Volatile var word = ""

    /** Whether a computer may stay known, without typing anything for 30 days. */
    @Volatile var remember = false
    private var lastTurn = -1L

    /** Called when too many attempts must stop everything. */
    var onSiege: () -> Unit = {}
    private val pageGuard = Guard(clock, 20) { onSiege() }
    private val davGuard = Guard(clock, Int.MAX_VALUE)
    val code get() = Totp.code(seed, Totp.turn(clock()))
    val token = random()

    /** How many visitors have come in. */
    val visitors = AtomicInteger()
    private val owners = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val guests = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private class Followed(val job: Job, val more: JsonObjectBuilder.() -> Unit)
    private val jobs = ConcurrentHashMap<Int, Followed>()
    private val davSide = Dav(this, host)

    /** The network drive counts its own mistakes: one saved with an old password must not shut the page. */
    fun davAttempt(right: (String) -> Boolean): Boolean = davGuard.attempt { word.isNotEmpty() && right(word) }

    /** The code of now, or its neighbours: clocks differ a little, and typing takes time. Each one is good for one use. */
    @Synchronized
    private fun rightCode(typed: String): Boolean {
        val now = Totp.turn(clock())
        val turn = (now - 1..now + 1).firstOrNull { it > lastTurn && same(typed, Totp.code(seed, it)) } ?: return false
        lastTurn = turn
        return true
    }

    /** Whoever was in must show again who they are, except the known computers. */
    fun renew() = owners.clear()

    /** For good: a request already on its way must find nothing. */
    fun shut() {
        full = false
        gifts = null
        renew()
    }

    fun answer(request: Request): Response = try {
        guard(request)
        val response = route(request)
        Response(response.code, response.type, response.length, response.headers + SAFETY, response.write)
    } catch (e: HttpError) {
        text(e.code, buildJsonObject { put("error", e.message.orEmpty()) }.toString(), JSON, SAFETY)
    } catch (e: IOException) {
        val trouble = e.trouble()
        text(status(trouble), buildJsonObject { put("error", if (e is FilesException) e.message else trouble.text) }.toString(), JSON, SAFETY)
    }

    /** A name instead of an address means that some web page is trying to reach the phone through the browser. */
    private fun guard(request: Request) {
        val name = request.header("host")?.substringBeforeLast(':', request.header("host")!!).orEmpty()
        if (name != "localhost" && !Regex("[0-9.]+|\\[[0-9a-fA-F:.]+]").matches(name)) throw HttpError(403, "Ouvre l’adresse affichée sur le téléphone")
    }

    private fun route(request: Request): Response {
        val path = request.path
        if (path == "/dav" || path.startsWith("/dav/")) {
            if (!dav || !full || word.isEmpty()) throw HttpError(404)
            return davSide.answer(request).also { used = System.currentTimeMillis() }
        }
        // Windows asks this of the root before it looks at a network drive.
        if (request.method == "OPTIONS" || request.method == "PROPFIND") return if (dav && full && word.isNotEmpty()) davSide.answer(request) else throw HttpError(405)
        if (path == "/") return page(if (full) "index.html" else "gift.html")
        if (path == "/gift") return page("gift.html")
        if (path.startsWith("/web/")) return page(path.removePrefix("/web/"))
        if (path.startsWith("/ruffle/")) return asset(path.removePrefix("/"))
        if (path == "/api/door") return json { put("word", word.isNotEmpty()); put("remember", remember); put("wall", host.wall.takeIf { it in WALLS } ?: WALLS.first()) }
        if (path == "/api/login") return login(request)
        val key = request.cookie("explorer").orEmpty()
        val owner = full && (key in owners || (remember && key.isNotEmpty() && host.known(mark(key))))
        val guest = gifts != null && (key in guests || owner)
        // Browsers let other sites send simple forms, but never this header.
        if (request.method !in setOf("GET", "HEAD") && request.header("x-explorer") == null) throw HttpError(403)
        if (path != "/api/state") used = System.currentTimeMillis()
        if (guest) gift(request)?.let { return it }
        if (!owner) throw HttpError(401, if (full) "Session fermée" else "L’accès PC est éteint")
        return owned(request)
    }

    private fun page(name: String): Response = asset("web/$name")

    private fun asset(path: String): Response {
        if (".." in path) throw HttpError(404)
        val bytes = host.asset(path)?.use { it.readBytes() } ?: throw HttpError(404)
        val policy = "default-src 'self'; img-src 'self' blob: data:; media-src 'self' blob:; style-src 'self' 'unsafe-inline'; script-src 'self' 'wasm-unsafe-eval'; connect-src 'self' blob: data:; frame-src 'self'; frame-ancestors 'self'; base-uri 'none'; form-action 'self'"
        return Response(200, TYPES[path.substringAfterLast('.')] ?: "application/octet-stream", bytes.size.toLong(), listOf("Cache-Control" to if (path.startsWith("web/")) "no-cache" else "max-age=86400", "Content-Security-Policy" to policy)) { it.write(bytes) }
    }

    private fun login(request: Request): Response {
        if (request.method != "POST" || request.header("x-explorer") == null) throw HttpError(403)
        val body = Json.parseToJsonElement(request.text(4096)).jsonObject
        val key = random()
        var long = ""
        val given = body["token"]?.jsonPrimitive?.content
        if (given != null) {
            if (gifts == null || !same(given, token)) throw HttpError(401, "Ce code n’est plus valable")
            guests += key
        } else {
            if (!full) throw HttpError(401, "L’accès PC est éteint")
            fun said(name: String) = body[name]?.jsonPrimitive?.content.orEmpty()
            val typed = said("code").filterNot { it.isWhitespace() }
            // The password first, so that a mistake in it does not use up the code.
            if (!pageGuard.attempt { (word.isEmpty() || same(said("word"), word)) && rightCode(typed) }) {
                throw HttpError(401, if (word.isEmpty()) "Code incorrect ou déjà utilisé. Attends le suivant." else "Code ou mot de passe incorrect. Un code ne sert qu’une fois.")
            }
            if (remember && said("keep") == "true") {
                host.keep(mark(key), browser(request.header("user-agent").orEmpty()))
                long = "; Max-Age=${KEPT / 1000}"
            } else owners += key
        }
        visitors.incrementAndGet()
        used = System.currentTimeMillis()
        return text(200, "{}", JSON, listOf("Set-Cookie" to "explorer=$key; Path=/; HttpOnly; SameSite=Strict$long"))
    }

    fun drive(id: String?): Drive = host.drives().firstOrNull { it.id == id } ?: throw FilesException(Trouble.OFFLINE)

    private fun safe(path: String?): String = Paths.clean(path.orEmpty()).also { if (it != null && Paths.parts(it).firstOrNull() == Bin.FOLDER) throw HttpError(404) } ?: throw HttpError(400)

    fun canWrite(drive: Drive) {
        if (readOnly) throw HttpError(403, "Lecture seule : change-le sur le téléphone")
        if (drive.readOnly) throw HttpError(403, "Cet emplacement est en lecture seule")
    }

    private fun owned(request: Request): Response {
        val body by lazy { try { Json.parseToJsonElement(request.text()).jsonObject } catch (_: IllegalArgumentException) { throw HttpError(400) } }
        fun JsonObject.word(name: String) = this[name]?.jsonPrimitive?.content
        fun JsonObject.words(name: String) = this[name]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        return when (request.method + " " + request.path) {
            "POST /api/logout" -> {
                val key = request.cookie("explorer").orEmpty()
                owners -= key
                host.forget(mark(key))
                json {}
            }
            "GET /api/state" -> json {
                host.look(this)
                put("readOnly", readOnly)
                put("version", host.version)
                put("dav", dav)
                put("wall", host.wall)
                put("photo", host.photo)
                putJsonArray("drives") {
                    host.drives().forEach { d -> addJsonObject { put("id", d.id); put("name", d.name); put("readOnly", d.readOnly); put("bin", d.hasBin) } }
                }
            }
            "GET /api/space" -> json { drive(request["d"]).space()?.let { put("total", it.total); put("free", it.free) } }
            "GET /api/list" -> {
                val drive = drive(request["d"])
                val entries = drive.list(safe(request["p"]))
                json { putJsonArray("entries") { entries.forEach { add(it) } } }
            }
            "GET /api/find" -> find(drive(request["d"]), safe(request["p"]), request["q"].orEmpty())
            "GET /file", "HEAD /file" -> drive(request["d"]).let { d -> val p = safe(request["p"]); file(request, d, p, d.stat(p) ?: throw FilesException(Trouble.MISSING), request["dl"] != null) }
            "GET /thumb" -> {
                val drive = drive(request["d"])
                val path = safe(request["p"])
                val bytes = host.thumb(drive, path, drive.stat(path) ?: throw HttpError(404)) ?: throw HttpError(404)
                Response(200, if (bytes.size > 3 && bytes[0] == 0xFF.toByte()) "image/jpeg" else "image/png", bytes.size.toLong(), listOf("Cache-Control" to "private, max-age=3600")) { it.write(bytes) }
            }
            "GET /wall" -> (host.wallpaper() ?: throw HttpError(404)).let { b -> Response(200, "image/jpeg", b.size.toLong(), listOf("Cache-Control" to "private, max-age=3600")) { it.write(b) } }
            "POST /api/wall" -> {
                val name = body.word("name").orEmpty()
                if (name !in WALLS && !(name == PHOTO && host.photo > 0)) throw HttpError(400)
                host.wall = name
                json {}
            }
            "GET /zip" -> zip(drive(request["d"]), request.all("p").map(::safe))
            "GET /text" -> readText(drive(request["d"]), safe(request["p"]))
            "PUT /text" -> writeText(request, drive(request["d"]), safe(request["p"]))
            "PUT /upload" -> upload(request, drive(request["d"]), safe(request["p"]))
            "POST /api/mkdir" -> {
                val drive = drive(body.word("d"))
                canWrite(drive)
                val path = safe(body.word("p"))
                Paths.problem(Paths.name(path))?.let { throw HttpError(400, it) }
                if (drive.stat(path) != null) throw FilesException(Trouble.EXISTS)
                drive.makeDir(path)
                host.changed(drive, listOf(path))
                json {}
            }
            "POST /api/rename" -> {
                val drive = drive(body.word("d"))
                canWrite(drive)
                val path = safe(body.word("p"))
                val name = body.word("name").orEmpty().trim()
                Paths.problem(name)?.let { throw HttpError(400, it) }
                val target = Paths.join(Paths.parent(path), name)
                if (target != path) drive.rename(path, target)
                host.changed(drive, listOf(path, target))
                json {}
            }
            "POST /api/delete" -> {
                val drive = drive(body.word("d"))
                canWrite(drive)
                val paths = body.words("ps").map(::safe).filter { it.isNotEmpty() }
                val ids = Collections.synchronizedList(mutableListOf<String>())
                follow(host.start("Suppression depuis le PC") { job ->
                    each(paths, job) { if (drive.hasBin) ids += Bin(drive).put(it) else drive.deleteTree(it, job::cancelled) }.also { host.changed(drive, paths) }
                }) { putJsonArray("ids") { synchronized(ids) { ids.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } } } }
            }
            "POST /api/transfer" -> {
                val from = drive(body.word("fd"))
                val to = drive(body.word("td"))
                val move = body["move"]?.jsonPrimitive?.booleanOrNull == true
                canWrite(to)
                if (move) canWrite(from)
                val paths = body.words("ps").map(::safe).filter { it.isNotEmpty() }
                val dir = safe(body.word("tp"))
                val clash = body.word("clash")?.let { name -> Clash.entries.firstOrNull { it.name == name } }
                val taken = if (clash == null) Transfer(from, paths, to, dir, move).clashes() else emptyList()
                if (taken.isNotEmpty()) json { putJsonArray("clashes") { taken.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } } }
                else follow(host.start(if (move) "Déplacement depuis le PC" else "Copie depuis le PC") { job ->
                    Transfer(from, paths, to, dir, move, clash, job::cancelled, job::show).run().also { host.changed(to, paths.map { Paths.join(dir, Paths.name(it)) }); if (move) host.changed(from, paths) }
                })
            }
            "GET /api/job" -> report(jobs[request["id"]?.toIntOrNull()] ?: throw HttpError(404))
            "POST /api/cancel" -> { jobs[body.word("id")?.toIntOrNull()]?.job?.cancel(); json {} }
            "GET /api/bin" -> json {
                putJsonArray("items") {
                    bins().flatMap { d -> Bin(d).list().map { d to it } }.sortedByDescending { it.second.time }.forEach { (d, item) ->
                        addJsonObject { put("d", d.id); put("id", item.id); put("n", Paths.name(item.from)); put("dir", item.entry.dir); put("s", item.entry.size); put("t", item.time); put("from", "${d.name}/${Paths.parent(item.from)}".trimEnd('/')) }
                    }
                }
            }
            "POST /api/bin/restore" -> { picked(body.words("ids")).forEach { (d, item) -> canWrite(d); host.changed(d, listOf(Bin(d).restore(item))) }; json {} }
            "POST /api/bin/erase" -> {
                val items = picked(body.words("ids"))
                items.forEach { canWrite(it.first) }
                follow(host.start("Corbeille") { job -> each(items, job) { (d, item) -> Bin(d).erase(item) } })
            }
            else -> throw HttpError(404)
        }
    }

    private fun bins() = host.drives().filter { it.hasBin && !it.readOnly }
    private fun picked(ids: List<String>) = bins().flatMap { d -> Bin(d).list().filter { it.id in ids }.map { d to it } }

    private fun <T> each(all: List<T>, job: Job, work: (T) -> Unit): Report {
        var done = 0
        val failed = mutableListOf<Pair<String, Trouble>>()
        for (one in all) {
            if (job.cancelled) throw java.util.concurrent.CancellationException()
            try {
                work(one)
                done++
            } catch (e: IOException) {
                failed += one.toString() to e.trouble()
            }
        }
        return Report(done, 0, failed)
    }

    private fun follow(job: Job, more: JsonObjectBuilder.() -> Unit = {}): Response {
        jobs.entries.removeIf { it.value.job.outcome != null && jobs.size > 100 }
        val followed = Followed(job, more)
        jobs[job.id] = followed
        // Most are over at once: this saves the page a question.
        for (i in 0 until 20) if (job.outcome == null) Thread.sleep(15)
        return report(followed)
    }

    private fun report(followed: Followed): Response = json {
        val job = followed.job
        put("job", job.id)
        put("title", job.title)
        val p = job.progress.value
        put("name", p.name)
        put("bytes", p.bytes)
        put("done", p.bytesDone)
        put("checking", p.checking)
        when (val end = job.outcome) {
            null -> put("end", null as String?)
            is Outcome.Done -> { put("end", "done"); put("count", end.report.done); end.report.failed.firstOrNull()?.let { put("error", "${Paths.name(it.first)} : ${it.second.text}") } }
            is Outcome.Failed -> { put("end", "failed"); put("error", end.trouble.text) }
            Outcome.Cancelled -> { put("end", "failed"); put("error", "Arrêté") }
        }
        followed.more(this)
    }

    private fun JsonArrayBuilder.add(entry: Entry) = addJsonObject { put("n", entry.name); put("d", entry.dir); put("s", entry.size); put("t", entry.time) }

    private fun json(code: Int = 200, build: JsonObjectBuilder.() -> Unit) = text(code, buildJsonObject(build).toString(), JSON, listOf("Cache-Control" to "no-store"))

    private fun find(drive: Drive, root: String, query: String): Response {
        val word = query.trim().lowercase()
        val hits = mutableListOf<Pair<String, Entry>>()
        val end = System.currentTimeMillis() + 15_000
        if (word.isNotEmpty()) drive.walk(root) { path, entry ->
            if (hits.size >= 100 || entry.hidden || System.currentTimeMillis() > end) return@walk false
            if (word in entry.name.lowercase()) hits += path to entry
            true
        }
        return json { putJsonArray("hits") { hits.forEach { (path, e) -> addJsonObject { put("p", path); put("n", e.name); put("d", e.dir); put("s", e.size); put("t", e.time) } } } }
    }

    /** A file, whole or in part: films are read by pieces. */
    fun file(request: Request, drive: Drive, path: String, entry: Entry, download: Boolean): Response {
        if (entry.dir) throw HttpError(400)
        val shown = !download && Kind.of(entry) in setOf(Kind.IMAGE, Kind.VIDEO, Kind.AUDIO, Kind.PDF, Kind.FLASH)
        // Only kinds that cannot run a script in the page are shown; everything else is a download.
        val type = if (shown) TYPES[entry.name.substringAfterLast('.').lowercase()] ?: "application/octet-stream" else "application/octet-stream"
        val headers = mutableListOf(
            "Accept-Ranges" to "bytes", "Last-Modified" to httpDate(entry.time), "Cache-Control" to "private, no-cache",
            "Content-Disposition" to (if (shown) "inline" else "attachment") + "; filename*=UTF-8''" + entry.name.escaped(),
        )
        val size = entry.size
        if (size < 0) return Response(200, type, -1, headers) { out -> drive.read(path).use { it.copyTo(out, 128 * 1024) } }
        val range = request.header("range")?.let { Regex("bytes=(\\d*)-(\\d*)").matchEntire(it.trim()) }
        var first = 0L
        var last = size - 1
        if (range != null && size > 0) {
            val (a, b) = range.destructured
            if (a.isEmpty() && b.isNotEmpty()) first = (size - b.toLong()).coerceAtLeast(0) else if (a.isNotEmpty()) {
                first = a.toLongOrNull() ?: size
                if (b.isNotEmpty()) last = minOf(last, b.toLongOrNull() ?: last)
            }
            if (first > last) return Response(416, null, 0, listOf("Content-Range" to "bytes */$size"))
            headers += "Content-Range" to "bytes $first-$last/$size"
        }
        val length = last - first + 1
        return Response(if (range != null && size > 0) 206 else 200, type, length, headers) { out ->
            drive.read(path, first).use { input ->
                val buffer = ByteArray(128 * 1024)
                var left = length
                while (left > 0) {
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    left -= n
                    used = System.currentTimeMillis()
                }
            }
        }
    }

    /** Several files at once: made while it is sent, without anything stored on the phone. */
    private fun zip(drive: Drive, paths: List<String>): Response {
        val name = if (paths.size == 1) Paths.name(paths[0]) else Paths.name(Paths.parent(paths.firstOrNull() ?: throw HttpError(400))).ifEmpty { drive.name }
        return zip(name, paths.map { Gift(drive, it, drive.stat(it) ?: throw FilesException(Trouble.MISSING)) })
    }

    private fun zip(name: String, items: List<Gift>): Response = Response(200, "application/zip", -1, listOf("Content-Disposition" to "attachment; filename*=UTF-8''" + "$name.zip".escaped())) { out ->
        val zip = ZipOutputStream(object : OutputStream() {
            override fun write(b: Int) = out.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); used = System.currentTimeMillis() }
        }.buffered(64 * 1024))
        fun add(drive: Drive, path: String, entry: Entry, inside: String) {
            val packed = Kind.of(entry) in setOf(Kind.IMAGE, Kind.VIDEO, Kind.AUDIO, Kind.ARCHIVE, Kind.APP)
            zip.setLevel(if (packed) Deflater.NO_COMPRESSION else Deflater.BEST_SPEED)
            zip.putNextEntry(ZipEntry(if (entry.dir) "$inside/" else inside).apply { if (entry.time > 0) time = entry.time })
            if (!entry.dir) drive.read(path).use { it.copyTo(zip, 128 * 1024) }
            zip.closeEntry()
        }
        for (gift in items) {
            add(gift.drive, gift.path, gift.entry, gift.entry.name)
            if (gift.entry.dir) gift.drive.walk(gift.path) { p, e -> add(gift.drive, p, e, gift.entry.name + p.removePrefix(gift.path)); true }
        }
        zip.finish()
        zip.flush()
    }

    private fun readText(drive: Drive, path: String): Response {
        val entry = drive.stat(path) ?: throw FilesException(Trouble.MISSING)
        if (entry.size > TEXT) throw HttpError(413, "Fichier trop gros pour être modifié ici")
        val text = TextFile.of(drive.read(path).use { it.readBytes() }) ?: throw HttpError(400, "Ce fichier ne contient pas du texte")
        return json { put("text", text.text) }
    }

    private fun writeText(request: Request, drive: Drive, path: String): Response {
        canWrite(drive)
        val entry = drive.stat(path) ?: throw FilesException(Trouble.MISSING)
        if (entry.size > TEXT) throw HttpError(413)
        val old = TextFile.of(drive.read(path).use { it.readBytes() }) ?: throw HttpError(400)
        drive.replace(path, old.bytes(request.text(4 * TEXT)) ?: throw HttpError(400, "Un caractère n’existe pas dans l’encodage de ce fichier"))
        host.changed(drive, listOf(path))
        return json {}
    }

    /** Receives a file: under a temporary name, then in its place once complete. */
    private fun upload(request: Request, drive: Drive, path: String): Response {
        canWrite(drive)
        val clash = request["clash"]?.let { name -> Clash.entries.firstOrNull { it.name == name } }
        val name = receive(request, drive, path, clash) ?: return json { put("skipped", true) }
        return json { put("name", name) }
    }

    fun receive(request: Request, drive: Drive, path: String, clash: Clash?): String? {
        val dir = Paths.parent(path)
        Paths.parts(path).forEach { part -> Paths.problem(part)?.let { throw HttpError(400, it) } }
        var made = ""
        Paths.parts(dir).forEach {
            made = Paths.join(made, it)
            val there = drive.stat(made)
            // Two files of one folder may arrive together.
            if (there == null) try { drive.makeDir(made) } catch (e: IOException) { if (drive.stat(made)?.dir != true) throw e } else if (!there.dir) throw FilesException(Trouble.EXISTS)
        }
        var target = path
        val old = drive.stat(path)
        if (old != null) when (clash) {
            null -> throw FilesException(Trouble.EXISTS)
            Clash.SKIP -> return null
            Clash.REPLACE -> if (old.dir) throw FilesException(Trouble.EXISTS)
            Clash.BOTH -> {
                val taken = drive.list(dir).mapTo(HashSet()) { it.name.lowercase() }
                target = Paths.join(dir, Paths.free(Paths.name(path), false) { it.lowercase() in taken })
            }
        }
        val free = drive.space()?.free
        if (free != null && request.length > free) throw FilesException(Trouble.FULL)
        val temp = Paths.join(dir, Transfer.PART + java.lang.Long.toHexString(System.nanoTime()) + ".part")
        try {
            var size = 0L
            val out = drive.write(temp, request.length)
            var whole = false
            try {
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val n = request.body.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    size += n
                    used = System.currentTimeMillis()
                }
                whole = true
            } finally {
                if (whole) out.close() else runCatching { out.close() }
            }
            val written = drive.stat(temp) ?: throw FilesException(Trouble.FAILED)
            if (written.size >= 0 && written.size != size) throw FilesException(Trouble.DIFFERENT)
            request["t"]?.toLongOrNull()?.let { runCatching { drive.setTime(temp, it) } }
            if (drive.stat(target) == null) drive.rename(temp, target) else {
                // The replaced file can still be found in the bin.
                if (drive.hasBin) Bin(drive).put(target) else drive.delete(target)
                drive.rename(temp, target)
            }
        } catch (e: Throwable) {
            runCatching { drive.delete(temp) }
            throw e
        }
        host.changed(drive, listOf(target))
        return Paths.name(target)
    }

    /** What a guest may ask. Null when it is a question for the owner. */
    private fun gift(request: Request): Response? {
        val offered = gifts ?: return null
        return when (request.method + " " + request.path) {
            "GET /api/gift" -> json {
                host.look(this)
                putJsonArray("gifts") { offered.forEach { add(it.entry) } }
            }
            "GET /gift/file" -> offered.getOrNull(request["i"]?.toIntOrNull() ?: -1)?.let { if (it.entry.dir) zip(it.entry.name, listOf(it)) else file(request, it.drive, it.path, it.entry, true) } ?: throw HttpError(404)
            "GET /gift/all" -> if (offered.isEmpty()) throw HttpError(404) else zip("Fichiers", offered)
            "GET /gift/thumb" -> {
                val one = offered.getOrNull(request["i"]?.toIntOrNull() ?: -1) ?: throw HttpError(404)
                val bytes = host.thumb(one.drive, one.path, one.entry) ?: throw HttpError(404)
                Response(200, "image/jpeg", bytes.size.toLong()) { it.write(bytes) }
            }
            "PUT /gift/give" -> {
                val drive = host.drives().first()
                val name = Paths.name(safe(request["n"]))
                json { put("name", receive(request, drive, "$RECEIVED/$name", Clash.BOTH)) }
            }
            else -> null
        }
    }

    companion object {
        const val RECEIVED = "Download/Reçus"
        private const val TEXT = 512 * 1024
        private const val JSON = "application/json; charset=utf-8"
        private val SAFETY = listOf("X-Content-Type-Options" to "nosniff", "Referrer-Policy" to "no-referrer", "X-Frame-Options" to "SAMEORIGIN")
        private val dice = SecureRandom()

        /** The backgrounds of the page, by the name of their file; the first is the usual one. */
        val WALLS = listOf("lagon", "braise", "dunes")
        const val PHOTO = "photo"

        /** How long a computer stays known. */
        const val KEPT = 30 * 86_400_000L

        /** What is kept of a key: enough to know it again, not to use it. */
        fun mark(key: String) = java.security.MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray()).joinToString("") { "%02x".format(it) }

        /** "Chrome, Windows": enough to tell two computers apart. */
        fun browser(agent: String): String {
            val name = listOf("Edg/" to "Edge", "OPR/" to "Opera", "Firefox/" to "Firefox", "Chrome/" to "Chrome", "Safari/" to "Safari").firstOrNull { it.first in agent }?.second ?: "Navigateur"
            val system = listOf("Windows" to "Windows", "Android" to "Android", "iPhone" to "iPhone", "iPad" to "iPad", "Mac OS" to "Mac", "CrOS" to "Chromebook", "Linux" to "Linux").firstOrNull { it.first in agent }?.second
            return listOfNotNull(name, system).joinToString(", ")
        }
        fun random() = ByteArray(24).also(dice::nextBytes).joinToString("") { "%02x".format(it) }
        fun same(a: String, b: String) = java.security.MessageDigest.isEqual(a.encodeToByteArray(), b.encodeToByteArray())

        fun status(trouble: Trouble) = when (trouble) {
            Trouble.MISSING, Trouble.OFFLINE -> 404
            Trouble.DENIED, Trouble.UNSUPPORTED, Trouble.LOGIN -> 403
            Trouble.EXISTS, Trouble.INSIDE, Trouble.SAME -> 409
            Trouble.FULL -> 507
            else -> 500
        }

        val TYPES = mapOf(
            "html" to "text/html; charset=utf-8", "css" to "text/css; charset=utf-8", "js" to "text/javascript; charset=utf-8", "wasm" to "application/wasm", "ttf" to "font/ttf", "svg" to "image/svg+xml",
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp", "gif" to "image/gif", "bmp" to "image/bmp", "avif" to "image/avif", "heic" to "image/heic",
            "mp4" to "video/mp4", "m4v" to "video/mp4", "webm" to "video/webm", "mkv" to "video/x-matroska", "mov" to "video/quicktime", "3gp" to "video/3gpp",
            "mp3" to "audio/mpeg", "flac" to "audio/flac", "ogg" to "audio/ogg", "opus" to "audio/ogg", "m4a" to "audio/mp4", "aac" to "audio/aac", "wav" to "audio/wav",
            "pdf" to "application/pdf", "swf" to "application/x-shockwave-flash",
        )
    }
}
