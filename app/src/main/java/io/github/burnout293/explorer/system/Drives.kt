package io.github.burnout293.explorer.system

import io.github.burnout293.explorer.files.Drive
import java.util.concurrent.ConcurrentHashMap

/** Every drive the app can open now, by its id. */
class Drives(private val storage: Storage) {
    private val others = ConcurrentHashMap<String, Drive>()

    operator fun get(id: String): Drive? = storage.drives.value.firstOrNull { it.id == id } ?: others[id]

    fun add(drive: Drive) {
        others[drive.id] = drive
    }

    fun remove(id: String) {
        (others.remove(id) as? java.io.Closeable)?.runCatching { close() }
    }
}
