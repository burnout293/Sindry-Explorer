package io.github.burnout293.explorer.cloud

import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Space
import io.github.burnout293.explorer.files.Trouble
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal val JSON = "application/json; charset=utf-8".toMediaType()
internal val BYTES = "application/octet-stream".toMediaType()
internal fun body(build: JsonObjectBuilder.() -> Unit) = buildJsonObject(build).toString().toRequestBody(JSON)
internal fun time(text: String?): Long = text?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0

/** Google Drive has no paths: only files that know their folder, several of which may share a name. */
class GoogleDrive(override val id: String, override val name: String, private val account: Account, base: String = "https://www.googleapis.com") : Drive {
    private class Node(val id: String, val kind: String, val entry: Entry) {
        /** A document of Google itself has no bytes: it is read in the format of Office. */
        val export = EXPORTS[kind]
    }

    private val files = "$base/drive/v3/files"
    private val uploads = "$base/upload/drive/v3/files"
    private val about = "$base/drive/v3/about"
    private val folders = ConcurrentHashMap<String, String>()

    private fun url(text: String, vararg query: Pair<String, String>): HttpUrl = text.toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    private fun nodes(folder: String, more: String = ""): List<Node> {
        val found = mutableListOf<Node>()
        var page: String? = null
        do {
            val query = mutableListOf("q" to "'$folder' in parents and trashed = false$more", "fields" to "nextPageToken,files($FIELDS)", "pageSize" to "1000")
            page?.let { query += "pageToken" to it }
            val answer = account.json(Request.Builder().url(url(files, *query.toTypedArray())).build())
            (answer["files"] as? JsonArray)?.mapNotNullTo(found, ::node)
            page = answer.text("nextPageToken")
        } while (page != null)
        // Two files of the same name must both be reachable.
        val seen = HashSet<String>()
        return found.sortedBy { it.id }.map { n -> if (seen.add(n.entry.name.lowercase())) n else Node(n.id, n.kind, n.entry.copy(name = Paths.free(n.entry.name, n.entry.dir) { !seen.add(it.lowercase()) })) }
    }

    private fun node(json: JsonElement): Node? {
        val kind = json.text("mimeType").orEmpty()
        val dir = kind == FOLDER
        val export = EXPORTS[kind]
        // Forms, maps and the like only exist on the web.
        if (!dir && export == null && kind.startsWith("application/vnd.google-apps")) return null
        val name = json.text("name").orEmpty().replace('/', '∕').ifBlank { "Sans nom" } + (export?.first ?: "")
        return Node(json.text("id") ?: return null, kind, Entry(name, dir, if (dir) 0 else json.number("size") ?: -1, time(json.text("modifiedTime"))))
    }

    private fun folder(path: String): String {
        if (path.isEmpty()) return "root"
        folders[path]?.let { return it }
        val node = find(path) ?: throw FilesException(Trouble.MISSING)
        if (!node.entry.dir) throw FilesException(Trouble.UNSUPPORTED)
        return node.id.also { folders[path] = it }
    }

    private fun find(path: String): Node? {
        val dir = try { folder(Paths.parent(path)) } catch (e: FilesException) { if (e.trouble == Trouble.MISSING) return null else throw e }
        val name = Paths.name(path)
        val plain = name.replace("\\", "\\\\").replace("'", "\\'")
        // Asking for one name spares the reading of a long folder; a name that was changed for display is only in the whole list.
        return nodes(dir, " and name = '$plain'").firstOrNull { it.entry.name == name } ?: nodes(dir).firstOrNull { it.entry.name == name }
    }

    private fun need(path: String) = find(path) ?: throw FilesException(Trouble.MISSING)
    private fun forget(path: String) = folders.keys.removeAll { Paths.isInside(it, path) }

    override fun list(path: String): List<Entry> = try {
        nodes(folder(path)).map { it.entry }
    } catch (e: FilesException) {
        forget(path)
        throw e
    }

    override fun stat(path: String): Entry? = if (path.isEmpty()) Entry(name, true) else find(path)?.entry

