package io.github.burnout293.explorer.web

import io.github.burnout293.explorer.files.Bin
import io.github.burnout293.explorer.files.Clash
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Transfer
import io.github.burnout293.explorer.files.Trouble
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Files on their way to the phone. Each is written under a temporary name, compared with what was sent, then put in
 * its place. A big one comes in pieces that each carry their print: a damaged or lost piece is sent again, alone.
 */
class Uploads(private val host: Host, private val alive: () -> Unit) {
    class Goal(val temp: String, val target: String)

    private inner class Coming(val drive: Drive, val goal: Goal, val size: Long, val time: Long?, val replace: Boolean) {
        val lock = Object()
        val out: OutputStream = drive.write(goal.temp, size)
        val print: MessageDigest = MessageDigest.getInstance("SHA-256")
        var at = 0L
        var over = false
        @Volatile var last = System.currentTimeMillis()

        fun drop() = synchronized(lock) {
            if (over) return
            over = true
            lock.notifyAll()
            runCatching { out.close() }
            runCatching { drive.delete(goal.temp) }
            host.pending(drive, goal.temp, false)
        }
    }

    private val coming = ConcurrentHashMap<String, Coming>()

    /** Answers already given: a page that lost one asks again, and nothing must be done twice. */
    private val given: MutableMap<String, String> = Collections.synchronizedMap(object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 500
    })
    private val doing = ConcurrentHashMap<String, Any>()

    /** Runs [work] once for each [id]; the same question again gets the same answer. */
    fun once(id: String?, work: () -> String): String {
        if (id.isNullOrEmpty()) return work()
        return synchronized(doing.computeIfAbsent(id) { Any() }) {
            try {
                given[id] ?: work().also { given[id] = it }
            } finally {
                doing.remove(id)
            }
        }
    }

    /** Where the file will go; null when it must be left out. Makes the folders on the way. */
    private fun goal(drive: Drive, path: String, clash: Clash?, size: Long): Goal? {
        val dir = Paths.parent(path)
        Paths.parts(path).forEach { part -> Paths.problem(part)?.let { throw HttpError(400, it) } }
        var made = ""
        Paths.parts(dir).forEach {
            made = Paths.join(made, it)
            val there = drive.stat(made)
            // Two files of one folder may arrive together.
            if (there == null) try { drive.makeDir(made) } catch (e: IOException) { if (drive.stat(made)?.dir != true) throw e } else if (!there.dir) throw FilesException(Trouble.EXISTS)
        }
        val old = drive.stat(path)
        var target = path
        if (old != null) when (clash) {
            null -> throw FilesException(Trouble.EXISTS)
            Clash.SKIP -> return null
            Clash.REPLACE -> if (old.dir) throw FilesException(Trouble.EXISTS)
            Clash.BOTH -> target = beside(drive, path)
        }
        val free = drive.space()?.free
        if (free != null && size > free) throw FilesException(Trouble.FULL)
        return Goal(Paths.join(dir, Transfer.PART + Site.random().take(16) + ".part"), target)
    }

    private fun beside(drive: Drive, path: String): String {
        val dir = Paths.parent(path)
        val taken = drive.list(dir).mapTo(HashSet()) { it.name.lowercase() }
        return Paths.join(dir, Paths.free(Paths.name(path), false) { it.lowercase() in taken })
    }

    /** The complete temporary file, read again and compared, takes its name. */
    private fun settle(drive: Drive, goal: Goal, size: Long, time: Long?, replace: Boolean, print: ByteArray): String {
        val written = drive.stat(goal.temp) ?: throw FilesException(Trouble.FAILED)
        if (written.size >= 0 && written.size != size) throw FilesException(Trouble.DIFFERENT)
        // A distant drive would have to send it all back: its own checks and the size must do.
        if ((drive is LocalDrive || drive.id.startsWith("usb")) && !print(drive, goal.temp, alive).contentEquals(print)) throw FilesException(Trouble.DIFFERENT, null, "Le fichier enregistré ne correspond pas à celui du PC")
        if (time != null) runCatching { drive.setTime(goal.temp, time) }
        var target = goal.target
        synchronized(this) {
            if (drive.stat(target) != null) {
                // The replaced file can still be found in the bin; one that came meanwhile is left alone.
                if (!replace) target = beside(drive, target) else if (drive.hasBin) Bin(drive).put(target) else drive.delete(target)
            }
            drive.rename(goal.temp, target)
        }
        host.pending(drive, goal.temp, false)
        host.changed(drive, listOf(target))
        return Paths.name(target)
    }

    /** A file in one go. [wanted] is its print, when the sender knows it. The name it got, or null when it was left out. */
    fun receive(request: Request, drive: Drive, path: String, clash: Clash?, wanted: String? = null): String? {
        val goal = goal(drive, path, clash, request.length) ?: return null
        val print = MessageDigest.getInstance("SHA-256")
        host.pending(drive, goal.temp, true)
        try {
            var size = 0L
            val out = drive.write(goal.temp, request.length)
            var whole = false
            try {
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val n = request.body.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    print.update(buffer, 0, n)
                    size += n
                    alive()
                }
                whole = true
            } finally {
                if (whole) out.close() else runCatching { out.close() }
            }
            val got = print.digest()
            if (wanted != null && !Site.same(got.hex(), wanted)) throw HttpError(422, "Fichier abîmé en route")
            return settle(drive, goal, size, request["t"]?.toLongOrNull(), clash == Clash.REPLACE, got)
        } catch (e: Throwable) {
            runCatching { drive.delete(goal.temp) }
            host.pending(drive, goal.temp, false)
            throw e
        }
    }

    /** Opens the way for a file in pieces; null when it must be left out. */
    fun begin(drive: Drive, path: String, clash: Clash?, size: Long, time: Long?): String? {
        tidy()
        if (coming.size >= 24) throw HttpError(429, "Trop d’envois à la fois")
        val goal = goal(drive, path, clash, size) ?: return null
        host.pending(drive, goal.temp, true)
        val id = Site.random()
        coming[id] = Coming(drive, goal, size, time, clash == Clash.REPLACE)
        return id
    }

    /** One piece. The page sends the next before the answer to this one: a piece early waits for its turn. */
    fun piece(request: Request, id: String?, at: Long, wanted: String) {
        val one = coming[id] ?: throw HttpError(404, "Cet envoi n’existe plus")
        val size = request.length
        if (size !in 1..PIECE || at < 0 || at + size > one.size) throw HttpError(400)
        val bytes = ByteArray(size.toInt())
        var n = 0
        while (n < bytes.size) { val r = request.body.read(bytes, n, bytes.size - n); if (r < 0) throw HttpError(400); n += r; one.last = System.currentTimeMillis(); alive() }
        if (!Site.same(MessageDigest.getInstance("SHA-256").digest(bytes).hex(), wanted)) throw HttpError(422, "Morceau abîmé en route")
        synchronized(one.lock) {
            val end = System.currentTimeMillis() + 20_000
            while (!one.over && one.at < at) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) throw HttpError(409, "Il manque le morceau précédent")
                one.lock.wait(left)
            }
            if (one.over) throw HttpError(404, "Cet envoi n’existe plus")
            // Already here: only the answer was lost.
            if (at + size <= one.at) return
            if (at != one.at) throw HttpError(409)
            try {
                one.out.write(bytes)
            } catch (e: IOException) {
                coming.remove(id)
                one.drop()
                throw e
            }
            one.print.update(bytes)
            one.at += size
            one.last = System.currentTimeMillis()
            one.lock.notifyAll()
        }
    }

    fun end(id: String?): String {
        val one = coming[id] ?: throw HttpError(404, "Cet envoi n’existe plus")
        synchronized(one.lock) {
            if (one.over) throw HttpError(404, "Cet envoi n’existe plus")
            if (one.at != one.size) throw HttpError(409, "Le fichier n’est pas complet")
            coming.remove(id)
            try {
                one.out.close()
                return settle(one.drive, one.goal, one.size, one.time, one.replace, one.print.digest()).also { one.over = true }
            } catch (e: IOException) {
                one.drop()
                throw e
            }
        }
    }

    fun drop(id: String?) {
        coming.remove(id)?.drop()
    }

    /** Forgets the files whose page has gone. */
    fun tidy(age: Long = 15 * 60_000L) {
        val old = System.currentTimeMillis() - age
        coming.entries.filter { it.value.last <= old }.forEach { drop(it.key) }
    }

    companion object {
        const val PIECE = 4L * 1024 * 1024

        fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

        fun print(drive: Drive, path: String, alive: () -> Unit = {}, step: (Int) -> Unit = {}): ByteArray {
            val print = MessageDigest.getInstance("SHA-256")
            drive.read(path).use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    print.update(buffer, 0, n)
                    alive()
                    step(n)
                }
            }
            return print.digest()
        }
    }
}
