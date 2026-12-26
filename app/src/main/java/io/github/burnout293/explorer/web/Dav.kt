package io.github.burnout293.explorer.web

import io.github.burnout293.explorer.files.Bin
import io.github.burnout293.explorer.files.Clash
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Transfer
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.deleteTree
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** The files of the phone as a network drive, for the file explorer of Windows, macOS or Linux. */
class Dav(private val site: Site, private val host: Host, private val clock: () -> Long) {
    /** Questions put to the visitors: each answer to one is good once, so that a copied one opens nothing. */
    private class Nonce(val until: Long) { val used = HashSet<Int>() }
    private val nonces = ConcurrentHashMap<String, Nonce>()

    private fun ask(stale: Boolean, request: Request): Response {
        nonces.entries.removeIf { it.value.until < clock() }
        // Somebody who only asks for questions must not fill the memory.
        if (nonces.size > 500) nonces.clear()
        val nonce = Site.random()
        nonces[nonce] = Nonce(clock() + 5 * 60_000)
        val digest = "Digest realm=\"$REALM\", nonce=\"$nonce\", algorithm=MD5, qop=\"auth\"" + if (stale) ", stale=true" else ""
        // Basic sends the password itself: only inside an encrypted line.
        return Response(401, null, 0, listOf("WWW-Authenticate" to digest) + if (request.secure) listOf("WWW-Authenticate" to "Basic realm=\"$REALM\", charset=\"UTF-8\"") else emptyList())
    }

    /** Where a path leads: nowhere for the first level, which lists the drives. */
    private class Spot(val drive: Drive?, val path: String)

    fun answer(request: Request): Response {
        if (request.method == "OPTIONS") return Response(200, null, 0, listOf("DAV" to "1, 2", "MS-Author-Via" to "DAV", "Allow" to "OPTIONS, GET, HEAD, PUT, DELETE, PROPFIND, PROPPATCH, MKCOL, COPY, MOVE, LOCK, UNLOCK"))
        site.davCheck(request)
        signed(request)?.let { stale -> return ask(stale, request) }
        val spot = spot(request.path)
        return when (request.method) {
            "PROPFIND" -> list(request, spot)
            "GET", "HEAD" -> site.file(request, spot.real(), spot.path, spot.real().stat(spot.path) ?: throw HttpError(404), true)
            "PUT" -> {
                val drive = spot.writable()
                val old = drive.stat(spot.path)
                // Windows first creates an empty file, then sends the full one: the empty one is not worth the bin.
                if (old != null && !old.dir && old.size == 0L) drive.delete(spot.path)
                site.receive(request, drive, spot.path, Clash.REPLACE)
                Response(if (old == null) 201 else 204)
            }
            "MKCOL" -> {
                val drive = spot.writable()
                if (drive.stat(spot.path) != null) throw HttpError(405)
                Paths.problem(Paths.name(spot.path))?.let { throw HttpError(400, it) }
                drive.makeDir(spot.path)
                host.changed(drive, listOf(spot.path))
                Response(201)
            }
            "DELETE" -> {
                val drive = spot.writable()
                val entry = drive.stat(spot.path) ?: throw HttpError(404)
                if (!drive.hasBin) drive.deleteTree(spot.path) else if (entry.dir || entry.size > 0) Bin(drive).put(spot.path) else drive.delete(spot.path)
                host.changed(drive, listOf(spot.path))
                Response(204)
            }
            "MOVE", "COPY" -> send(request, spot)
            "LOCK" -> {
                // Windows only writes after it has a lock; nobody else is there to be kept out.
                val token = "opaquelocktoken:" + Site.random()
                val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><D:prop xmlns:D=\"DAV:\"><D:lockdiscovery><D:activelock><D:locktype><D:write/></D:locktype><D:lockscope><D:exclusive/></D:lockscope><D:depth>0</D:depth><D:timeout>Second-3600</D:timeout><D:locktoken><D:href>$token</D:href></D:locktoken></D:activelock></D:lockdiscovery></D:prop>"
                site.canWrite(spot.real())
                text(200, body, XML, listOf("Lock-Token" to "<$token>"))
            }
            "UNLOCK" -> Response(204)
            "PROPPATCH" -> {
                site.canWrite(spot.real())
                text(207, "<?xml version=\"1.0\" encoding=\"utf-8\"?><D:multistatus xmlns:D=\"DAV:\"><D:response><D:href>${xml(request.rawPath)}</D:href><D:propstat><D:prop/><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>", XML)
            }
            else -> throw HttpError(405)
        }
    }

    private fun spot(path: String): Spot {
        val parts = Paths.parts(Paths.clean(path) ?: throw HttpError(400)).drop(1)
        if (parts.isEmpty()) return Spot(null, "")
        if (parts.getOrNull(1) == Bin.FOLDER) throw HttpError(404)
        return Spot(host.drives().firstOrNull { Paths.name(it.name) == parts[0] } ?: throw HttpError(404), parts.drop(1).joinToString("/"))
    }

    private fun Spot.real() = drive ?: throw HttpError(403)
    private fun Spot.writable(): Drive = real().also { if (path.isEmpty()) throw HttpError(403); site.canWrite(it) }

