package io.github.burnout293.explorer.net

import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Space
import io.github.burnout293.explorer.files.Trouble
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.internal.tls.OkHostnameVerifier
import okio.BufferedSink
import okio.Pipe
import okio.buffer
import org.w3c.dom.Element

/** A NAS, a Nextcloud, or any server of files over the web. */
/** Whether a server answers without encryption where https was expected. It is told nothing but "/". */
fun speaksPlainHttp(host: String, port: Int): Boolean = try {
    Socket().use { s ->
        s.connect(InetSocketAddress(host, port), 5000)
        s.soTimeout = 5000
        s.getOutputStream().write("HEAD / HTTP/1.0\r\n\r\n".encodeToByteArray())
        val start = ByteArray(5)
        var n = 0
        while (n < 5) n += s.getInputStream().read(start, n, 5 - n).takeIf { it > 0 } ?: break
        start.decodeToString() == "HTTP/"
    }
} catch (_: IOException) {
    false
}

class DavDrive(private val server: Server, password: String) : Drive, Closeable {
    override val id = server.driveId
    override val name = server.name
    private val trust = Trust(server.print)
    private val client = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS)
        .sslSocketFactory(trust.sockets, trust)
        // A certificate accepted by hand is known by its fingerprint: its name does not matter.
        .hostnameVerifier { host, session -> server.print.isNotEmpty() && Trust.of(session.peerCertificates[0].encoded) == server.print || OkHostnameVerifier.verify(host, session) }
        .build()
    private val login = if (server.user.isEmpty()) null else Credentials.basic(server.user, password, Charsets.UTF_8)
    private val base: HttpUrl = HttpUrl.Builder().scheme(if (server.secure) "https" else "http").host(server.host).port(server.port)
        .apply { Paths.parts(server.path).forEach(::addPathSegment) }.build()

    private fun url(path: String, dir: Boolean = false): HttpUrl = base.newBuilder().apply {
        Paths.parts(path).forEach(::addPathSegment)
        if (dir) addPathSegment("")
    }.build()

    private fun request(url: HttpUrl) = Request.Builder().url(url).apply { if (login != null) header("Authorization", login) }

    private fun send(request: Request): Response {
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw if (Trust.reason(e) is ChangedServer) changed(e) else e
        }
        if (!response.isSuccessful) {
            response.close()
            throw failure(response.code)
        }
        return response
    }

    private fun failure(code: Int) = FilesException(
        when (code) {
            401 -> Trouble.LOGIN
            403, 423 -> Trouble.DENIED
            404, 409, 410 -> Trouble.MISSING
            405, 412 -> Trouble.EXISTS
            413, 507 -> Trouble.FULL
            502, 503, 504 -> Trouble.OFFLINE
            else -> Trouble.FAILED
        },
    )

    private class Found(val path: String, val entry: Entry, val props: Element?)

    private fun ask(path: String, depth: Int, dir: Boolean, props: String = "<D:resourcetype/><D:getcontentlength/><D:getlastmodified/>"): List<Found> {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><D:propfind xmlns:D=\"DAV:\"><D:prop>$props</D:prop></D:propfind>".toRequestBody("application/xml; charset=utf-8".toMediaType())
        return send(request(url(path, dir)).method("PROPFIND", body).header("Depth", "$depth").build()).use { response ->
            if (response.code != 207) throw FilesException(Trouble.UNSUPPORTED, null, "Ce serveur ne parle pas WebDAV à cette adresse")
            read(response.body.byteStream())
        }
    }

    private fun read(input: InputStream): List<Found> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // Nothing may be fetched because an answer asks for it.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isExpandEntityReferences = false
        }
        val root = try { factory.newDocumentBuilder().parse(input).documentElement } catch (e: org.xml.sax.SAXException) { throw FilesException(Trouble.UNSUPPORTED, e) }
        return root.all("response").mapNotNull { response ->
            val href = response.all("href").firstOrNull()?.textContent?.trim() ?: return@mapNotNull null
            val raw = if ("://" in href) href.substringAfter("://").substringAfter('/', "") else href
            // "+" is a plus in a path, unlike in a form.
            val path = try { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") } catch (_: IllegalArgumentException) { raw }.trim('/')
            val props = response.all("propstat").firstOrNull { " 200" in it.all("status").firstOrNull()?.textContent.orEmpty() }
            val dir = props?.all("collection")?.isNotEmpty() == true
            val time = props?.all("getlastmodified")?.firstOrNull()?.textContent?.let { runCatching { ZonedDateTime.parse(it.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() } ?: 0
            Found(path, Entry(Paths.name(path), dir, if (dir) 0 else props?.all("getcontentlength")?.firstOrNull()?.textContent?.trim()?.toLongOrNull() ?: -1, time), props)
        }
    }

    private fun Element.all(name: String): List<Element> = getElementsByTagNameNS("DAV:", name).let { list -> (0 until list.length).map { list.item(it) as Element } }

    override fun list(path: String): List<Entry> {
        val own = url(path).pathSegments.filter { it.isNotEmpty() }.size
        // The folder itself is in the answer.
        return ask(path, 1, true).filter { Paths.parts(it.path).size == own + 1 }.map { it.entry }
    }

    override fun stat(path: String): Entry? = try {
        ask(path, 0, false).firstOrNull()?.entry?.copy(name = Paths.name(path).ifEmpty { name })
    } catch (e: FilesException) {
        if (e.trouble == Trouble.MISSING) null else throw e
    }

    override fun read(path: String, from: Long): InputStream {
        val request = request(url(path)).header("Accept-Encoding", "identity")
        if (from > 0) request.header("Range", "bytes=$from-")
        val response = send(request.build())
        val stream = response.body.byteStream()
        if (from > 0 && response.code != 206) {
            // This server always starts at the beginning.
            var left = from
            while (left > 0) left -= stream.skip(left).takeIf { it > 0 } ?: if (stream.read() < 0) break else 1
        }
        return stream
    }

    override fun write(path: String, size: Long): OutputStream {
        // The request reads from one end while the copy writes at the other.
        val pipe = Pipe(512 * 1024)
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = size
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                pipe.source.buffer().use { sink.writeAll(it) }
            }
        }
        var wrong: Throwable? = null
        val call = client.newCall(request(url(path)).put(body).build())
        val thread = Thread {
            try {
                call.execute().use { if (!it.isSuccessful) wrong = failure(it.code) }
            } catch (e: Throwable) {
                wrong = e
            }
            pipe.cancel()
        }.apply { start() }
        val sink = pipe.sink.buffer()
        return object : OutputStream() {
            private var closed = false
            private var sent = 0L
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                try {
                    sink.write(b, off, len)
                    sent += len
                } catch (e: IOException) {
                    thread.join(5000)
                    throw wrong as? IOException ?: e
                }
            }
            override fun close() {
                if (closed) return
                closed = true
                // Closed too early, after a failure or a stop: the server must not take it for a whole file.
                if (size >= 0 && sent < size) call.cancel()
                try {
                    sink.close()
                } catch (e: IOException) {
                    if (wrong == null) wrong = e
                }
                thread.join()
                if (size >= 0 && sent < size) sweep(path)
                wrong?.let { throw it as? IOException ?: IOException(it) }
            }
        }
    }

    /** Some servers keep what they received of a stopped upload, and only write it a moment later. */
    private fun sweep(path: String) = repeat(5) {
        if (runCatching { stat(path) != null && true.also { delete(path) } }.getOrDefault(false)) return
        Thread.sleep(200)
    }

    override fun makeDir(path: String) {
        // Some servers say yes even when it is already there.
        if (stat(path) != null) throw FilesException(Trouble.EXISTS)
        send(request(url(path, true)).method("MKCOL", null).build()).close()
    }

    override fun rename(from: String, to: String) {
        val dir = (stat(from) ?: throw FilesException(Trouble.MISSING)).dir
        if (stat(to) != null) throw FilesException(Trouble.EXISTS)
        send(request(url(from, dir)).method("MOVE", null).header("Destination", url(to, dir).toString()).header("Overwrite", "F").build()).close()
    }

    override fun delete(path: String) {
        require(path.isNotEmpty())
        val dir = (stat(path) ?: throw FilesException(Trouble.MISSING)).dir
        // The server would delete a folder with all it holds.
        if (dir && list(path).isNotEmpty()) throw FilesException(Trouble.DENIED)
        send(request(url(path, dir)).delete().build()).close()
    }

    override fun space(): Space? {
        val props = ask("", 0, true, "<D:quota-available-bytes/><D:quota-used-bytes/>").firstOrNull()?.props ?: return null
        fun number(name: String) = props.all(name).firstOrNull()?.textContent?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
        val free = number("quota-available-bytes") ?: return null
        return Space(free + (number("quota-used-bytes") ?: 0), free)
    }

    override fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}
