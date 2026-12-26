package io.github.burnout293.explorer.usb

import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Space
import io.github.burnout293.explorer.files.Trouble
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Reads the disks of Windows. It never writes: there is no code here that could damage one.
 * Written from the public descriptions of the format.
 */
class NtfsDrive(override val id: String, private val label: String, private val blocks: Blocks) : Drive, Closeable {
    override val readOnly = true

    /** A damaged disk can hold any number: it must end in a message, not in a crash. */
    private inline fun <T> safely(work: () -> T): T = try { work() } catch (e: RuntimeException) { throw IOException("Volume NTFS abîmé", e) }

    private val cluster: Int
    private val recordSize: Int
    private val table: Data
    private val volume: String

    // Only while the table itself is being found.
    private var tableHead: Data? = null

    init {
        val boot = ByteArray(512)
        try {
            blocks.read(0, boot)
            if (String(boot, 3, 8, Charsets.ISO_8859_1) != "NTFS    ") throw IOException("Pas un volume NTFS")
            val sector = boot.u16(11)
            // Big clusters are written as a negative power of two.
            cluster = sector * boot.u8(13).let { if (it > 0x80) 1 shl (256 - it) else it }
            recordSize = boot[64].toInt().let { if (it < 0) 1 shl -it else it * cluster }
            if (sector !in 256..4096 || cluster !in 256..(2 shl 20) || recordSize !in 512..65536) throw IOException("Volume NTFS abîmé")
            val first = ByteArray(recordSize)
            blocks.read(boot.i64(48) * cluster, first)
            // The table describes itself in its first line; the end of a scattered table is found through that beginning.
            val start = Data(attributes(fixed(first)!!).filter { it.type == DATA && it.name.isEmpty() })
            table = if (attributes(first).none { it.type == LIST }) start else start.let { begin -> tableHead = begin; Data(record(0).filter { it.type == DATA && it.name.isEmpty() }) }
            tableHead = null
        } catch (e: RuntimeException) {
            throw IOException("Volume NTFS abîmé", e)
        }
        volume = runCatching { record(3).firstOrNull { it.type == VOLUME_NAME }?.let { String(it.bytes, Charsets.UTF_16LE) } }.getOrNull().orEmpty()
    }

    override val name: String get() = volume.ifBlank { label }

    /** One attribute of a file. Either [bytes] is all of it, or [runs] tells where it is on the disk. */
    private class Attribute(val type: Int, val name: String, val flags: Int, val bytes: ByteArray, val runs: List<Run>?, val firstCluster: Long, val size: Long, val ready: Long, val unit: Int)

    /** [at] is -1 for a hole, which reads as zeros. */
    private class Run(val at: Long, val count: Long)

    private fun fixed(record: ByteArray): ByteArray? {
        // The last two bytes of each sector are kept aside, to notice a record that was only half written.
        val at = record.u16(4)
        val count = record.u16(6)
        if (count < 2 || at + count * 2 > record.size) return null
        val step = record.size / (count - 1)
        for (i in 1 until count) {
            val end = i * step - 2
            if (record.u16(end) != record.u16(at)) return null
            record[end] = record[at + i * 2]
            record[end + 1] = record[at + i * 2 + 1]
        }
        return record
    }

    private fun attributes(record: ByteArray): List<Attribute> {
        val found = mutableListOf<Attribute>()
        var at = record.u16(20)
        while (at + 16 <= record.size) {
            val type = record.i32(at)
            if (type == -1) break
            val length = record.i32(at + 4)
            if (length < 16 || at + length > record.size) break
            val name = String(record, at + record.u16(at + 10), record.u8(at + 9) * 2, Charsets.UTF_16LE)
            val flags = record.u16(at + 12)
            found += if (record.u8(at + 8) == 0) {
                val from = at + record.u16(at + 20)
                val size = record.i32(at + 16)
                if (size < 0 || from + size > at + length) break
                Attribute(type, name, flags, record.copyOfRange(from, from + size), null, 0, size.toLong(), size.toLong(), 0)
            } else {
                val first = record.i64(at + 16)
                // Only the first piece knows the sizes.
                Attribute(type, name, flags, ByteArray(0), runs(record, at + record.u16(at + 32), at + length), first, if (first == 0L) record.i64(at + 48) else 0, if (first == 0L) record.i64(at + 56) else 0, record.u16(at + 34))
            }
            at += length
        }
        return found
    }