    private fun list(request: Request, spot: Spot): Response {
        val deep = request.header("depth") != "0"
        val base = "/dav" + (spot.drive?.let { "/" + it.name.escaped() } ?: "") + Paths.parts(spot.path).joinToString("") { "/" + it.escaped() }
        val out = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?><D:multistatus xmlns:D=\"DAV:\">")
        fun add(href: String, entry: Entry, drive: Drive?) {
            out.append("<D:response><D:href>${xml(href + if (entry.dir) "/" else "")}</D:href><D:propstat><D:prop><D:displayname>${xml(entry.name)}</D:displayname>")
            if (entry.dir) out.append("<D:resourcetype><D:collection/></D:resourcetype>") else {
                out.append("<D:resourcetype/><D:getcontenttype>application/octet-stream</D:getcontenttype>")
                if (entry.size >= 0) out.append("<D:getcontentlength>${entry.size}</D:getcontentlength>")
            }
            if (entry.time > 0) out.append("<D:getlastmodified>${httpDate(entry.time)}</D:getlastmodified>")
            drive?.space()?.let { out.append("<D:quota-available-bytes>${it.free}</D:quota-available-bytes><D:quota-used-bytes>${it.total - it.free}</D:quota-used-bytes>") }
            out.append("<D:supportedlock><D:lockentry><D:lockscope><D:exclusive/></D:lockscope><D:locktype><D:write/></D:locktype></D:lockentry></D:supportedlock></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")
        }
        if (spot.drive == null) {
            add(base, Entry("Sindry Explorer", true), null)
            if (deep) host.drives().forEach { add("$base/${it.name.escaped()}", Entry(it.name, true), null) }
        } else {
            val own = spot.drive.stat(spot.path) ?: throw HttpError(404)
            add(base, own.copy(name = Paths.name(spot.path).ifEmpty { spot.drive.name }), if (own.dir) spot.drive else null)
            if (deep && own.dir) spot.drive.list(spot.path).forEach { add("$base/${it.name.escaped()}", it, null) }
        }
        return text(207, out.append("</D:multistatus>").toString(), XML)
    }

    private fun send(request: Request, spot: Spot): Response {
        val move = request.method == "MOVE"
        val from = if (move) spot.writable() else spot.real()
        val raw = request.header("destination") ?: throw HttpError(400)
        val target = spot((if ("://" in raw) "/" + raw.substringAfter("://").substringAfter('/', "") else raw).unescaped())
        val to = target.writable()
        if (target.path == spot.path && to === from) throw HttpError(403)
        if (from === to && Paths.isInside(target.path, spot.path)) throw HttpError(409)
        if (from.stat(spot.path) == null) throw HttpError(404)
        Paths.problem(Paths.name(target.path))?.let { throw HttpError(400, it) }
        val old = to.stat(target.path)
        // Changing only the case of a name finds the file itself.
        val self = old != null && from === to && target.path.equals(spot.path, true) && from.list(Paths.parent(spot.path)).none { it.name == Paths.name(target.path) }
        if (old != null && !self) {
            if (request.header("overwrite")?.uppercase() == "F") throw HttpError(412)
            if (to.hasBin) Bin(to).put(target.path) else to.deleteTree(target.path)
        }
        if (move && from === to) from.rename(spot.path, target.path) else {
            // Under its own name in a side folder, then renamed: the destination name may be another one.
            val dir = Paths.parent(target.path)
            val side = Paths.join(dir, Transfer.PART + java.lang.Long.toHexString(System.nanoTime()))
            to.makeDir(side)
            try {
                val report = Transfer(from, listOf(spot.path), to, side, move).run()
                report.failed.firstOrNull()?.let { throw FilesException(it.second) }
                to.rename(Paths.join(side, Paths.name(spot.path)), target.path)
                to.delete(side)
            } catch (e: Exception) {
                // For a move, what is in the side folder may be the only copy left.
                if (!move) runCatching { to.deleteTree(side) }
                throw e
            }
        }
        host.changed(from, listOf(spot.path))
        host.changed(to, listOf(target.path))
        return Response(if (old == null || self) 201 else 204)
    }

    /** Null when it is well signed; true when only the question is too old. Digest for Windows, Basic for the others. */
    private fun signed(request: Request): Boolean? {
        fun attempt(right: (String) -> Boolean) = if (site.davAttempt(request, right)) null else false
        val given = request.header("authorization") ?: return false
        if (given.startsWith("Basic ", true)) {
            if (!request.secure) return false
            val pair = try { String(java.util.Base64.getDecoder().decode(given.substring(6).trim())) } catch (_: IllegalArgumentException) { return false }
            return attempt { Site.same(pair.substringAfter(':'), it) }
        }
        if (!given.startsWith("Digest ", true)) return false
        val parts = Regex("(\\w+)=(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([^\\s,]+))").findAll(given.substring(7)).associate { it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] } }
        // An answer to an older question: asked again, without counting a mistake.
        val nonce = parts["nonce"].orEmpty()
        val asked = nonces[nonce]?.takeIf { it.until > clock() } ?: return true
        val turn = parts["nc"]?.toIntOrNull(16)
        if (parts["qop"] != "auth" || turn == null) return false
        // Signed for something else than what is asked.
        val uri = parts["uri"].orEmpty()
        if ((if ("://" in uri) "/" + uri.substringAfter("://").substringAfter('/', "") else uri).substringBefore('?').unescaped() != request.path) return false
        synchronized(asked) { if (turn in asked.used) return true }
        val user = parts["username"].orEmpty().replace("\\\\", "\\")
        val b = md5("${request.method}:${parts["uri"]}")
        return attempt { code ->
            val a = md5("$user:$REALM:$code")
            Site.same(parts["response"].orEmpty(), md5("$a:$nonce:${parts["nc"]}:${parts["cnonce"]}:auth:$b")) && synchronized(asked) { asked.used.add(turn) }
        }
    }

    private fun md5(text: String) = MessageDigest.getInstance("MD5").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }
    private fun xml(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").filter { it >= ' ' }

    private companion object {
        const val REALM = "Sindry Explorer"
        const val XML = "application/xml; charset=utf-8"
    }
}
