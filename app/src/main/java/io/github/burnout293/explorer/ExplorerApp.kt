package io.github.burnout293.explorer

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import io.github.burnout293.explorer.data.Backup
import io.github.burnout293.explorer.data.ConfigStore
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.data.SharedLook
import io.github.burnout293.explorer.files.Bin
import io.github.burnout293.explorer.jobs.Jobs
import io.github.burnout293.explorer.link.Crashes
import io.github.burnout293.explorer.link.Hub
import io.github.burnout293.explorer.system.Drives
import io.github.burnout293.explorer.system.Storage
import io.github.burnout293.explorer.system.Wallpaper
import io.github.burnout293.explorer.tiles.Quick
import io.github.burnout293.explorer.tiles.Tickets
import io.github.burnout293.explorer.update.UpdateHost
import io.github.burnout293.explorer.update.UpdateSetup
import io.github.burnout293.explorer.update.Updates
import io.github.burnout293.explorer.usb.Usb
import io.github.burnout293.explorer.web.Arrival
import io.github.burnout293.explorer.web.WebAccess
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class ExplorerApp : Application(), UpdateHost {
    val tickets = Tickets()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store by lazy { ConfigStore(this, scope) }
    val storage by lazy { Storage(this) }
    val drives by lazy { Drives(storage, store) }
    val jobs by lazy { Jobs(this, scope) }
    val usb by lazy { Usb(this, drives) }
    val web by lazy { WebAccess(this) }
    val arrival by lazy { Arrival(this) }
    val wallpaper by lazy { Wallpaper(this, scope) }

    /** The texts being changed and not saved yet: closing the app would lose them. */
    val drafts: MutableSet<Any> = ConcurrentHashMap.newKeySet()

    /** What closing the app now would cut, to follow "Pas maintenant : "; null when nothing. */
    fun doing(): String? = when {
        jobs.running.value.isNotEmpty() -> "des fichiers sont en cours de copie ou de rangement"
        web.state.value.gifts != null -> "l’Envoi QR est allumé"
        !web.quiet() -> "l’Accès PC est allumé"
        drafts.isNotEmpty() -> "un texte n’est pas enregistré"
        else -> null
    }

    private val _shared by lazy { MutableStateFlow(SharedLook.of(Hub.looked(this))) }

    /** The look Sindry Core gives to all the apps; null when this one keeps its own. */
    val shared: StateFlow<SharedLook?> get() = _shared

    fun askLook() {
        scope.launch(Dispatchers.IO) { _shared.value = SharedLook.of(Hub.look(this@ExplorerApp)) }
    }

    /** False when [text] is not a backup of this app; nothing changes then. */
    fun restore(text: String): Boolean {
        val backup = Backup.read(text) ?: return false
        val config = store.config.value
        // A folder of a network can only be known by its server; one of the phone, only once Android lets it be seen.
        fun there(place: Place): Boolean {
            val local = storage.drives.value.firstOrNull { it.id == place.drive }
            return when {
                place.drive == Storage.PHONE && !storage.allowed() -> true
                local != null -> local.stat(place.path)?.dir == true
                place.drive == Drives.ROOT -> config.root
                else -> place in config.favourites || config.servers.any { it.driveId == place.drive } || config.clouds.any { it.driveId == place.drive }
            }
        }
        val kept = backup.favourites.distinct().filter { runCatching { there(it) }.getOrDefault(false) }
        store.edit { backup.over(it, kept) }
        return true
    }

    /** Whether a page is in front of the user. */
    @Volatile var shown = false

    override val updates by lazy {
        Updates(
            this, scope,
            UpdateSetup(
                "Sindry Explorer", BuildConfig.VERSION_NAME, "burnout293/Sindry-Explorer", { "sindry-explorer-$it.apk" }, R.drawable.g_folder, { shown },
                { doing() != null },
                { PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.UPDATES), PendingIntent.FLAG_IMMUTABLE) },
                { Hub.relays(this) }, { Hub.relayed(this) },
            ),
        )
    }

    override fun onCreate() {
        super.onCreate()
        Crashes.watch(this, BuildConfig.VERSION_NAME)
        updates.start()
        askLook()
        Hub.watch(this, ::askLook)
        // Android starts the app without any page when a Wi-Fi comes.
        if (store.config.value.pc.auto) arrival.follow()
    }

    /** Android tells which tiles are in its panel. */
    fun addedTile(quick: Quick, there: Boolean) {
        if (quick.name in store.config.value.tiles != there) store.edit { it.copy(tiles = if (there) it.tiles + quick.name else it.tiles - quick.name) }
    }

    /** Erases what has waited long enough in the bins. */
    fun expireBins() {
        if (storage.allowed()) scope.launch(Dispatchers.IO) {
            storage.drives.value.filter { it.hasBin }.forEach { runCatching { Bin(it).expire(store.config.value.binDays) } }
        }
    }
}

/** A copy of a distant file, kept in the cache while it does not change there. */
fun ExplorerApp.cached(
    drive: io.github.burnout293.explorer.files.Drive, path: String, entry: io.github.burnout293.explorer.files.Entry,
    cancelled: () -> Boolean, onProgress: (io.github.burnout293.explorer.files.Progress) -> Unit,
): java.io.File {
    val key = Integer.toHexString("${drive.id}/$path/${entry.size}/${entry.time}".hashCode())
    val root = java.io.File(cacheDir, "ouverts")
    val dir = java.io.File(root, key).apply { mkdirs() }
    val file = java.io.File(dir, entry.name)
    if (file.exists()) return file
    // Keeps the cache from growing for ever.
    root.listFiles()?.filter { it != dir }?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach { it.deleteRecursively() }
    val here = io.github.burnout293.explorer.files.LocalDrive("cache", "Cache", dir, hasBin = false)
    val report = io.github.burnout293.explorer.files.Transfer(drive, listOf(path), here, "", false, null, cancelled, onProgress).run()
    report.failed.firstOrNull()?.let { throw io.github.burnout293.explorer.files.FilesException(it.second) }
    return file
}
