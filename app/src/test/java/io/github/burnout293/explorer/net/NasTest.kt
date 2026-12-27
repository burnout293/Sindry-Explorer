package io.github.burnout293.explorer.net

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.ServerSocket
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NasTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val port get() = server.address.port
    private var knocks = 0
    private var code = 207

    @After fun close() = server.stop(0)

    private fun files() {
        server.createContext("/") { exchange ->
            knocks++
            val body = """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:"><D:response><D:href>/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>""".encodeToByteArray()
            exchange.sendResponseHeaders(code, body.size.toLong())
            exchange.responseBody.write(body)
            exchange.close()
        }
        server.start()
    }

    private fun shut() = ServerSocket(0).use { it.localPort }
    private fun plain(port: Int) = Way(Protocol.DAV, port, false)
    private fun attempt(vararg ways: Way) = attempt(ways.toList(), "mot", { Server("1", it.protocol, "n", "127.0.0.1", it.port, "moi", "", it.path, it.secure) })

    @Test fun addresses_as_people_write_them() {
        assertEquals(Address("", "nas.exemple.fr", null, ""), Address.of(" nas.exemple.fr/ "))
        assertEquals(Address("https", "cloud.exemple.fr", 8443, "nextcloud/index.php"), Address.of("https://cloud.exemple.fr:8443/nextcloud/index.php?a=b"))
        assertEquals(Address("https", "h", null, ""), Address.of("https://moi:secret@h"))
        for (bad in listOf("", "deux mots", "h:99999", "http://")) assertNull(bad, Address.of(bad))
    }

    @Test fun nothing_is_sent_in_clear_unless_asked() {
        for (brand in Brand.entries) assertTrue(brand.ways.none { !it.secure && (it.protocol == Protocol.DAV || it.protocol == Protocol.FTP) })
        assertEquals(listOf(Way(Protocol.DAV, 5006, true, "home"), Way(Protocol.DAV, 443, true, "home")), Brand.SYNOLOGY.ways(Address("", "h", null, "home")).take(2))
        assertEquals(listOf(Way(Protocol.DAV, 80, false, "dav")), Brand.OTHER.ways(Address("http", "h", null, "dav")))
        assertEquals(listOf(Way(Protocol.DAV, 443, true)), Brand.OTHER.ways(Address("https", "h", null, "")))
        assertTrue(Brand.SYNOLOGY.ways(Address("", "h", 15006, "")).all { it.port == 15006 })
    }

    @Test fun goes_on_until_a_way_opens() {
        files()
        val seen = attempt(Way(Protocol.DAV, shut()), plain(port))
        assertEquals(port, (seen as Tried.In).server.port)
    }

    @Test fun a_wrong_password_is_tried_once() {
        code = 401
        files()
        assertEquals("Nom d’utilisateur ou mot de passe refusé", (attempt(plain(port), plain(port), plain(port)) as Tried.No).why)
        assertEquals(1, knocks)
    }

    @Test fun nobody_there() = assertTrue((attempt(plain(shut())) as Tried.No).why.startsWith("Aucune réponse"))

    @Test fun nextcloud_signs_in_through_the_browser() {
        var agreed = false
        server.createContext("/nc/index.php/login/v2") { exchange ->
            // As behind a proxy that Nextcloud does not know about.
            val body = """{"poll":{"token":"jeton","endpoint":"http://interne/nc/login/v2/poll"},"login":"http://interne/nc/login/v2/flow/abc"}""".encodeToByteArray()
            exchange.sendResponseHeaders(if (exchange.requestMethod == "POST") 200 else 405, body.size.toLong())
            exchange.responseBody.write(body)
            exchange.close()
        }
        server.createContext("/nc/login/v2/poll") { exchange ->
            val right = exchange.requestBody.readBytes().decodeToString() == "token=jeton"
            val body = """{"server":"http://interne/nc","loginName":"moi","appPassword":"secret-appli"}""".encodeToByteArray()
            if (right && agreed) { exchange.sendResponseHeaders(200, body.size.toLong()); exchange.responseBody.write(body) } else exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        val base = NextLogin.base(Address.of("http://127.0.0.1:$port/nc/index.php/apps/files")!!)!!
        val login = NextLogin(base, "")
        assertEquals("http://127.0.0.1:$port/nc/login/v2/flow/abc", login.start())
        assertNull(login.ask())
        agreed = true
        val got = login.ask()!!
        assertEquals("moi" to "secret-appli", got.user to got.password)
        assertEquals("nc/remote.php/webdav", NextLogin.server(base, "1", "n", "moi", "", "").path)
        // ownCloud does not know this page.
        assertNull(NextLogin("http://127.0.0.1:$port/autre".toHttpUrl(), "").start())
    }

    @Test fun nextcloud_is_encrypted_unless_told_otherwise() {
        assertEquals("https://cloud.exemple.fr/", NextLogin.base(Address.of("cloud.exemple.fr")!!).toString())
        assertEquals("https://h/nc/", NextLogin.base(Address.of("h/nc/apps/dashboard")!!).toString().trimEnd('/') + "/")
    }
}
