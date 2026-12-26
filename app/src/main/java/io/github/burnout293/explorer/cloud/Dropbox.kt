package io.github.burnout293.explorer.cloud

import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Space
import io.github.burnout293.explorer.files.Trouble
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class Dropbox(override val id: String, override val name: String, private val account: Account, private val api: String = "https://api.dropboxapi.com", private val content: String = "https://content.dropboxapi.com") : Drive {
    private fun full(path: String) = if (path.isEmpty()) "" else "/$path"
    private fun ask(what: String, build: JsonObjectBuilder.() -> Unit): JsonObject = account.json(Request.Builder().url("$api/2/$what").post(body(build)).build())

    /** Its headers only carry plain letters. */
    private fun plain(json: JsonObject) = json.toString().map { if (it.code > 126) "\\u%04x".format(it.code) else it.toString() }.joinToString("")

    private fun entry(json: JsonElement): Entry {
        val dir = json.text(".tag") == "folder"
        return Entry(json.text("name").orEmpty(), dir, if (dir) 0 else json.number("size") ?: -1, time(json.text("client_modified")))
    }

    override fun list(path: String): List<Entry> {
        val found = mutableListOf<Entry>()
        var answer = ask("files/list_folder") { put("path", full(path)) }
        while (true) {
            (answer["entries"] as? JsonArray)?.filter { it.text(".tag") != "deleted" }?.mapTo(found, ::entry)
            if (answer["has_more"]?.jsonPrimitive?.booleanOrNull != true) return found
            val cursor = answer.text("cursor").orEmpty()
            answer = ask("files/list_folder/continue") { put("cursor", cursor) }
        }
    }

    override fun stat(path: String): Entry? = if (path.isEmpty()) Entry(name, true) else try {
        entry(ask("files/get_metadata") { put("path", full(path)) })
    } catch (e: FilesException) {
        if (e.trouble == Trouble.MISSING) null else throw e
    }

    override fun read(path: String, from: Long): InputStream {
        val request = Request.Builder().url("$content/2/files/download").header("Dropbox-API-Arg", plain(buildJsonObject { put("path", full(path)) })).header("Accept-Encoding", "identity").post(ByteArray(0).toRequestBody(null))
        if (from > 0) request.header("Range", "bytes=$from-")
        val response = account.send(request.build()) { it == 416 }
        if (response.code == 416) return response.close().let { ByteArray(0).inputStream() }
        val stream = response.body.byteStream()
        if (from > 0 && response.code != 206) stream.skipNBytesSafely(from)
        return stream
    }

    override fun write(path: String, size: Long): OutputStream = object : Pieces(PIECE) {
        private var session = ""

        private fun send(what: String, arg: JsonObject, bytes: ByteArray, len: Int) =
            account.json(Request.Builder().url("$content/2/files/$what").header("Dropbox-API-Arg", plain(arg)).post(bytes.toRequestBody(BYTES, 0, len)).build())

        private fun JsonObjectBuilder.target() {
            put("path", full(path))
            put("mode", "overwrite")
            put("mute", true)
        }

        override fun piece(bytes: ByteArray, len: Int, at: Long, last: Boolean) {
            when {
                last && at == 0L -> send("upload", buildJsonObject { target() }, bytes, len)
                at == 0L -> session = send("upload_session/start", buildJsonObject { put("close", false) }, bytes, len).text("session_id") ?: throw FilesException(Trouble.FAILED)
                last -> send("upload_session/finish", buildJsonObject { putJsonObject("cursor") { put("session_id", session); put("offset", at) }; putJsonObject("commit") { target() } }, bytes, len)
                else -> send("upload_session/append_v2", buildJsonObject { putJsonObject("cursor") { put("session_id", session); put("offset", at) }; put("close", false) }, bytes, len)
            }
        }
    }

    override fun makeDir(path: String) {
        ask("files/create_folder_v2") { put("path", full(path)); put("autorename", false) }
    }

    override fun rename(from: String, to: String) {
        ask("files/move_v2") { put("from_path", full(from)); put("to_path", full(to)); put("autorename", false) }
    }

    /** Dropbox keeps deleted files for 30 days. */
    override fun delete(path: String) {
        ask("files/delete_v2") { put("path", full(path)) }
    }

    override fun space(): Space? = runCatching {
        val answer = account.json(Request.Builder().url("$api/2/users/get_space_usage").post("null".toRequestBody(JSON)).build())
        val total = answer.obj("allocation").number("allocated")!!
        Space(total, (total - (answer.number("used") ?: 0)).coerceAtLeast(0))
    }.getOrNull()

    private companion object {
        const val PIECE = 8 * 1024 * 1024
    }
}
