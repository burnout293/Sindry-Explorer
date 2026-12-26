package io.github.burnout293.explorer.web

import io.github.burnout293.explorer.files.Drive
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.util.zip.CRC32

/** One file or folder of the archive; [size] is -1 when the drive does not know it. */
class Packed(val name: String, val dir: Boolean, val size: Long, val time: Long, val open: () -> java.io.InputStream)

/**
 * Writes a zip without compressing: photos and films do not shrink, and the Wi-Fi is faster than the packing.
 * Its length is known before the first byte, so the browser shows a true progress. Each file goes in the blocks
 * that « deflate » keeps for data left as it is: a plain « stored » file would need its checksum in advance.
 */
class Zipper(private val items: List<Packed>) {
    /** Of the whole archive; -1 when a drive does not know the size of a file. */
    val length: Long = if (items.any { it.size < 0 }) -1 else {
        val files = items.sumOf { it.at0() + sent(it) }
        val list = items.fold(0L to 0L) { (sum, at), it -> sum + 46 + it.bytes.size + extra(it, at).size to at + it.at0() + sent(it) }.first
        files + list + end(items.size, files, list).size
    }

    private val Packed.bytes get() = (if (dir) "$name/" else name).encodeToByteArray()
    private val Packed.big get() = size >= LIMIT
    private fun Packed.at0() = 30L + bytes.size + if (big) 20 else 0
    private fun packed(size: Long) = size + 5 * maxOf(1, (size + BLOCK - 1) / BLOCK)
    private fun sent(item: Packed) = if (item.dir) 0 else packed(item.size) + if (item.big) 24 else 16

    fun write(out: OutputStream) {
        var at = 0L
        val list = ByteArrayOutputStream()
        val buffer = ByteArray(5 + BLOCK)
        for (item in items) {
            val start = at
            val name = item.bytes
            val zone = dos(item.time)
            out.write(record {
                int(0x04034b50); short(if (item.big) 45 else 20); short(if (item.dir) 0x800 else 0x808); short(if (item.dir) 0 else 8); int(zone)
                int(0); if (item.big) { int(-1); int(-1) } else { int(0); int(0) }
                short(name.size); short(if (item.big) 20 else 0); write(name)
                if (item.big) { short(1); short(16); long(0); long(0) }
            })
            var size = 0L
            val crc = CRC32()
            if (!item.dir) {
                item.open().use { input ->
                    while (true) {
                        val room = if (item.size < 0) BLOCK else minOf(BLOCK.toLong(), item.size - size).toInt()
                        var n = 0
                        while (n < room) { val r = input.read(buffer, 5 + n, room - n); if (r < 0) break; n += r }
                        // Shorter than announced: the line is cut, so that nobody takes the archive for a whole one.
                        if (item.size >= 0 && n < room) throw IOException("short")
                        crc.update(buffer, 5, n)
                        size += n
                        val last = if (item.size < 0) n < room else size == item.size
                        buffer[0] = if (last) 1 else 0
                        buffer[1] = n.toByte(); buffer[2] = (n shr 8).toByte(); buffer[3] = n.inv().toByte(); buffer[4] = (n.inv() shr 8).toByte()
                        out.write(buffer, 0, 5 + n)
                        if (last) break
                    }
                }
                if (item.size < 0 && size >= LIMIT) throw IOException("too big")
                out.write(record { int(0x08074b50); int(crc.value.toInt()); if (item.big) { long(packed(size)); long(size) } else { int(packed(size).toInt()); int(size.toInt()) } })
            }
            val known = Packed(item.name, item.dir, size, item.time, item.open)
            at += known.at0() + sent(known)
            val more = extra(known, start)
            list.write(record {
                int(0x02014b50); short(0x32D); short(if (more.isNotEmpty()) 45 else 20); short(if (item.dir) 0x800 else 0x808); short(if (item.dir) 0 else 8); int(zone); int(crc.value.toInt())
                if (known.big) { int(-1); int(-1) } else { int(if (item.dir) 0 else packed(size).toInt()); int(size.toInt()) }
                short(name.size); short(more.size); short(0); short(0); short(0); int(if (item.dir) (0x41ED shl 16) or 16 else 0x81A4 shl 16); int(if (start >= LIMIT) -1 else start.toInt())
                write(name); write(more)
            })
        }
        list.writeTo(out)
        out.write(end(items.size, at, list.size().toLong()))
        out.flush()
    }

    /** What does not fit in the 4 bytes of the old format. */
    private fun extra(item: Packed, at: Long): ByteArray {
        if (!item.big && at < LIMIT) return ByteArray(0)
        val body = record { if (item.big) { long(item.size); long(packed(item.size)) }; if (at >= LIMIT) long(at) }
        return record { short(1); short(body.size); write(body) }
    }

    private fun end(count: Int, at: Long, size: Long) = record {
        val big = count >= 0xFFFF || at >= LIMIT || size >= LIMIT
        if (big) {
            int(0x06064b50); long(44); short(45); short(45); int(0); int(0); long(count.toLong()); long(count.toLong()); long(size); long(at)
            int(0x07064b50); int(0); long(at + size); int(1)
        }
        int(0x06054b50); short(0); short(0)
        val n = if (big) 0xFFFF else count
        short(n); short(n); int(if (big) -1 else size.toInt()); int(if (big) -1 else at.toInt()); short(0)
    }

    private class Record : ByteArrayOutputStream() {
        fun short(v: Int) { write(v); write(v shr 8) }
        fun int(v: Int) { short(v); short(v shr 16) }
        fun long(v: Long) { int(v.toInt()); int((v shr 32).toInt()) }
    }
    private fun record(build: Record.() -> Unit) = Record().apply(build).toByteArray()

    private fun dos(time: Long): Int {
        val t = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
        return if (t.year !in 1980..2107) (1 shl 21) or (1 shl 16) else (t.year - 1980 shl 25) or (t.monthValue shl 21) or (t.dayOfMonth shl 16) or (t.hour shl 11) or (t.minute shl 5) or (t.second shr 1)
    }

    companion object {
        private const val BLOCK = 65535
        private const val LIMIT = 0xFF000000L

        fun of(drive: Drive, path: String, name: String, size: Long, time: Long) = Packed(name, false, size, time) { drive.read(path) }
    }
}
