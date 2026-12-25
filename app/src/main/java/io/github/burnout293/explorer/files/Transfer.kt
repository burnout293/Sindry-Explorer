package io.github.burnout293.explorer.files

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException
import java.util.zip.CRC32

/** What to do when a name is already taken at the destination. */
enum class Clash { BOTH, SKIP, REPLACE }

data class Progress(val name: String = "", val files: Int = 0, val filesDone: Int = 0, val bytes: Long = 0, val bytesDone: Long = 0, val checking: Boolean = false)

data class Report(val done: Int, val skipped: Int, val failed: List<Pair<String, Trouble>>)

/**
 * Copies or moves files and folders, from a drive to the same one or another.
 *
 * The rules that protect files:
 * - without a [clash] choice, a taken name is a failure, never a replacement;
 * - a file is first written next to its destination under a temporary name;
 * - before the original of a move is deleted, the copy is read again and compared;
 * - a file never replaces a folder, nor the reverse.
 */
class Transfer(
    private val from: Drive,
    private val paths: List<String>,
    private val to: Drive,
    private val dir: String,
    private val move: Boolean,
    private val clash: Clash? = null,
    private val cancelled: () -> Boolean = { false },
    private val onProgress: (Progress) -> Unit = {},
) {
    private var progress = Progress()
    private var done = 0
    private var skipped = 0
    private val failed = mutableListOf<Pair<String, Trouble>>()
    private val buffer = ByteArray(256 * 1024)

    /** Names already taken at the destination: what to ask the user about. */
    fun clashes(): List<String> {
        if (from === to && paths.all { Paths.parent(it) == dir }) return emptyList()
        val taken = to.list(dir).mapTo(HashSet()) { it.name.lowercase() }
        return paths.map(Paths::name).filter { it.lowercase() in taken }
    }

    fun run(): Report {
        if (to.readOnly || (move && from.readOnly)) throw FilesException(Trouble.DENIED)
        val instant = move && from === to
        if (!instant) measure()
        for (path in paths) {
            stopIfCancelled()
            try {
                one(path, instant)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                failed += Paths.name(path) to e.trouble()
                if (e.trouble() == Trouble.FULL || e.trouble() == Trouble.OFFLINE) break
            }
        }
        return Report(done, skipped, failed)
    }

    private fun measure() {
        var files = 0
        var bytes = 0L
        fun add(entry: Entry) {
            stopIfCancelled()
            if (!entry.dir) {
                files++
                bytes += entry.size.coerceAtLeast(0)
            }
        }
        for (path in paths) {
            val entry = from.stat(path) ?: continue
            add(entry)
            if (entry.dir && !entry.link) from.walk(path) { _, child -> add(child); true }
        }
        progress = progress.copy(files = files, bytes = bytes)
        onProgress(progress)
        val free = to.space()?.free
        if (free != null && free < bytes) throw FilesException(Trouble.FULL)
    }

    private fun one(path: String, instant: Boolean) {
        val entry = from.stat(path) ?: throw FilesException(Trouble.MISSING)
        val here = from === to && Paths.parent(path) == dir
        if (here && move) {
            skipped++
            return
        }
        if (from === to && entry.dir && Paths.isInside(dir, path)) throw FilesException(Trouble.INSIDE)
        var name = Paths.name(path)
        val existing = to.stat(Paths.join(dir, name))
        if (existing != null) when (if (here) Clash.BOTH else clash ?: throw FilesException(Trouble.EXISTS)) {
            Clash.BOTH -> {
                val taken = to.list(dir).mapTo(HashSet()) { it.name.lowercase() }
                name = Paths.free(name, entry.dir) { it.lowercase() in taken }
            }
            Clash.SKIP -> if (!entry.dir || !existing.dir) {
                skipped++
                return
            }
            Clash.REPLACE -> if (entry.dir != existing.dir) throw FilesException(Trouble.EXISTS)
        }
        val target = Paths.join(dir, name)
        if (instant && to.stat(target) == null) {
            try {
                from.rename(path, target)
                done++
                return
            } catch (e: FilesException) {
                // Two shares of one server are two places: the files must travel.
                if (e.trouble != Trouble.UNSUPPORTED) throw e
            }
        }
        val before = failed.size
        tree(path, entry, target)
        if (failed.size == before) done++
    }

    private fun tree(path: String, entry: Entry, target: String) {
        stopIfCancelled()
        if (!entry.dir) return file(path, entry, target)
        // Following a link to a folder could turn in circles; copying what it points to would surprise.
        if (entry.link) throw FilesException(Trouble.UNSUPPORTED)
        // Listed before the copy is made: seen through another drive, it could be inside its own source.
        val children = from.list(path)
        val there = to.stat(target)
        if (there == null) to.makeDir(target) else if (!there.dir) throw FilesException(Trouble.EXISTS)
        for (child in children) {
            val source = Paths.join(path, child.name)
            try {
                tree(source, child, Paths.join(target, child.name))
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                failed += source to e.trouble()
                if (e.trouble() == Trouble.FULL || e.trouble() == Trouble.OFFLINE) throw e
            }
        }
        if (there == null) runCatching { to.setTime(target, entry.time) }
        // Only when nothing stayed behind: the drive refuses to delete a folder that is not empty.
        if (move && from.list(path).isEmpty()) from.delete(path)
    }

    private fun file(path: String, entry: Entry, target: String) {
        val existing = to.stat(target)
        if (existing != null) when {
            existing.dir || clash == null || clash == Clash.BOTH -> throw FilesException(Trouble.EXISTS)
            clash == Clash.SKIP -> {
                skipped++
                step(entry)
                return
            }
        }
        progress = progress.copy(name = entry.name, checking = false)
        onProgress(progress)
        val temp = Paths.join(Paths.parent(target), PART + java.lang.Long.toHexString(System.nanoTime()) + ".part")
        try {
            val (size, sum) = copy(path, temp)
            if (entry.size >= 0 && size != entry.size && !entry.link) throw FilesException(Trouble.DIFFERENT)
            val written = to.stat(temp) ?: throw FilesException(Trouble.FAILED)
            if (written.size >= 0 && written.size != size) throw FilesException(Trouble.DIFFERENT)
            if (move) {
                // Two drives may be two views of one place: deleting the "original" would then delete the copy.
                if (from !== to && from.stat(Paths.join(Paths.parent(path), Paths.name(temp))) != null) throw FilesException(Trouble.SAME)
                progress = progress.copy(checking = true)
                onProgress(progress)
                if (check(temp) != size to sum) throw FilesException(Trouble.DIFFERENT)
            }
            runCatching { to.setTime(temp, entry.time) }
            settle(temp, target, existing != null)
        } catch (e: Throwable) {
            runCatching { to.delete(temp) }
            throw e
        }
        if (move) from.delete(path)
        progress = progress.copy(filesDone = progress.filesDone + 1, checking = false)
        onProgress(progress)
    }

    /** Puts the finished copy in place. The replaced file is set aside until the new one is there. */
    private fun settle(temp: String, target: String, replace: Boolean) {
        if (!replace) return to.rename(temp, target)
        val old = temp.removeSuffix(".part") + ".old"
        to.rename(target, old)
        try {
            to.rename(temp, target)
        } catch (e: Throwable) {
            to.rename(old, target)
            throw e
        }
        to.delete(old)
    }

    private fun copy(path: String, temp: String): Pair<Long, Long> {
        val crc = CRC32()
        var size = 0L
        val input = from.read(path)
        var output: OutputStream? = null
        try {
            output = to.write(temp, from.stat(path)?.size ?: -1)
            while (true) {
                stopIfCancelled()
                val n = input.read(buffer)
                if (n < 0) break
                output.write(buffer, 0, n)
                crc.update(buffer, 0, n)
                size += n
                progress = progress.copy(bytesDone = progress.bytesDone + n)
                onProgress(progress)
            }
            // Closing is part of writing: many drives report a failure only then.
            val finished = output
            output = null
            finished.close()
        } finally {
            input.closeQuietly()
            output?.closeQuietly()
        }
        return size to crc.value
    }

    private fun check(path: String): Pair<Long, Long> {
        val crc = CRC32()
        var size = 0L
        to.read(path).use {
            while (true) {
                stopIfCancelled()
                val n = it.read(buffer)
                if (n < 0) break
                crc.update(buffer, 0, n)
                size += n
            }
        }
        return size to crc.value
    }

    private fun step(entry: Entry) {
        progress = progress.copy(filesDone = progress.filesDone + 1, bytesDone = progress.bytesDone + entry.size.coerceAtLeast(0))
        onProgress(progress)
    }

    private fun stopIfCancelled() {
        if (cancelled()) throw CancellationException()
    }

    companion object {
        const val PART = ".sindry-"
    }
}

private fun OutputStream.closeQuietly() = runCatching { close() }
private fun InputStream.closeQuietly() = runCatching { close() }
