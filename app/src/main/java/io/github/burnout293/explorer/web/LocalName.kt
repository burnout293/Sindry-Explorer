package io.github.burnout293.explorer.web

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/** The questions and answers by which machines of a home find each other by name (multicast DNS, RFC 6762). */
object Mdns {
    const val PORT = 5353
    val GROUP: InetAddress = InetAddress.getByAddress(byteArrayOf(224.toByte(), 0, 0, 251.toByte()))
    private const val A = 1
    private const val ANY = 255
    private const val NSEC = 47

    private class Reader(private val b: ByteArray, private val end: Int) {
        var at = 0
        fun byte(): Int = if (at < end) b[at++].toInt() and 255 else throw IOException("short")
        fun short() = byte() shl 8 or byte()
        fun skip(n: Int) { at += n; if (at > end) throw IOException("short") }
        fun take(n: Int) = b.copyOfRange(at, at + n.also { if (at + it > end) throw IOException("short") }).also { at += n }

        fun name(): String {
            val out = StringBuilder()
            var back = -1
            var hops = 0
            while (true) {
                val n = byte()
                if (n == 0) break
                if (n >= 192) {
                    val to = (n and 63 shl 8) or byte()
                    if (back < 0) back = at
                    // A name that points at itself would never end.
                    if (++hops > 20) throw IOException("loop")
                    at = to
                } else out.append(take(n).decodeToString()).append('.')
            }
            if (back >= 0) at = back
            return out.toString().trimEnd('.').lowercase()
        }
    }

    private fun DataOutputStream.name(name: String) {
        name.split('.').forEach { part -> writeByte(part.length); writeBytes(part) }
        writeByte(0)
    }

    private fun packet(id: Int, flags: Int, counts: List<Int>, build: DataOutputStream.() -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run { writeShort(id); writeShort(flags); counts.forEach(::writeShort); build() }
        return bytes.toByteArray()
    }

    /** Asks whether someone already has this name. */
    fun question(name: String) = packet(0, 0, listOf(1, 0, 0, 0)) { name(name); writeShort(ANY); writeShort(1) }

    /** The answer to give, and whether it goes to the asker alone; null when the question is not for this name. */
    fun answer(packet: ByteArray, length: Int, name: String, address: Inet4Address, direct: Boolean): Pair<ByteArray, Boolean>? = try {
        val r = Reader(packet, length)
        val id = r.short()
        if (r.short() and 0x8000 != 0) null else {
            val questions = r.short()
            r.skip(6)
            var asked: Triple<String, Int, Int>? = null
            repeat(questions) {
                val q = Triple(r.name(), r.short(), r.short())
                if (q.first == name && q.second in setOf(A, 28, ANY)) asked = q
            }
            asked?.let { q -> said(name, address, if (direct) id else 0, if (direct) q.second else null) to (direct || q.third and 0x8000 != 0) }
        }
    } catch (_: IOException) {
        null
    }

    /** "This name is at this address, and nowhere else": the second part spares computers a wait for an IPv6 address. */
    fun said(name: String, address: Inet4Address, id: Int = 0, asked: Int? = null) = packet(id, 0x8400, listOf(if (asked == null) 0 else 1, 1, 0, 1)) {
        val kind = if (asked == null) 0x8001 else 1
        if (asked != null) { name(name); writeShort(asked); writeShort(1) }
        name(name); writeShort(A); writeShort(kind); writeInt(if (asked == null) 120 else 10); writeShort(4); write(address.address)
        name(name); writeShort(NSEC); writeShort(kind); writeInt(if (asked == null) 120 else 10); writeShort(name.length + 2 + 3); name(name); writeByte(0); writeByte(1); writeByte(0x40)
    }

    /** Whether this packet says that the name belongs to another address. */
    fun taken(packet: ByteArray, length: Int, name: String, own: Set<InetAddress>): Boolean = try {
        val r = Reader(packet, length)
        r.skip(2)
        if (r.short() and 0x8000 == 0) false else {
            val questions = r.short()
            val answers = r.short() + r.short() + r.short()
            repeat(questions) { r.name(); r.skip(4) }
            (0 until answers).any {
                val who = r.name()
                val kind = r.short()
                r.skip(6)
                val data = r.take(r.short())
                who == name && kind == A && data.size == 4 && InetAddress.getByAddress(data) !in own
            }
        }
    } catch (_: IOException) {
        false
    }
}

