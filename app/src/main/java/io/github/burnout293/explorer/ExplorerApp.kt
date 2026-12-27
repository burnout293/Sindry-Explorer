package io.github.burnout293.explorer

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import io.github.burnout293.explorer.data.ConfigStore
import io.github.burnout293.explorer.files.Bin
import io.github.burnout293.explorer.jobs.Jobs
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    /** Whether a page is in front of the user. */
    @Volatile var shown = false

    override val updates by lazy {
        Updates(
            this, scope,
            UpdateSetup(
                "Sindry Explorer", BuildConfig.VERSION_NAME, "burnout293/Sindry-Explorer", { "sindry-explorer-$it.apk" }, R.drawable.g_folder, { shown },
                { jobs.running.value.isNotEmpty() || !web.quiet() },
                { PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.UPDATES), PendingIntent.FLAG_IMMUTABLE) },
            ),
        )
    }

    override fun onCreate() {
        super.onCreate()
        updates.start()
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
