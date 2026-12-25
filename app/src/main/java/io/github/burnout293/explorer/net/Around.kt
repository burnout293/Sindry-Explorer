package io.github.burnout293.explorer.net

import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Looks for machines that share files on the same network. */
object Around {
    class Found(val host: String, val name: String, val protocols: List<Protocol>)

    /** The addresses of this phone on local networks, never the one of the mobile network. */
    fun own(): List<InetAddress> = try {
        NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.name.startsWith("rmnet") && !it.name.startsWith("ccmni") }
            // Wi-Fi first, then the phone's own access point and the cable.
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { it.inetAddresses.asSequence() }.filter { it is Inet4Address && it.isSiteLocalAddress }.toList()
    } catch (_: java.net.SocketException) {
        emptyList()
    }

    fun look(): List<Found> {
        val ports = mapOf(445 to Protocol.SMB, 22 to Protocol.SFTP, 21 to Protocol.FTP)
        val found = ConcurrentLinkedQueue<Found>()
        val pool = Executors.newFixedThreadPool(64)
        for (own in own().take(2)) {
            val base = own.address
            for (last in 1..254) if (last.toByte() != base[3]) pool.execute {
                val address = InetAddress.getByAddress(byteArrayOf(base[0], base[1], base[2], last.toByte()))
                val open = ports.filterKeys { port -> runCatching { Socket().use { it.connect(InetSocketAddress(address, port), 500) } }.isSuccess }.values.toList()
                if (open.isNotEmpty()) found += Found(address.hostAddress!!, address.canonicalHostName.substringBefore('.').takeIf { it.toIntOrNull() == null } ?: address.hostAddress!!, open)
            }
        }
        pool.shutdown()
        pool.awaitTermination(20, TimeUnit.SECONDS)
        pool.shutdownNow()
        return found.sortedBy { InetAddress.getByName(it.host).address[3].toInt() and 0xFF }
    }
}
