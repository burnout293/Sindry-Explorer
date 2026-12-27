package io.github.burnout293.explorer.update

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts that need no Android; the rest is tried on a phone. */
class UpdateTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val file = File.createTempFile("update", ".apk")
    private val bytes = ByteArray(100_000) { (it % 251).toByte() }
    private var sent = bytes.size
    private var moved = "https://objects.example.org/moved"
    private val agents = mutableSetOf<String>()
    private val github = Github("SindryExplorer") { URL("http://127.0.0.1:${server.address.port}/" + it.removePrefix("https://")).openConnection() as HttpURLConnection }

    init {
        server.createContext("/") { exchange ->
            agents += exchange.requestHeaders.getFirst("User-Agent")
            if (exchange.requestURI.path.endsWith("/moved")) {
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.write(bytes, 0, sent)
            } else if (exchange.requestURI.path.endsWith("/latest")) exchange.sendResponseHeaders(404, -1) else {
                exchange.responseHeaders.add("Location", moved)
                exchange.sendResponseHeaders(302, -1)
            }
            exchange.close()
        }
        server.start()
    }

    @After fun close() {
        server.stop(0)
        file.delete()
    }

    private fun release(size: Int = bytes.size) = Release("9.0", "", "https://github.com/a/b/releases/download/v9/x.apk", size.toLong(), null)

    @Test fun versions_are_compared_by_numbers() {
        for ((new, old) in listOf("1.10.0" to "1.9.0", "1.3.1" to "1.3.0", "2.0" to "1.9.9")) {
            assertTrue(Release.newer(new, old))
            assertFalse(Release.newer(old, new))
        }
        for (same in listOf("1.3.0", "1.3", "1.4.0-beta", "")) assertFalse(same, Release.newer(same, "1.3.0"))
    }

    @Test fun the_file_is_followed_where_github_keeps_it() {
        github.download(release(), file) { }
        assertArrayEquals(bytes, file.readBytes())
        assertEquals("nothing about the phone", setOf("SindryExplorer"), agents)
        assertEquals(404, assertThrows(Github.Refused::class.java) { github.latest("a/b") }.code)
    }

    @Test fun a_cut_a_longer_file_or_plain_http_are_errors() {
        assertThrows(Github.TooLong::class.java) { github.download(release(bytes.size - 1), file) { } }
        sent = 5000
        assertThrows(IOException::class.java) { github.download(release(), file) { } }
        moved = "http://objects.example.org/moved"
        assertThrows(IOException::class.java) { github.download(release(), file) { } }
    }
}
