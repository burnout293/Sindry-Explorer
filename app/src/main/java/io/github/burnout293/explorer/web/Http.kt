package io.github.burnout293.explorer.web

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket

class Request(val method: String, val path: String, val query: List<Pair<String, String>>, val rawPath: String, val headers: Map<String, String>, val body: InputStream, val from: String, val secure: Boolean = false) {
    operator fun get(name: String): String? = query.firstOrNull { it.first == name }?.second
    fun all(name: String): List<String> = query.filter { it.first == name }.map { it.second }
    fun header(name: String): String? = headers[name.lowercase()]
    val length: Long get() = header("content-length")?.toLongOrNull() ?: -1

    /** For the small bodies of questions; a file is read as a stream. */
    fun text(limit: Int = 1 shl 20): String {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        // Drop by drop, a few words could hold the line for hours.
        val end = System.nanoTime() + 30_000_000_000
        while (true) {
            val n = body.read(buffer)
            if (n < 0) break
            if (System.nanoTime() > end) throw HttpError(400)
            bytes.write(buffer, 0, n)
            if (bytes.size() > limit) throw HttpError(413)
        }
        return bytes.toString("UTF-8")
    }

    fun cookie(name: String): String? = header("cookie")?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')
}

/** [length] is -1 when it is not known before the end; [bytes] is the whole answer, when it is short. */
class Response(val code: Int, val type: String? = null, val length: Long = 0, val headers: List<Pair<String, String>> = emptyList(), val bytes: ByteArray? = null, val write: (OutputStream) -> Unit = {})

/** [wait] tells in how many seconds to come back; -1 for never. */
class HttpError(val code: Int, text: String = "", val wait: Int = 0) : IOException(text)

fun text(code: Int, text: String, type: String = "text/plain; charset=utf-8", headers: List<Pair<String, String>> = emptyList()): Response {
    val bytes = text.encodeToByteArray()
    return Response(code, type, bytes.size.toLong(), headers, bytes) { it.write(bytes) }
}

fun String.escaped(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")
fun String.unescaped(): String = try { URLDecoder.decode(replace("+", "%2B"), "UTF-8") } catch (_: IllegalArgumentException) { throw HttpError(400) }
fun httpDate(time: Long): String = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(time), ZoneOffset.UTC))

/**
 * A small web server: just what a browser and a network drive need, and nothing that listens when it is off.
 * With [tls] everything is encrypted. [allow] refuses a visitor by the way they come.
 */
class HttpServer(private val port: Int, private val tls: SSLContext? = null, private val allow: (Socket) -> Boolean = { true }, private val answer: (Request) -> Response) : Closeable {
    private val socket: ServerSocket = tls?.serverSocketFactory?.createServerSocket() ?: ServerSocket()
    private val crowd = ConcurrentHashMap<String, AtomicInteger>()
    private val open = ConcurrentHashMap.newKeySet<Socket>()
    private val pool = ThreadPoolExecutor(2, 48, 30, TimeUnit.SECONDS, SynchronousQueue()) { run -> Thread(run, "web").apply { isDaemon = true } }

    /** The port really used: the wished one, or another when it is taken. */
    var actual = 0
        private set

