package io.github.burnout293.explorer.files

import java.io.IOException
import java.util.Calendar
import java.util.concurrent.CancellationException

/** Folders with nothing in them, and folders where nothing changed for long. Nothing here deletes anything. */
class Idle(
    /** The top ones of those that are empty together. */
    val empty: List<Folder>,
    /** Every folder that holds files, with the date of the latest one, at any depth. */
    private val full: Map<String, Folder>,
) {
    /** [last] is the latest change of a file inside, at any depth. */
    data class Folder(val path: String, val last: Long, val size: Long, val files: Int) {
        val name get() = Paths.name(path)
    }

    /** The top folders where nothing changed since [limit], the oldest first. */
    fun old(limit: Long): List<Folder> {
        val old = full.filterValues { it.last in 1 until limit }
        return old.values.filter { Paths.parent(it.path) !in old }.sortedBy { it.last }
    }

    /** Fed with everything a walk meets. */
    class Reader {
        private val empty = LinkedHashSet<String>()
        private val full = LinkedHashMap<String, Folder>()

        private fun fill(path: String, last: Long, size: Long, files: Int) {
            var up = path
            while (up.isNotEmpty()) {
                val had = full[up]
                full[up] = Folder(up, maxOf(had?.last ?: 0, last), (had?.size ?: 0) + size, (had?.files ?: 0) + files)
                up = Paths.parent(up)
            }
        }

        fun see(path: String, entry: Entry) {
            if (entry.dir && !entry.link) empty += path
            // A file without a date may be from today.
            else fill(Paths.parent(path), if (entry.time > 0) entry.time else Long.MAX_VALUE, entry.size.coerceAtLeast(0), 1)
        }

        fun done(drive: Drive): Idle {
            // One that cannot be read may hold anything.
            empty.filter { it !in full }.forEach { path -> try { drive.list(path) } catch (_: IOException) { fill(path, Long.MAX_VALUE, 0, 0) } }
            val nothing = empty.filterTo(HashSet()) { it !in full && !kept(it) }
            return Idle(
                empty.filter { it in nothing && Paths.parent(it) !in nothing }.map { Folder(it, 0, 0, 0) },
                full.filterKeys { !kept(it) },
            )
        }
    }

    companion object {
        /** Folders that Android makes, or that the user expects to find. */
        private val USUAL = setOf(
            "alarms", "android", "audiobooks", "dcim", "documents", "download", "movies", "music", "notifications", "pictures", "podcasts", "recordings", "ringtones", "fonts",
        )

        /** Never offered, neither empty nor old: the usual folders, everything of Android and of the camera, and what is hidden. */
        fun kept(path: String): Boolean {
            val parts = Paths.parts(path)
            val top = parts.first().lowercase()
            return parts.size == 1 && top in USUAL || top == "android" || top == "dcim" || parts.any { it.startsWith(".") }
        }

        fun scan(drive: Drive, cancelled: () -> Boolean = { false }): Idle {
            val reader = Reader()
            drive.walk("") { path, entry ->
                if (cancelled()) throw CancellationException()
                if (path == Bin.FOLDER || path == "Android") return@walk false
                reader.see(path, entry)
                true
            }
            return reader.done(drive)
        }

        /** The date [months] before [now], by the calendar. */
        fun before(months: Int, now: Long = System.currentTimeMillis()): Long = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.MONTH, -months) }.timeInMillis
    }
}
