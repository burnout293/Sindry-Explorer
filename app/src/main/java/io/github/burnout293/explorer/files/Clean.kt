package io.github.burnout293.explorer.files

import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** What could be thrown away. Nothing here deletes anything. */
class Clean(
    val big: List<Pair<String, Entry>>,
    /** Files that are the same to the last byte, the oldest first. */
    val twins: List<List<Pair<String, Entry>>>,
    val apps: List<Pair<String, Entry>>,
    val idle: Idle,
) {
    /** What the copies beyond the first take. */
    val twinSize: Long get() = twins.sumOf { group -> group.drop(1).sumOf { it.second.size } }

    companion object {
        const val BIG = 100_000_000L

        /** Smaller ones are not worth the user's time. */
        private const val SMALL = 20_000L

        fun scan(drive: Drive, isInstalled: (String) -> Boolean, cancelled: () -> Boolean = { false }, onStep: (String) -> Unit = {}): Clean {
            val files = mutableListOf<Pair<String, Entry>>()
            val folders = Idle.Reader()
            onStep("Lecture des dossiers")
            drive.walk("") { path, entry ->
                if (cancelled()) throw CancellationException()
                if (path == Bin.FOLDER || path == "Android/data" || path == "Android/obb") return@walk false
                folders.see(path, entry)
                // A hidden file, such as .nomedia, is not junk.
                if (!entry.dir && !entry.hidden) files += path to entry
                true
            }
            return Clean(
                files.filter { it.second.size >= BIG }.sortedByDescending { it.second.size },
                twins(drive, files, cancelled, onStep),
                files.filter { (path, entry) -> Kind.of(entry) == Kind.APP && isInstalled(path) },
                folders.done(drive),
            )
        }

        private fun twins(drive: Drive, files: List<Pair<String, Entry>>, cancelled: () -> Boolean, onStep: (String) -> Unit): List<List<Pair<String, Entry>>> {
            fun split(groups: List<List<Pair<String, Entry>>>, limit: Long): List<List<Pair<String, Entry>>> = groups.flatMap { group ->
                group.groupBy { (path, entry) ->
                    onStep(entry.name)
                    mark(drive, path, limit, cancelled)
                }.filterKeys { it != null }.values.filter { it.size > 1 }
            }
            val same = files.filter { it.second.size >= SMALL }.groupBy { it.second.size }.values.filter { it.size > 1 }
            // Most files of the same size already differ in their first bytes: only the others are read whole.
            return split(split(same, 64 * 1024), Long.MAX_VALUE).map { group -> group.sortedWith(compareBy({ it.second.time }, { it.first.length }, { it.first })) }.sortedByDescending { it[0].second.size * (it.size - 1) }
        }

        private fun mark(drive: Drive, path: String, limit: Long, cancelled: () -> Boolean): String? = try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(256 * 1024)
            var left = limit
            drive.read(path).use { input ->
                while (left > 0) {
                    if (cancelled()) throw CancellationException()
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    left -= n
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: IOException) {
            null
        }
    }
}