    private fun runs(record: ByteArray, from: Int, end: Int): List<Run> {
        val found = mutableListOf<Run>()
        var at = from
        var place = 0L
        while (at < end) {
            val head = record.u8(at++)
            if (head == 0) break
            val wide = head and 15
            val far = head shr 4
            if (wide == 0 || wide > 8 || far > 8 || at + wide + far > end) break
            fun number(size: Int, signed: Boolean): Long {
                var value = 0L
                for (i in 0 until size) value = value or (record.u8(at + i).toLong() shl (8 * i))
                if (signed && size in 1..7 && record[at + size - 1] < 0) value = value or (-1L shl (8 * size))
                at += size
                return value
            }
            val count = number(wide, false)
            val move = number(far, true)
            place += move
            found += Run(if (far == 0) -1 else place, count)
        }
        return found
    }

    /** Every attribute of a file, wherever its description overflowed. */
    private fun record(number: Long): List<Attribute> {
        val own = one(number) ?: throw FilesException(Trouble.MISSING)
        val list = own.firstOrNull { it.type == LIST } ?: return own
        val bytes = whole(listOf(list), 4 shl 20)
        val more = LinkedHashSet<Long>()
        var at = 0
        while (at + 26 <= bytes.size) {
            val length = bytes.u16(at + 4)
            if (length < 26) break
            (bytes.i64(at + 16) and REF).let { if (it != number) more += it }
            at += length
        }
        return own + more.flatMap { one(it).orEmpty() }
    }

    private fun one(number: Long): List<Attribute>? {
        val bytes = ByteArray(recordSize)
        val from = tableHead ?: table
        if (number < 0 || (number + 1) * recordSize > from.size) return null
        from.read(number * recordSize, bytes)
        if (String(bytes, 0, 4, Charsets.ISO_8859_1) != "FILE" || bytes.u16(22) and 1 == 0) return null
        return fixed(bytes)?.let(::attributes)
    }

    private fun whole(parts: List<Attribute>, most: Int): ByteArray {
        val data = Data(parts)
        if (data.size > most) throw IOException("Volume NTFS abîmé")
        return ByteArray(data.size.toInt()).also { data.read(0, it) }
    }

    /** The content of an attribute, by position. */
    private inner class Data(parts: List<Attribute>) {
        private val pieces = parts.sortedBy { it.firstCluster }
        private val head = pieces.firstOrNull() ?: throw FilesException(Trouble.UNSUPPORTED)
        val size = head.size
        private val ready = head.ready
        private val runs = pieces.flatMap { it.runs.orEmpty() }
        private val starts = LongArray(runs.size + 1).also { for (i in runs.indices) it[i + 1] = it[i] + runs[i].count }
        val packed = head.runs != null && head.flags and 0xFF == 1
        private val unit = if (packed) cluster shl head.unit.coerceIn(0, 6) else 0
        private var unitIndex = -1L
        private var unitBytes = ByteArray(0)

        init {
            // A damaged size would be read for ever.
            if (size < 0 || ready < 0 || head.runs != null && (runs.any { it.count !in 1..(1L shl 40) } || size > starts.last() * cluster)) throw IOException("Volume NTFS abîmé")
            if (head.flags and 0x4000 != 0) throw FilesException(Trouble.UNSUPPORTED, detail = "Ce fichier est chiffré par Windows")
        }

        fun read(at: Long, into: ByteArray, off: Int = 0, len: Int = into.size - off) {
            if (at < 0 || at > size - len) throw IOException("Hors du fichier")
            if (head.runs == null) {
                head.bytes.copyInto(into, off, at.toInt(), at.toInt() + len)
                return
            }
            // Beyond what was really written, the disk holds old data that must not be shown.
            val real = (ready - at).coerceIn(0, len.toLong()).toInt()
            if (real < len) into.fill(0, off + real, off + len)
            if (packed) unpack(at, into, off, real) else raw(at, into, off, real)
        }

        private fun raw(from: Long, into: ByteArray, off: Int, len: Int) {
            var done = 0
            while (done < len) {
                val at = from + done
                val i = place(at / cluster)
                val run = runs[i]
                val inside = at - starts[i] * cluster
                val n = minOf(run.count * cluster - inside, (len - done).toLong()).toInt()
                if (run.at < 0) into.fill(0, off + done, off + done + n) else blocks.read(run.at * cluster + inside, into, off + done, n)
                done += n
            }
        }

        private fun place(target: Long): Int {
            val i = starts.binarySearch(target).let { if (it < 0) -it - 2 else it }
            if (i !in runs.indices) throw IOException("Volume NTFS abîmé")
            return i
        }

        private fun unpack(from: Long, into: ByteArray, off: Int, len: Int) {
            var done = 0
            while (done < len) {
                val index = (from + done) / unit
                val inside = ((from + done) % unit).toInt()
                if (index != unitIndex) {
                    unitBytes = block(index)
                    unitIndex = index
                }
                val n = minOf(unit - inside, len - done)
                unitBytes.copyInto(into, off + done, inside, inside + n)
                done += n
            }
        }

        /** A group of clusters: all there, it is stored as is; followed by a hole, it is compressed; all hole, it is empty. */
        private fun block(index: Long): ByteArray {
            val clusters = unit / cluster
            var used = 0
            val first = index * clusters
            while (used < clusters && first + used < starts.last()) {
                val i = place(first + used)
                if (runs[i].at < 0) break
                used = minOf(clusters.toLong(), starts[i + 1] - first).toInt()
            }
            val out = ByteArray(unit)
            if (used == 0) return out
            val stored = ByteArray(used * cluster)
            raw(first * cluster, stored, 0, stored.size)
            if (used == clusters) return stored
            Lznt.unpack(stored, out)
            return out
        }
    }

