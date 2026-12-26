package io.github.burnout293.explorer.usb

import java.io.Closeable
import java.io.IOException

/** Something read by position: a whole disk, or one of its partitions. */
interface Blocks : Closeable {
    val size: Long

    /** Fills [into] entirely, or throws. */
    fun read(at: Long, into: ByteArray, off: Int = 0, len: Int = into.size - off)
    override fun close() = Unit
}

class Part(private val disk: Blocks, private val start: Long, override val size: Long) : Blocks {
    override fun read(at: Long, into: ByteArray, off: Int, len: Int) {
        if (at < 0 || len < 0 || at > size - len) throw IOException("Hors du volume")
        disk.read(start + at, into, off, len)
    }
    override fun close() = disk.close()
}

/** Keeps the last blocks read: names and sizes are read by small pieces that sit together. */
class Cached(private val under: Blocks, private val unit: Int = 32 * 1024, private val count: Int = 128) : Blocks {
    override val size get() = under.size
    private val kept = object : LinkedHashMap<Long, ByteArray>(count, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>) = size > count
    }

    override fun read(at: Long, into: ByteArray, off: Int, len: Int) {
        if (at < 0 || at > size - len) throw IOException("Hors du volume")
        // Long reads are the content of files: they would push everything else out.
        if (len > unit) return under.read(at, into, off, len)
        var done = 0
        while (done < len) {
            val index = (at + done) / unit
            val from = ((at + done) % unit).toInt()
            val n = minOf(unit - from, len - done)
            block(index).copyInto(into, off + done, from, from + n)
            done += n
        }
    }

    @Synchronized
    private fun block(index: Long): ByteArray = kept[index] ?: ByteArray(minOf(unit.toLong(), size - index * unit).toInt()).also {
        under.read(index * unit, it)
        kept[index] = it
    }

    override fun close() = under.close()
}

internal fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF
internal fun ByteArray.u16(at: Int) = u8(at) or (u8(at + 1) shl 8)
internal fun ByteArray.i32(at: Int) = u16(at) or (u16(at + 2) shl 16)
internal fun ByteArray.u32(at: Int) = i32(at).toLong() and 0xFFFFFFFFL
internal fun ByteArray.i64(at: Int) = u32(at) or (i32(at + 4).toLong() shl 32)

/** Finds the NTFS volumes of a disk: Android takes care of the other kinds. */
object Partitions {
    class Found(val blocks: Blocks, val format: String)

    fun find(disk: Blocks): List<Found> {
        val first = ByteArray(512)
        disk.read(0, first)
        format(first)?.let { return listOf(Found(Part(disk, 0, disk.size), it)) }
        if (first.u16(510) != 0xAA55) return emptyList()
        val found = mutableListOf<Found>()
        fun add(start: Long, size: Long) {
            if (start <= 0 || size < 4096 || start > disk.size - 512) return
            val boot = ByteArray(512)
            disk.read(start, boot)
            // A key made on another machine may announce a little more than it has.
            found += Found(Part(disk, start, minOf(size, disk.size - start)), format(boot) ?: "autre")
        }
        fun table(sector: ByteArray, i: Int) = Triple(sector.u8(446 + i * 16 + 4), sector.u32(446 + i * 16 + 8), sector.u32(446 + i * 16 + 12))
        if ((0..3).any { table(first, it).first == 0xEE }) {
            // The unit of the table is the sector of the disk, 512 or 4096 bytes.
            for (unit in listOf(512, 4096)) {
                val head = ByteArray(512)
                disk.read(unit.toLong(), head)
                if (String(head, 0, 8, Charsets.ISO_8859_1) != "EFI PART") continue
                val at = head.i64(72)
                val count = head.i32(80).coerceIn(0, 128)
                val step = head.i32(84)
                if (step !in 128..4096) break
                val entry = ByteArray(128)
                for (i in 0 until count) {
                    disk.read(at * unit + i.toLong() * step, entry)
                    if ((0..15).all { entry[it].toInt() == 0 }) continue
                    add(entry.i64(32) * unit, (entry.i64(40) - entry.i64(32) + 1) * unit)
                }
                break
            }
            return found
        }
        for (i in 0..3) {
            val (type, start, size) = table(first, i)
            if (type == 5 || type == 0xF || type == 0x85) {
                // A chain of small tables, each with a volume and the address of the next.
                var next = start
                var guard = 0
                while (next > 0 && guard++ < 64) {
                    val sector = ByteArray(512)
                    disk.read(next * 512, sector)
                    if (sector.u16(510) != 0xAA55) break
                    val (kind, from, length) = table(sector, 0)
                    if (kind != 0) add((next + from) * 512, length * 512)
                    val link = table(sector, 1)
                    next = if (link.first == 0) 0 else start + link.second
                }
            } else if (type != 0) add(start * 512, size * 512)
        }
        return found
    }

    private fun format(boot: ByteArray): String? = when {
        String(boot, 3, 8, Charsets.ISO_8859_1) == "NTFS    " -> "NTFS"
        String(boot, 3, 8, Charsets.ISO_8859_1) == "EXFAT   " -> "exFAT"
        String(boot, 82, 5, Charsets.ISO_8859_1) == "FAT32" || String(boot, 54, 3, Charsets.ISO_8859_1) == "FAT" -> "FAT"
        else -> null
    }
}
