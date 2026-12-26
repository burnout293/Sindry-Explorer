package io.github.burnout293.explorer.usb

import java.io.IOException

/** The two channels of a USB key, and what to do when it gets confused. */
interface Pipe {
    /** How much went through, or -1. */
    fun send(from: ByteArray, off: Int, len: Int): Int
    fun receive(into: ByteArray, off: Int, len: Int): Int
    fun recover()
    fun close()
}

/** Reads a USB disk by its sectors, as the mass storage standard describes. Only reading commands exist here. */
class UsbDisk(private val pipe: Pipe) : Blocks {
    private val sector: Int
    private val count: Long
    private var tag = 0
    override val size: Long get() = count * sector

    init {
        runCatching { ask(cdb(6, 0x12) { it[4] = 36 }, ByteArray(36)) }
        var ready = false
        for (i in 0 until 20) {
            ready = try { ask(cdb(6, 0x00), null) } catch (_: IOException) { pipe.recover(); false }
            if (ready) break
            // The disk says why it is not ready: this must be read before it answers again. An old one also needs time to spin.
            runCatching { ask(cdb(6, 0x03) { it[4] = 18 }, ByteArray(18)) }
            Thread.sleep(if (i < 3) 50 else 400)
        }
        if (!ready) throw IOException("Le disque ne répond pas")
        val short = ByteArray(8)
        need(cdb(10, 0x25), short)
        val last = short.big(0, 4)
        if (last == 0xFFFFFFFFL) {
            val long = ByteArray(32)
            need(cdb(16, 0x9E) { it[1] = 0x10; it[13] = 32 }, long)
            count = long.big(0, 8) + 1
            sector = long.big(8, 4).toInt()
        } else {
            count = last + 1
            sector = short.big(4, 4).toInt()
        }
        if (sector !in listOf(512, 1024, 2048, 4096) || count <= 0) throw IOException("Disque inconnu")
    }

    private fun cdb(size: Int, code: Int, more: (ByteArray) -> Unit = {}) = ByteArray(size).also { it[0] = code.toByte(); more(it) }
    private fun ByteArray.big(at: Int, n: Int): Long = (0 until n).fold(0L) { v, i -> v shl 8 or u8(at + i).toLong() }
    private fun ByteArray.put(at: Int, n: Int, value: Long) { for (i in 0 until n) this[at + i] = (value ushr (8 * (n - 1 - i))).toByte() }

    private fun need(command: ByteArray, into: ByteArray) {
        repeat(3) {
            try {
                if (ask(command, into)) return
                runCatching { ask(cdb(6, 0x03) { it[4] = 18 }, ByteArray(18)) }
            } catch (_: IOException) {
                pipe.recover()
            }
        }
        throw IOException("Lecture du disque impossible")
    }

    /** One question: a command, the data, a verdict. */
    @Synchronized
    private fun ask(command: ByteArray, into: ByteArray?): Boolean {
        val mine = ++tag
        val head = ByteArray(31)
        "USBC".encodeToByteArray().copyInto(head)
        for (i in 0..3) head[4 + i] = (mine ushr (8 * i)).toByte()
        val want = into?.size ?: 0
        for (i in 0..3) head[8 + i] = (want ushr (8 * i)).toByte()
        head[12] = 0x80.toByte()
        head[14] = command.size.toByte()
        command.copyInto(head, 15)
        if (pipe.send(head, 0, 31) != 31) throw IOException("USB")
        var got = 0
        while (got < want) {
            val n = pipe.receive(into!!, got, minOf(want - got, CHUNK))
            if (n < 0) throw IOException("USB")
            got += n
            if (n == 0 || n % 512 != 0) break
        }
        val end = ByteArray(13)
        var n = pipe.receive(end, 0, 13)
        // An empty packet may close the data.
        if (n == 0) n = pipe.receive(end, 0, 13)
        if (n != 13 || String(end, 0, 4, Charsets.ISO_8859_1) != "USBS" || end.i32(4) != mine) throw IOException("USB")
        if (end.u8(12) == 2) throw IOException("USB")
        return end.u8(12) == 0 && (want == 0 || got == want || command[0].toInt() == 0x12 || command[0].toInt() == 0x03)
    }

    override fun read(at: Long, into: ByteArray, off: Int, len: Int) {
        if (at < 0 || len < 0 || at > size - len) throw IOException("Hors du disque")
        var done = 0
        while (done < len) {
            val first = (at + done) / sector
            val skip = ((at + done) % sector).toInt()
            val sectors = minOf((skip + len - done + sector - 1) / sector, MOST / sector)
            val piece = ByteArray(sectors * sector)
            need(
                if (first + sectors <= 0xFFFFFFFFL) cdb(10, 0x28) { it.put(2, 4, first); it.put(7, 2, sectors.toLong()) } else cdb(16, 0x88) { it.put(2, 8, first); it.put(10, 4, sectors.toLong()) },
                piece,
            )
            val n = minOf(piece.size - skip, len - done)
            piece.copyInto(into, off + done, skip, skip + n)
            done += n
        }
    }

    override fun close() = pipe.close()

    private companion object {
        /** Older versions of Android refuse more at once. */
        const val CHUNK = 16 * 1024
        const val MOST = 120 * 1024
    }
}
