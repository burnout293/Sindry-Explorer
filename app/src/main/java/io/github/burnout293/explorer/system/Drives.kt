package io.github.burnout293.explorer.system

import io.github.burnout293.explorer.cloud.drive
import io.github.burnout293.explorer.cloud.pass
import io.github.burnout293.explorer.data.ConfigStore
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.RootDrive
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap

/** Every drive the app can open now, by its id. Servers are only reached when something is asked of them. */
class Drives(private val storage: Storage, private val store: ConfigStore) {
    private val others = ConcurrentHashMap<String, Drive>()

    operator fun get(id: String): Drive? = storage.drives.value.firstOrNull { it.id == id } ?: others[id] ?: make(id)

    private fun make(id: String): Drive? {
        val config = store.config.value
        val made = when {
            id == ROOT && config.root -> RootDrive(readOnly = !config.rootWrite)
            else -> config.servers.firstOrNull { it.driveId == id }?.let { server ->
                server.drive(Safe.unlock(server.secret)) { print -> store.edit { c -> c.copy(servers = c.servers.map { if (it.id == server.id) it.copy(print = print) else it }) } }
            } ?: config.clouds.firstOrNull { it.driveId == id }?.let { cloud ->
                cloud.drive(config.pass(cloud.service) ?: return null) { pass -> store.edit { c -> c.copy(clouds = c.clouds.map { if (it.id == cloud.id) it.copy(pass = pass) else it }) } }
            }
        } ?: return null
        return others.putIfAbsent(id, made) ?: made
    }

    fun add(drive: Drive) {
        others[drive.id] = drive
    }

    fun remove(id: String) {
        val old = others.remove(id) as? Closeable ?: return
        // Says goodbye to the server, which must not hold the screen.
        Thread { runCatching { old.close() } }.start()
    }

    companion object {
        const val ROOT = "root"
    }
}