    fun start() {
        socket.reuseAddress = true
        try {
            socket.bind(InetSocketAddress(port))
        } catch (_: IOException) {
            socket.bind(InetSocketAddress(0))
        }
        actual = socket.localPort
        (socket as? SSLServerSocket)?.let { s -> s.enabledProtocols = s.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray() }
        Thread({
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: IOException) { break }
                // One device cannot take all the places.
                val from = client.inetAddress.hostAddress.orEmpty()
                val many = crowd.computeIfAbsent(from) { AtomicInteger() }
                if (many.get() >= PER_DEVICE || !allow(client)) {
                    runCatching { client.close() }
                    continue
                }
                many.incrementAndGet()
                try {
                    open += client
                    pool.execute { serve(client) }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    // More visitors than a phone can serve.
                    many.decrementAndGet()
                    open -= client
                    client.close()
                }
            }
        }, "web-door").apply { isDaemon = true }.start()
    }

    override fun close() {
        socket.close()
        open.forEach { runCatching { it.close() } }
        pool.shutdownNow()
    }

    private fun serve(client: Socket) {
        try {
            client.soTimeout = 30_000
            client.tcpNoDelay = true
            val input = BufferedInputStream(client.getInputStream(), 64 * 1024)
            val output = BufferedOutputStream(client.getOutputStream(), 64 * 1024)
            while (!client.isClosed) if (!one(client, input, output)) break
        } catch (_: IOException) {
            // The other side left.
        } catch (_: RuntimeException) {
            // Whatever a visitor sends, only their own line may suffer.
        } finally {
            crowd[client.inetAddress.hostAddress.orEmpty()]?.decrementAndGet()
            open -= client
            runCatching { client.close() }
        }
    }

    /** What the headers of one request may take: characters, and time from the first one. */
    private class Room(var left: Int, var end: Long = 0)

    private fun line(input: InputStream, room: Room): String? {
        val bytes = java.io.ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b < 0) return if (bytes.size() == 0) null else throw EOFException()
            if (room.end == 0L) room.end = System.nanoTime() + 20_000_000_000 else if (room.left and 63 == 0 && System.nanoTime() > room.end) throw EOFException()
            if (b == '\n'.code) break
            if (b != '\r'.code) bytes.write(b)
            if (--room.left < 0) throw HttpError(431)
        }
        return bytes.toString("UTF-8")
    }

    /** False when the line must be closed after this request. */
    private fun one(client: Socket, input: InputStream, output: OutputStream): Boolean {
        val body: Body
        val request: Request
        try {
            val room = Room(64 * 1024)
            val first = line(input, room) ?: return false
            if (first.isEmpty()) return true
            val parts = first.split(' ')
            if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) throw HttpError(400)
            val headers = HashMap<String, String>()
            while (true) {
                val line = line(input, room) ?: throw EOFException()
                if (line.isEmpty()) break
                val at = line.indexOf(':')
                if (at <= 0 || line[0].isWhitespace()) throw HttpError(400)
                headers[line.substring(0, at).trim().lowercase()] = line.substring(at + 1).trim()
            }
            val chunked = headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true
            // Both at once is how requests are smuggled.
            if (chunked && "content-length" in headers) throw HttpError(400)
            val length = headers["content-length"]?.let { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: throw HttpError(400) } ?: 0
            if (headers["expect"]?.lowercase() == "100-continue") {
                output.write("HTTP/1.1 100 Continue\r\n\r\n".encodeToByteArray())
                output.flush()
            }
            body = if (chunked) Chunks(input) else Fixed(input, length)
            var target = parts[1]
            if (target.startsWith("http://")) target = "/" + target.substringAfter("://").substringAfter('/', "")
            val raw = target.substringBefore('?')
            val query = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.map { it.substringBefore('=').unescaped() to it.substringAfter('=', "").unescaped() }
            request = Request(parts[0], raw.unescaped(), query, raw, headers, body, client.inetAddress.hostAddress.orEmpty(), tls != null)
        } catch (e: HttpError) {
            send(output, text(e.code, e.message.orEmpty()), false, false)
            return false
        }
        val response = try {
            answer(request)
        } catch (e: HttpError) {
            text(e.code, e.message.orEmpty())
        } catch (_: RuntimeException) {
            text(500, "")
        }
        // What was not read of the request would be taken for the next one.
        val clean = body.drain()
        val keep = clean && request.header("connection")?.lowercase() != "close"
        send(output, response, request.method == "HEAD", keep)
        return keep
    }

    private fun send(output: OutputStream, response: Response, head: Boolean, keep: Boolean) {
        val chunked = response.length < 0
        val lines = StringBuilder("HTTP/1.1 ${response.code} ${REASONS[response.code] ?: "Status"}\r\n")
        response.type?.let { lines.append("Content-Type: $it\r\n") }
        if (chunked) lines.append("Transfer-Encoding: chunked\r\n") else if (response.code != 304 && response.code != 204) lines.append("Content-Length: ${response.length}\r\n")
        lines.append("Date: ${httpDate(System.currentTimeMillis())}\r\nConnection: ${if (keep) "keep-alive" else "close"}\r\n")
        // A header must stay on its line, whatever the name of a file.
        response.headers.forEach { (name, value) -> lines.append("$name: ${value.filter { it >= ' ' }}\r\n") }
        output.write(lines.append("\r\n").toString().encodeToByteArray())
        if (!head) {
            if (chunked) {
                // The final mark only comes when all went well.
                val chunks = ChunkedOut(output)
                response.write(chunks)
                chunks.end()
            } else {
                val counted = Counted(output, response.length)
                response.write(counted)
                // Too short: only closing the line tells the browser that the file is not whole.
                if (counted.left != 0L) throw SocketException("short")
            }
        }
        output.flush()
    }

    private abstract class Body : InputStream() {
        private val one = ByteArray(1)
        override fun read() = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF

        /** Reads the rest when it is small; false when it is not worth it. */
        fun drain(): Boolean {
            val buffer = ByteArray(8192)
            var left = 5 * 1024 * 1024
            try {
                while (left > 0) {
                    val n = read(buffer)
                    if (n < 0) return true
                    left -= n
                }
            } catch (_: IOException) {
            }
            return false
        }
    }

    private class Fixed(private val input: InputStream, private var left: Long) : Body() {
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left == 0L) return -1
            val n = input.read(b, off, minOf(len.toLong(), left).toInt())
            // Cut before its end: it must not pass for a whole file.
            if (n < 0) throw EOFException()
            left -= n
            return n
        }
    }

    private inner class Chunks(private val input: InputStream) : Body() {
        private var left = 0L
        private var ended = false
        private var first = true

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (ended) return -1
            if (left == 0L) {
                val room = Room(8192)
                if (!first) line(input, room)
                first = false
                left = line(input, room)?.substringBefore(';')?.trim()?.toLongOrNull(16)?.takeIf { it >= 0 } ?: throw EOFException()
                if (left == 0L) {
                    while (!line(input, room).isNullOrEmpty()) Unit
                    ended = true
                    return -1
                }
            }
            val n = input.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw EOFException()
            left -= n
            return n
        }
    }

    private class Counted(private val out: OutputStream, var left: Long) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            // A file that grew since it was announced.
            val n = minOf(len.toLong(), left).toInt()
            out.write(b, off, n)
            left -= n
        }
    }

    private class ChunkedOut(private val out: OutputStream) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len == 0) return
            out.write("${Integer.toHexString(len)}\r\n".encodeToByteArray())
            out.write(b, off, len)
            out.write(END)
        }
        override fun flush() = out.flush()
        fun end() = out.write("0\r\n\r\n".encodeToByteArray())
    }

    private companion object {
        const val PER_DEVICE = 24
        val END = "\r\n".encodeToByteArray()
        val REASONS = mapOf(
            200 to "OK", 201 to "Created", 204 to "No Content", 206 to "Partial Content", 207 to "Multi-Status", 302 to "Found", 304 to "Not Modified", 400 to "Bad Request", 401 to "Unauthorized",
            403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed", 409 to "Conflict", 412 to "Precondition Failed", 413 to "Content Too Large", 422 to "Unprocessable Content", 307 to "Temporary Redirect", 416 to "Range Not Satisfiable", 429 to "Too Many Requests",
            431 to "Request Header Fields Too Large", 500 to "Internal Server Error", 507 to "Insufficient Storage",
        )
    }
}
