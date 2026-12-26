package io.github.burnout293.explorer.cloud

import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Space
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.web.escaped
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class OneDrive(override val id: String, override val name: String, private val account: Account, private val base: String = "https://graph.microsoft.com/v1.0") : Drive {
    /** An item by its path; what is asked of it follows [tail]. */
    private fun at(path: String, tail: String = ""): String {
        val steps = Paths.parts(path).joinToString("/") { it.escaped() }
        return "$base/me/drive/root" + if (steps.isEmpty()) if (tail.isEmpty()) "" else "/$tail" else ":/$steps" + if (tail.isEmpty()) "" else ":/$tail"
    }

    private fun entry(json: JsonElement): Entry {
        val dir = json.obj("folder") != null || json.obj("remoteItem").obj("folder") != null
        val time = time(json.obj("fileSystemInfo").text("lastModifiedDateTime") ?: json.text("lastModifiedDateTime"))
        return Entry(json.text("name").orEmpty(), dir, if (dir) 0 else json.number("size") ?: -1, time)
    }

    override fun list(path: String): List<Entry> {
        val found = mutableListOf<Entry>()
        var next: String? = at(path, "children") + "?\$top=500"
        while (next != null) {
            // The pages that follow come from the service itself: never send the pass elsewhere.
            if (!next.startsWith(base.substringBefore("/v1.0"))) break
            val answer = account.json(Request.Builder().url(next).build())
            (answer["value"] as? JsonArray)?.mapTo(found, ::entry)
            next = answer.text("@odata.nextLink")
        }
        return found
    }

    override fun stat(path: String): Entry? = if (path.isEmpty()) Entry(name, true) else try {
        entry(account.json(Request.Builder().url(at(path)).build()))
    } catch (e: FilesException) {
        if (e.trouble == Trouble.MISSING) null else throw e
    }

    override fun read(path: String, from: Long): InputStream {
        val request = Request.Builder().url(at(path, "content")).header("Accept-Encoding", "identity")
        if (from > 0) request.header("Range", "bytes=$from-")
        val response = account.send(request.build()) { it == 416 }
        if (response.code == 416) return response.close().let { ByteArray(0).inputStream() }
        val stream = response.body.byteStream()
        if (from > 0 && response.code != 206) stream.skipNBytesSafely(from)
        return stream
    }

    override fun write(path: String, size: Long): OutputStream = object : Pieces(PIECE) {
        private var session: String? = null

        override fun piece(bytes: ByteArray, len: Int, at: Long, last: Boolean) {
            val content = bytes.toRequestBody(BYTES, 0, len)
            if (last && at == 0L) return account.send(Request.Builder().url(at(path, "content") + "?@microsoft.graph.conflictBehavior=replace").put(content).build()).close()
            // OneDrive wants the whole size before the first piece.
            if (size < 0) throw FilesException(Trouble.UNSUPPORTED, detail = "OneDrive refuse un gros fichier dont la taille n’est pas connue d’avance")
            val address = session ?: account.json(Request.Builder().url(at(path, "createUploadSession")).post(body { putJsonObject("item") { put("@microsoft.graph.conflictBehavior", "replace") } }).build()).text("uploadUrl")?.also { session = it } ?: throw FilesException(Trouble.FAILED)
            // An early end leaves a session that OneDrive forgets by itself.
            if (last && at + len != size) return account.send(Request.Builder().url(address).delete().build(), signed = false) { true }.close()
            if (len > 0) account.send(Request.Builder().url(address).header("Content-Range", "bytes $at-${at + len - 1}/$size").put(content).build(), signed = false).close()
        }
    }

    override fun makeDir(path: String) {
        account.json(Request.Builder().url(at(Paths.parent(path), "children")).post(body { put("name", Paths.name(path)); put("folder", JsonObject(emptyMap())); put("@microsoft.graph.conflictBehavior", "fail") }).build())
    }

    override fun rename(from: String, to: String) {
        val change = buildJsonObject {
            put("name", Paths.name(to))
            put("@microsoft.graph.conflictBehavior", "fail")
            if (Paths.parent(from) != Paths.parent(to)) putJsonObject("parentReference") { put("path", "/drive/root:" + Paths.parts(Paths.parent(to)).joinToString("") { "/" + it.escaped() }) }
        }
        account.json(Request.Builder().url(at(from)).patch(change.toString().toRequestBody(JSON)).build())
    }

    /** Goes to the bin of OneDrive. */
    override fun delete(path: String) = account.send(Request.Builder().url(at(path)).delete().build()).close()

    override fun setTime(path: String, time: Long) {
        account.json(Request.Builder().url(at(path)).patch(body { putJsonObject("fileSystemInfo") { put("lastModifiedDateTime", Instant.ofEpochMilli(time).toString()) } }).build())
    }

    override fun space(): Space? = runCatching {
        val quota = account.json(Request.Builder().url("$base/me/drive").build()).obj("quota")
        Space(quota.number("total")!!, quota.number("remaining")!!)
    }.getOrNull()

    private companion object {
        /** A multiple of 320 KiB, as OneDrive demands. */
        const val PIECE = 24 * 320 * 1024
    }
}