/** Answers to « sindry.local » on the local networks, or to the next free name. */
class LocalName(private val networks: () -> List<InetAddress>, private val found: (String) -> Unit) : Closeable {
    @Volatile private var on = true
    @Volatile private var sockets = emptyList<MulticastSocket>()

    init {
        Thread(::run, "web-name").apply { isDaemon = true }.start()
    }

    override fun close() {
        on = false
        sockets.forEach { runCatching { it.close() } }
    }

    private fun run() {
        var last = emptyList<InetAddress>()
        while (on) {
            val now = networks()
            if (now != last) {
                sockets.forEach { runCatching { it.close() } }
                last = now
                if (now.isEmpty()) found("") else sockets = open(now)
            }
            for (i in 0 until 20) if (on) try { Thread.sleep(500) } catch (_: InterruptedException) { return }
        }
        close()
    }

    private fun open(all: List<InetAddress>): List<MulticastSocket> {
        val name = NAMES.firstOrNull { name -> all.none { taken(it, name, all.toSet()) } } ?: return emptyList()
        val made = all.filterIsInstance<Inet4Address>().mapNotNull { own ->
            socket(own)?.also { socket ->
                val prefix = NetworkInterface.getByInetAddress(own)?.interfaceAddresses?.firstOrNull { it.address == own }?.networkPrefixLength?.toInt() ?: 24
                Thread({ listen(socket, name, own, prefix) }, "web-name-listen").apply { isDaemon = true }.start()
            }
        }
        found(if (made.isEmpty()) "" else name)
        return made
    }

    private fun socket(own: InetAddress): MulticastSocket? = try {
        val face = NetworkInterface.getByInetAddress(own)
        MulticastSocket(null).apply {
            reuseAddress = true
            bind(InetSocketAddress(Mdns.PORT))
            networkInterface = face
            timeToLive = 255
            joinGroup(InetSocketAddress(Mdns.GROUP, Mdns.PORT), face)
        }
    } catch (_: IOException) {
        // The port may be kept by something else: the address in numbers still works.
        null
    }

    private fun taken(own: InetAddress, name: String, all: Set<InetAddress>): Boolean = socket(own)?.use { socket ->
        val question = Mdns.question(name)
        val packet = DatagramPacket(ByteArray(9000), 9000)
        socket.soTimeout = 250
        try {
            repeat(3) {
                socket.send(DatagramPacket(question, question.size, Mdns.GROUP, Mdns.PORT))
                val end = System.nanoTime() + 250_000_000
                try {
                    while (System.nanoTime() < end) {
                        packet.length = 9000
                        socket.receive(packet)
                        if (Mdns.taken(packet.data, packet.length, name, all)) return true
                    }
                } catch (_: SocketTimeoutException) {
                }
            }
        } catch (_: IOException) {
        }
        false
    } ?: false

    private fun listen(socket: MulticastSocket, name: String, own: Inet4Address, prefix: Int) {
        val packet = DatagramPacket(ByteArray(9000), 9000)
        try {
            Mdns.said(name, own).let { socket.send(DatagramPacket(it, it.size, Mdns.GROUP, Mdns.PORT)) }
            while (on) {
                packet.length = 9000
                socket.receive(packet)
                // Android gives each packet to all the sockets: only the network it came from is answered.
                if (!near(packet.address, own, prefix)) continue
                val (bytes, alone) = Mdns.answer(packet.data, packet.length, name, own, packet.port != Mdns.PORT) ?: continue
                socket.send(if (alone) DatagramPacket(bytes, bytes.size, packet.address, packet.port) else DatagramPacket(bytes, bytes.size, Mdns.GROUP, Mdns.PORT))
            }
        } catch (_: IOException) {
            // Closed, or the network is gone: another round opens a new one.
        }
    }

    companion object {
        /** The usual name, then those for other phones of the same home. */
        val NAMES = listOf("sindry.local", "sindry-2.local", "sindry-3.local")

        fun near(a: InetAddress, b: InetAddress, prefix: Int): Boolean {
            val x = a.address
            val y = b.address
            if (x.size != 4 || y.size != 4) return false
            fun int(v: ByteArray) = v.fold(0) { s, n -> (s shl 8) or (n.toInt() and 255) }
            return prefix <= 0 || int(x) xor int(y) ushr (32 - prefix) == 0
        }
    }
}