    private class Item(val entry: Entry, val record: Long)

    // Read only: a folder never changes while the disk is here.
    private val folders = object : LinkedHashMap<Long, List<Item>>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<Item>>) = size > 64
    }

    private fun items(number: Long): List<Item> {
        synchronized(folders) { folders[number] }?.let { return it }
        val all = record(number)
        val root = all.firstOrNull { it.type == INDEX_ROOT && it.name == "\$I30" } ?: throw FilesException(Trouble.UNSUPPORTED)
        val found = LinkedHashMap<Long, Item>()
        entries(root.bytes, 16, found, number)
        val pages = all.filter { it.type == INDEX && it.name == "\$I30" }
        if (pages.isNotEmpty()) {
            val data = Data(pages)
            val page = root.bytes.i32(8)
            if (page !in 512..65536 || data.size > blocks.size) throw IOException("Volume NTFS abîmé")
            val map = all.filter { it.type == BITMAP && it.name == "\$I30" }.let { if (it.isEmpty()) null else whole(it, 16 shl 20) }
            for (i in 0 until data.size / page) {
                if (map != null && (i / 8 >= map.size || map.u8((i / 8).toInt()) shr (i % 8).toInt() and 1 == 0)) continue
                val bytes = ByteArray(page)
                data.read(i * page, bytes)
                if (String(bytes, 0, 4, Charsets.ISO_8859_1) == "INDX") fixed(bytes)?.let { entries(it, 24, found, number) }
            }
        }
        return found.values.toList().also { synchronized(folders) { folders[number] = it } }
    }

    private fun entries(bytes: ByteArray, head: Int, into: MutableMap<Long, Item>, folder: Long) {
        var at = head + bytes.i32(head)
        val end = minOf(bytes.size, head + bytes.i32(head + 4))
        while (at + 16 <= end) {
            val length = bytes.u16(at + 8)
            if (length < 16 || bytes.u16(at + 12) and 2 != 0) break
            val key = at + 16
            if (bytes.u16(at + 10) >= 66 && key + 66 <= end) {
                val number = bytes.i64(at) and REF
                val flags = bytes.i32(key + 56)
                val name = String(bytes, key + 66, minOf(bytes.u8(key + 64) * 2, bytes.size - key - 66), Charsets.UTF_16LE)
                // Each file may also have a short name for DOS. The first records are the machinery of the volume.
                val short = bytes.u8(key + 65) == 2
                if (!short && !(folder == ROOT && number < 24)) {
                    val dir = flags and 0x10000000 != 0
                    into[number * 31 + name.hashCode()] = Item(Entry(name, dir, if (dir) 0 else bytes.i64(key + 48), time(bytes.i64(key + 16)), link = flags and 0x400 != 0), number)
                }
            }
            at += length
        }
    }

    private fun find(path: String): Item? {
        var here = Item(Entry(name, true), ROOT)
        for (part in Paths.parts(path)) {
            if (!here.entry.dir) return null
            val all = items(here.record)
            here = all.firstOrNull { it.entry.name == part } ?: all.firstOrNull { it.entry.name.equals(part, true) } ?: return null
        }
        return here
    }

    override fun list(path: String): List<Entry> = safely {
        val item = find(path) ?: throw FilesException(Trouble.MISSING)
        if (!item.entry.dir) throw FilesException(Trouble.UNSUPPORTED)
        items(item.record).map { it.entry }
    }

    override fun stat(path: String): Entry? = safely { find(path) }?.let { item ->
        // The folder may remember an old size: the file itself is right.
        if (item.entry.dir) item.entry else item.entry.copy(size = safely { record(item.record) }.firstOrNull { it.type == DATA && it.name.isEmpty() && it.firstCluster == 0L }?.size ?: 0)
    }

    override fun read(path: String, from: Long): InputStream = safely {
        val item = find(path) ?: throw FilesException(Trouble.MISSING)
        if (item.entry.dir) throw FilesException(Trouble.UNSUPPORTED)
        val all = record(item.record)
        if (all.any { it.type == REPARSE }) throw FilesException(Trouble.UNSUPPORTED, detail = "Ce fichier est un lien, ou compressé par Windows d’une façon qu’Explorer ne lit pas")
        val parts = all.filter { it.type == DATA && it.name.isEmpty() }
        if (parts.isEmpty()) return@safely ByteArrayInputStream(ByteArray(0))
        val data = Data(parts)
        object : InputStream() {
            private var at = minOf(from, data.size)
            private val single = ByteArray(1)
            override fun read(): Int = if (read(single, 0, 1) < 0) -1 else single.u8(0)
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val n = minOf(len.toLong(), data.size - at).toInt()
                if (n <= 0) return -1
                safely { data.read(at, b, off, n) }
                at += n
                return n
            }
            override fun skip(n: Long): Long = minOf(n, data.size - at).coerceAtLeast(0).also { at += it }
            override fun available() = minOf(data.size - at, 1L shl 20).toInt()
        }.buffered(64 * 1024)
    }

    override fun write(path: String, size: Long): OutputStream = throw FilesException(Trouble.DENIED)
    override fun makeDir(path: String) = throw FilesException(Trouble.DENIED)
    override fun rename(from: String, to: String) = throw FilesException(Trouble.DENIED)
    override fun delete(path: String) = throw FilesException(Trouble.DENIED)

    private val room by lazy {
        runCatching {
            // One bit per cluster.
            val map = Data(record(6).filter { it.type == DATA && it.name.isEmpty() })
            val buffer = ByteArray(256 * 1024)
            var used = 0L
            var at = 0L
            while (at < map.size) {
                val n = minOf(buffer.size.toLong(), map.size - at).toInt()
                map.read(at, buffer, 0, n)
                for (i in 0 until n) used += Integer.bitCount(buffer.u8(i))
                at += n
            }
            Space(blocks.size, (blocks.size - used * cluster).coerceAtLeast(0))
        }.getOrNull()
    }

    override fun space(): Space? = room
    override fun close() = blocks.close()

    private companion object {
        const val LIST = 0x20
        const val VOLUME_NAME = 0x60
        const val DATA = 0x80
        const val INDEX_ROOT = 0x90
        const val INDEX = 0xA0
        const val BITMAP = 0xB0
        const val REPARSE = 0xC0
        const val ROOT = 5L
        const val REF = 0xFFFFFFFFFFFFL

        /** From tenths of microseconds since 1601. */
        fun time(value: Long) = value / 10_000 - 11_644_473_600_000L
    }
}

