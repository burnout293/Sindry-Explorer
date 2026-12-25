package io.github.burnout293.explorer.files

import java.io.IOException
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The bin of a drive: a hidden folder at its root, so that throwing away is an instant rename. Each thing has
 * its own folder, and beside it a note that says where it came from.
 */
class Bin(private val drive: Drive) {
    @Serializable
    private data class Note(val from: String, val time: Long)

    data class Item(val id: String, val entry: Entry, val from: String, val time: Long)

    fun put(path: String, now: Long = System.currentTimeMillis()): String {
        require(path.isNotEmpty() && !Paths.isInside(path, FOLDER))
        prepare()
        val id = UUID.randomUUID().toString()
        // The note first: if the phone stops between the two, nothing is lost.
        drive.write("$FOLDER/$id.json").use { it.write(Json.encodeToString(Note(path, now)).encodeToByteArray()) }
        try {
            drive.makeDir("$FOLDER/$id")
            drive.rename(path, "$FOLDER/$id/${Paths.name(path)}")
        } catch (e: IOException) {
            runCatching { drive.delete("$FOLDER/$id") }
            runCatching { drive.delete("$FOLDER/$id.json") }
            throw e
        }
        return id
    }

    fun list(): List<Item> {
        if (drive.stat(FOLDER) == null) return emptyList()
        return drive.list(FOLDER).filter { it.dir }.mapNotNull { box ->
            val entry = drive.list("$FOLDER/${box.name}").firstOrNull() ?: return@mapNotNull null
            val note = try {
                drive.read("$FOLDER/${box.name}.json").use { Json.decodeFromString<Note>(it.readBytes().decodeToString()) }
            } catch (_: Exception) {
                // Its note is gone: still shown, and put back at the root.
                Note(entry.name, box.time)
            }
            Item(box.name, entry, note.from, note.time)
        }.sortedByDescending { it.time }
    }

    /** Returns where it went: its old place, or beside it when the name was taken since. */
    fun restore(item: Item): String {
        val dir = Paths.parent(item.from)
        var made = ""
        Paths.parts(dir).forEach {
            made = Paths.join(made, it)
            if (drive.stat(made) == null) drive.makeDir(made)
        }
        val taken = drive.list(dir).mapTo(HashSet()) { it.name.lowercase() }
        val name = Paths.name(item.from).let { if (it.lowercase() in taken) Paths.free(it, item.entry.dir) { n -> n.lowercase() in taken } else it }
        val target = Paths.join(dir, name)
        drive.rename("$FOLDER/${item.id}/${item.entry.name}", target)
        forget(item)
        return target
    }

    fun erase(item: Item) {
        drive.deleteTree("$FOLDER/${item.id}/${item.entry.name}")
        forget(item)
    }

    /** Erases what has waited for more than [days]. */
    fun expire(days: Int, now: Long = System.currentTimeMillis()): Int {
        if (days <= 0) return 0
        val old = list().filter { now - it.time > days * DAY }
        old.forEach(::erase)
        return old.size
    }

    private fun forget(item: Item) {
        drive.delete("$FOLDER/${item.id}")
        runCatching { drive.delete("$FOLDER/${item.id}.json") }
    }

    private fun prepare() {
        if (drive.stat(FOLDER) != null) return
        drive.makeDir(FOLDER)
        // Keeps deleted photos out of the gallery.
        drive.write("$FOLDER/.nomedia").close()
    }

    companion object {
        const val FOLDER = ".SindryCorbeille"
        const val DAY = 24 * 60 * 60 * 1000L
    }
}
