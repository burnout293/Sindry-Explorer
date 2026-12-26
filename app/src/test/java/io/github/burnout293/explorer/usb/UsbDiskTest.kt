package io.github.burnout293.explorer.usb

import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** A USB key made of memory, which answers as a real one and has its moods. */
private class FakeKey(val bytes: ByteArray, val sector: Int = 512, val huge: Boolean = false) : Pipe {
    var busy = 0
    var failNext = 0
    var recovered = 0
    val codes = mutableListOf<Int>()
    private val out = ArrayDeque<ByteArray>()

    override fun send(from: ByteArray, off: Int, len: Int): Int {
        assertEquals(31, len)
        assertEquals("USBC", String(from, 0, 4))
        val want = from.i32(8)
        val cdb = from.copyOfRange(15, 31)
        val code = cdb.u8(0)
        codes += code
        fun big(at: Int, n: Int) = (0 until n).fold(0L) { v, i -> v shl 8 or cdb.u8(at + i).toLong() }
        fun put(size: Int, vararg parts: Pair<Int, Long>) = ByteArray(size).also { b -> parts.forEach { (at, v) -> val n = if (size == 32 && at == 0) 8 else 4; for (i in 0 until n) b[at + i] = (v ushr (8 * (n - 1 - i))).toByte() } }
        if (failNext > 0) { failNext--; out.clear(); return -1 }
        val last = bytes.size / sector - 1L + if (huge) 0x200000000L else 0
        var status = 0
        val data = when (code) {
            0x00 -> { if (busy > 0) { busy--; status = 1 }; null }
            0x03 -> ByteArray(18)
            0x12 -> ByteArray(36)
            0x25 -> put(8, 0 to minOf(last, 0xFFFFFFFFL), 4 to sector.toLong())
            0x9E -> put(32, 0 to last, 8 to sector.toLong())
            0x28, 0x88 -> { val at = (if (code == 0x28) big(2, 4) else big(2, 8) - if (huge) 0x200000000L else 0).toInt() * sector; val n = (if (code == 0x28) big(7, 2) else big(10, 4)).toInt() * sector; assertEquals(want, n); bytes.copyOfRange(at, at + n) }
            else -> error("commande $code")
        }
        data?.let { out += it }
        out += ByteArray(13).also { "USBS".encodeToByteArray().copyInto(it); from.copyInto(it, 4, 4, 8); it[12] = status.toByte() }
        return 31
    }

    override fun receive(into: ByteArray, off: Int, len: Int): Int {
        val next = out.removeFirstOrNull() ?: return -1
        val n = minOf(len, next.size)
        next.copyInto(into, off, 0, n)
        if (n < next.size) out.addFirst(next.copyOfRange(n, next.size))
        return n
    }

    override fun recover() { recovered++; out.clear() }
    override fun close() = Unit
}

class UsbDiskTest {
    private val bytes = ByteArray(1 shl 20) { (it * 31 + it / 512).toByte() }

    @Test fun reads_any_piece() {
        for (sector in listOf(512, 4096)) {
            val disk = UsbDisk(FakeKey(bytes, sector))
            assertEquals(bytes.size.toLong(), disk.size)
            for ((at, len) in listOf(0 to 512, 1 to 1, 511 to 2, 4095 to 300_000, bytes.size - 7 to 7, 0 to bytes.size)) assertArrayEquals(bytes.copyOfRange(at, at + len), ByteArray(len).also { disk.read(at.toLong(), it) })
            assertThrows(IOException::class.java) { disk.read(bytes.size - 3L, ByteArray(4)) }
        }
    }

    @Test fun waits_for_a_slow_disk_and_survives_a_glitch() {
        val key = FakeKey(bytes).apply { busy = 2 }
        val disk = UsbDisk(key)
        key.failNext = 1
        assertArrayEquals(bytes.copyOf(5000), ByteArray(5000).also { disk.read(0, it) })
        assertEquals(1, key.recovered)
        key.failNext = 99
        assertThrows(IOException::class.java) { disk.read(0, ByteArray(10)) }
    }

    @Test fun uses_long_addresses_on_a_huge_disk() {
        val key = FakeKey(bytes, huge = true)
        val disk = UsbDisk(key)
        assertEquals(bytes.size + 0x200000000L * 512, disk.size)
        assertArrayEquals(bytes.copyOfRange(1000, 3000), ByteArray(2000).also { disk.read(0x200000000L * 512 + 1000, it) })
        // Nothing but reading was ever asked.
        assertEquals(emptySet<Int>(), key.codes.toSet() - setOf(0x00, 0x03, 0x12, 0x25, 0x9E, 0x28, 0x88))
    }
}