    override fun read(path: String, from: Long): InputStream {
        val node = need(path)
        val address = if (node.export != null) url("$files/${node.id}/export", "mimeType" to node.export.second) else url("$files/${node.id}", "alt" to "media")
        val request = Request.Builder().url(address).header("Accept-Encoding", "identity")
        if (from > 0) request.header("Range", "bytes=$from-")
        val response = account.send(request.build()) { it == 416 }
        if (response.code == 416) return response.close().let { ByteArray(0).inputStream() }
        val stream = response.body.byteStream()
        if (from > 0 && response.code != 206) stream.skipNBytesSafely(from)
        return stream
    }

    override fun write(path: String, size: Long): OutputStream {
        val old = find(path)
        if (old?.export != null) throw FilesException(Trouble.UNSUPPORTED)
        val start = if (old != null) Request.Builder().url(url("$uploads/${old.id}", "uploadType" to "resumable")).patch(body {})
        else Request.Builder().url(url(uploads, "uploadType" to "resumable")).post(body { put("name", Paths.name(path)); putJsonArray("parents") { add(folder(Paths.parent(path))) } })
        if (size >= 0) start.header("X-Upload-Content-Length", "$size")
        val session = account.send(start.build()).use { it.header("Location") } ?: throw FilesException(Trouble.FAILED)
        return object : Pieces(PIECE) {
            override fun piece(bytes: ByteArray, len: Int, at: Long, last: Boolean) {
                val range = if (len == 0) "bytes */$at" else "bytes $at-${at + len - 1}/${if (last) at + len else "*"}"
                account.send(Request.Builder().url(session).header("Content-Range", range).put(bytes.toRequestBody(BYTES, 0, len)).build(), signed = false) { !last && it == 308 }.close()
            }
        }
    }

    override fun makeDir(path: String) {
        if (find(path) != null) throw FilesException(Trouble.EXISTS)
        account.json(Request.Builder().url(files).post(body { put("name", Paths.name(path)); put("mimeType", FOLDER); putJsonArray("parents") { add(folder(Paths.parent(path))) } }).build())
    }

    override fun rename(from: String, to: String) {
        val node = need(from)
        if (find(to) != null && !(Paths.parent(from) == Paths.parent(to) && from.equals(to, true) && from != to)) throw FilesException(Trouble.EXISTS)
        val old = folder(Paths.parent(from))
        val new = folder(Paths.parent(to))
        // The ending was added by Explorer.
        val name = Paths.name(to).let { if (node.export != null) it.removeSuffix(node.export.first) else it }
        val query = if (old == new) emptyArray() else arrayOf("addParents" to new, "removeParents" to old)
        account.json(Request.Builder().url(url("$files/${node.id}", *query)).patch(body { put("name", name) }).build())
        forget(from)
    }

    /** Goes to the bin of Google Drive, where it can be found for 30 days. */
    override fun delete(path: String) {
        account.json(Request.Builder().url("$files/${need(path).id}").patch(body { put("trashed", true) }).build())
        forget(path)
    }

    override fun setTime(path: String, time: Long) {
        account.json(Request.Builder().url("$files/${need(path).id}").patch(body { put("modifiedTime", Instant.ofEpochMilli(time).toString()) }).build())
    }

    override fun space(): Space? = runCatching {
        val quota = account.json(Request.Builder().url(url(about, "fields" to "storageQuota")).build()).obj("storageQuota")
        quota.number("limit")?.let { Space(it, (it - (quota.number("usage") ?: 0)).coerceAtLeast(0)) }
    }.getOrNull()

    private companion object {
        const val FOLDER = "application/vnd.google-apps.folder"
        const val FIELDS = "id,name,mimeType,size,modifiedTime"
        const val PIECE = 8 * 1024 * 1024
        val EXPORTS = mapOf(
            "application/vnd.google-apps.document" to (".docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            "application/vnd.google-apps.spreadsheet" to (".xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            "application/vnd.google-apps.presentation" to (".pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            "application/vnd.google-apps.drawing" to (".png" to "image/png"),
        )
    }
}

internal fun InputStream.skipNBytesSafely(count: Long) {
    var left = count
    while (left > 0) left -= skip(left).takeIf { it > 0 } ?: if (read() < 0) return else 1
}