/** The light compression of NTFS: pieces of 4096 bytes, each stored or packed on its own. */
internal object Lznt {
    fun unpack(from: ByteArray, into: ByteArray) {
        var at = 0
        var out = 0
        while (at + 2 <= from.size && out < into.size) {
            val head = from.u16(at)
            if (head == 0) return
            at += 2
            val end = minOf(from.size, at + (head and 0xFFF) + 1)
            val start = out
            if (head and 0x8000 == 0) {
                val n = minOf(end - at, into.size - out)
                from.copyInto(into, out, at, at + n)
            } else while (at < end) {
                val flags = from.u8(at++)
                for (bit in 0..7) {
                    if (at >= end || out >= into.size) break
                    if (flags shr bit and 1 == 0) into[out++] = from[at++] else {
                        if (at + 2 > end) throw IOException("Fichier compressé abîmé")
                        val pair = from.u16(at)
                        at += 2
                        // The further in the piece, the more bits tell how far back to look.
                        var wide = 4
                        while (1 shl wide < out - start) wide++
                        val back = (pair shr (16 - wide)) + 1
                        val count = (pair and ((1 shl (16 - wide)) - 1)) + 3
                        if (back > out - start) throw IOException("Fichier compressé abîmé")
                        repeat(minOf(count, into.size - out)) { into[out] = into[out - back]; out++ }
                    }
                }
            }
            // The next piece starts on its own 4096 bytes, even if this one was short.
            at = end
            out = start + 4096
        }
    }
}
