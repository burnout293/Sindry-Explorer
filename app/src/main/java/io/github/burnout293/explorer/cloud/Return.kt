package io.github.burnout293.explorer.cloud

import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.web.unescaped
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException

/** Listens to the phone alone, for the time of a sign-in: the browser comes back here with the answer of the service. */
class Return(port: Int = SignIn.PORT) : Closeable {
    // "localhost" may mean either address, depending on the browser.
    private val doors = listOf("127.0.0.1", "::1").mapNotNull { host ->
        try { ServerSocket(port, 4, InetAddress.getByName(host)).apply { soTimeout = 150 } } catch (e: IOException) { if (host == "127.0.0.1") throw e else null }
    }

    /** Null when stopped. */
    fun wait(state: String, stopped: () -> Boolean, limit: Long = 10 * 60_000): String? {
        val end = System.currentTimeMillis() + limit
        while (!stopped()) {
            if (System.currentTimeMillis() > end) throw FilesException(Trouble.LOGIN, detail = "La connexion a pris trop de temps")
            for (door in doors) {
                val socket = try { door.accept() } catch (_: SocketTimeoutException) { continue }
                val query = socket.use {
                    try {
                        it.soTimeout = 3000
                        val reader = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        val line = CharArray(8192).let { b -> var n = 0; while (n < b.size) { val c = reader.read(); if (c < 0 || c == '\n'.code) break; b[n++] = c.toChar() }; String(b, 0, n) }
                        val all = line.split(' ').getOrNull(1).orEmpty().substringAfter('?', "").split('&').associate { p -> p.substringBefore('=') to p.substringAfter('=', "").replace("+", " ").unescaped() }
                        val mine = all["state"] == state
                        val text = if (mine && "code" in all) "C’est fait. Tu peux revenir dans Sindry Explorer." else if (mine) "La connexion n’a pas été acceptée. Tu peux revenir dans Sindry Explorer." else "Cette page ne sert qu’à la connexion."
                        val page = "<!doctype html><html lang=fr><meta charset=utf-8><meta name=viewport content='width=device-width'><title>Sindry Explorer</title><body style='font:18px sans-serif;background:#0b0e14;color:#fff;display:grid;place-items:center;height:90vh;margin:0;text-align:center'><p>$text</p>".encodeToByteArray()
                        it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${page.size}\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n".encodeToByteArray() + page)
                        // Anyone could knock here: only the answer to this very request counts.
                        all.takeIf { mine }
                    } catch (_: IOException) {
                        null
                    }
                } ?: continue
                return query["code"]?.takeIf { it.isNotEmpty() } ?: throw FilesException(Trouble.LOGIN, detail = "Le service n’a pas accepté la connexion" + query["error"]?.let { " (${it.take(60)})" }.orEmpty())
            }
        }
        return null
    }

    override fun close() = doors.forEach { runCatching { it.close() } }
}
