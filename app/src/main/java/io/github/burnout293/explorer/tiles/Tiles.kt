package io.github.burnout293.explorer.tiles

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Environment
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.burnout293.explorer.ExplorerApp
import io.github.burnout293.explorer.MainActivity
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.system.Storage
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A tile that tells the truth whenever the panel is open: Android wakes it at each opening, and it follows
 * the app while it is seen. An "active" tile would keep its last state after a restart of the phone.
 */
abstract class QuickTile(private val quick: Quick) : TileService() {
    protected val app get() = application as ExplorerApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var seen: Job? = null

    /** Shows the tile, again and again if what it shows can change. */
    protected abstract suspend fun watch()

    /** False when the tile has nothing to turn off. */
    protected open fun turnOff(): Boolean = false
    protected open val turnsOn get() = false

    override fun onTileAdded() = app.addedTile(quick, true)

    override fun onTileRemoved() = app.addedTile(quick, false)

    override fun onStartListening() {
        app.addedTile(quick, true)
        seen?.cancel()
        seen = scope.launch { watch() }
    }

    override fun onStopListening() {
        seen?.cancel()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        // Closing a door is always allowed, even on a locked phone.
        if (turnOff()) return
        open()
    }

    protected fun show(on: Boolean, subtitle: String?) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = quick.title
        tile.icon = Icon.createWithResource(this, quick.glyph)
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = subtitle
        tile.updateTile()
    }

    /**
     * The screen does the rest once the phone and the app are unlocked: turning on from here would go round the lock.
     * Not through unlockAndRun: Android often makes the tile anew while the code is typed, and forgets what was to be run.
     * From Android 14 on, the system asks for the code before it opens; earlier, the screen does.
     */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.TICKET, app.tickets.make(Wish(quick, turnsOn)))
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 100 + quick.ordinal, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
    }
}

class PcTile : QuickTile(Quick.PC) {
    override val turnsOn get() = true
    override suspend fun watch() = app.web.state.collect { show(it.full, if (it.full) "Allumé" else if (app.storage.allowed()) "Éteint" else Subtitles.NO_ACCESS) }

    override fun turnOff(): Boolean = app.web.state.value.full.also { if (it) app.web.closePc() }
}

class SendTile : QuickTile(Quick.SEND) {
    override suspend fun watch() = app.web.state.collect {
        val gifts = it.gifts
        show(gifts != null, if (gifts == null) if (app.storage.allowed()) "Vers un téléphone" else Subtitles.NO_ACCESS else if (isLocked) "Allumé" else Subtitles.gifts(gifts.size))
    }

    override fun turnOff(): Boolean = (app.web.state.value.gifts != null).also { if (it) app.web.closeGifts() }
}

class FindTile : QuickTile(Quick.FIND) {
    override suspend fun watch() = show(false, if (app.storage.allowed()) "Par son nom" else Subtitles.NO_ACCESS)
}

class DownloadsTile : QuickTile(Quick.DOWNLOADS) {
    override suspend fun watch() = app.jobs.version.collect {
        val note = if (!app.storage.allowed()) Subtitles.NO_ACCESS else if (isLocked) null else withContext(Dispatchers.IO) {
            try {
                app.drives[Storage.PHONE]?.list(Environment.DIRECTORY_DOWNLOADS)?.today(System.currentTimeMillis(), ZoneId.systemDefault())?.let(Subtitles::arrived)
            } catch (_: IOException) {
                null
            }
        }
        show(false, note)
    }
}

class CleanTile : QuickTile(Quick.CLEAN) {
    override suspend fun watch() = app.jobs.version.collect {
        val free = withContext(Dispatchers.IO) { app.drives[Storage.PHONE]?.space()?.free }
        show(false, if (!app.storage.allowed()) Subtitles.NO_ACCESS else free?.let { "${Texts.size(it)} libres" })
    }
}
