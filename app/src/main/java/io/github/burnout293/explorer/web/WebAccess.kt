package io.github.burnout293.explorer.web

import android.graphics.Bitmap
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import io.github.burnout293.explorer.ExplorerApp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.KnownPc
import io.github.burnout293.explorer.data.LookStyle
import io.github.burnout293.explorer.data.PcConfig
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.jobs.Job
import io.github.burnout293.explorer.system.Safe
import io.github.burnout293.explorer.ui.Look
import io.github.burnout293.explorer.ui.Pictures
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the phone shows about its web pages. */
data class WebState(
    /** The computer page is on. */
    val full: Boolean = false,
    /** What another phone can take; null when that page is off. */
    val gifts: List<Gift>? = null,
    val port: Int = 0,
    val token: String = "",
    /** On because the phone is on a chosen Wi-Fi: it goes off when it leaves. */
    val home: Boolean = false,
    /** Why it turned itself off. */
    val note: String? = null,
) {
    val on get() = full || gifts != null
}

/** Turns the pages for computers and other phones on and off. Nothing listens while both are off. */
class WebAccess(private val app: ExplorerApp) : Host {
    private val _state = MutableStateFlow(WebState())
    val state: StateFlow<WebState> = _state.asStateFlow()
    private var site: Site? = null
    private var server: HttpServer? = null
    private var seed: ByteArray? = null
    private var served = true
    private val pc get() = app.store.config.value.pc

    /** When a page last asked for anything, even by itself. */
    @Volatile var asked = 0L
        private set

    /** Told of each request, to keep the phone awake just as long as needed. */
    @Volatile var onAsk: () -> Unit = {}

    @Synchronized
    private fun open(): Site {
        site?.let { return it }
        val made = Site(this, full = false)
        val door = HttpServer(PORT) {
            checkIdle()
            asked = System.currentTimeMillis()
            onAsk()
            made.answer(it)
        }
        door.start()
        made.onSiege = { stop("Trop de codes faux : l’accès s’est éteint.") }
        dress(made)
        site = made
        server = door
        asked = System.currentTimeMillis()
        served = AccessService.start(app)
        return made
    }

    fun openPc() {
        val site = open()
        site.renew()
        site.full = true
        _state.value = _state.value.copy(full = true, home = app.arrival.home(), port = server!!.actual, token = site.token, note = null)
    }

    fun offer(gifts: List<Gift>) {
        val site = open()
        site.gifts = gifts
        _state.value = _state.value.copy(gifts = gifts, port = server!!.actual, token = site.token, note = null)
    }

    /** From the background; false when Android refuses the service that keeps the page alive. */
    fun openAlone(): Boolean {
        openPc()
        if (!served) stop()
        return served
    }

    /** The chosen Wi-Fi is gone. */
    fun leaveHome() {
        if (!_state.value.home) return
        _state.value = _state.value.copy(home = false)
        closePc("Éteint en quittant ton Wi-Fi.")
    }

    fun closePc(note: String? = null) {
        if (_state.value.home) app.arrival.closed()
        site?.full = false
        site?.renew()
        _state.value = _state.value.copy(full = false, home = false, note = note)
        if (!_state.value.on) stop(note)
    }

    fun closeGifts() {
        site?.gifts = null
        _state.value = _state.value.copy(gifts = null)
        if (!_state.value.on) stop()
    }

    /** Changes a setting of the page, at once if it is on. */
    fun set(change: (PcConfig) -> PcConfig) {
        app.store.edit { it.copy(pc = change(it.pc)) }
        site?.let(::dress)
    }

    private fun dress(site: Site) {
        site.seed = seed()
        site.word = Safe.unlock(pc.word)
        site.readOnly = pc.readOnly
        site.dav = pc.dav
        site.remember = pc.remember
        if (!pc.auto) _state.value = _state.value.copy(home = false)
    }

    /** The key of the codes, made at its first use. */
    @Synchronized
    fun seed(): ByteArray = seed ?: (Safe.unlock(pc.seed).takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.NO_WRAP) } ?: fresh()).also { seed = it }

    private fun fresh() = Totp.newSeed().also { made -> app.store.edit { it.copy(pc = it.pc.copy(seed = Safe.lock(Base64.encodeToString(made, Base64.NO_WRAP)))) } }

    /** Another key: the authenticator app must learn it, and every computer must type a code again. */
    @Synchronized
    fun renewSeed() {
        seed = fresh()
        set { it.copy(known = emptyList()) }
        site?.renew()
    }

    /** Empty for none. Whoever is in must come in again. */
    fun word(text: String) {
        set { it.copy(word = Safe.lock(text), known = emptyList(), dav = it.dav && text.isNotEmpty()) }
        site?.renew()
    }

    override fun known(mark: String) = System.currentTimeMillis().let { now -> pc.known.any { it.mark == mark && it.until > now } }

    override fun keep(mark: String, name: String) = set { pc ->
        val now = System.currentTimeMillis()
        pc.copy(known = (pc.known.filter { it.until > now } + KnownPc(mark, name, now + Site.KEPT)).takeLast(20))
    }

    override fun forget(mark: String) {
        if (pc.known.any { it.mark == mark }) set { it.copy(known = it.known.filterNot { k -> k.mark == mark }) }
    }

    override var wall: String
        get() = pc.wall
        set(value) = set { it.copy(wall = value) }
    override val photo get() = pc.photo
    private val picture get() = File(app.filesDir, "fond.jpg")

    /** Keeps a smaller copy, without the place and date that a photo may hold. */
    fun photo(bitmap: Bitmap) {
        val side = File(app.filesDir, "fond.tmp")
        side.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        if (!side.renameTo(picture)) throw IOException("fond")
        set { it.copy(photo = System.currentTimeMillis(), wall = Site.PHOTO) }
    }

    @Synchronized
    fun stop(note: String? = null) {
        if (_state.value.home) app.arrival.closed()
        val door = server
        site?.shut()
        server = null
        site = null
        _state.value = WebState(note = note)
        // Closing sockets is refused on the main thread.
        if (door != null) Thread { door.close() }.start()
        AccessService.stop(app)
    }

    /** Called now and then: nobody must leave the door open for the night. */
    fun checkIdle() {
        val site = site ?: return
        val now = _state.value
        val idle = System.currentTimeMillis() - site.used
        val most = if (now.full && now.home) pc.stay.minutes else 15
        if (most > 0 && idle > most * 60_000L) stop("Éteint après ${if (most < 60) "$most min" else "${most / 60} h"} sans activité.")
        else if (now.gifts != null && idle > 15 * 60_000L) closeGifts()
    }

    override fun drives(): List<Drive> = app.storage.drives.value + app.usb.state.value.open.values.flatten() + app.store.config.value.let { c -> c.servers.map { it.driveId } + c.clouds.map { it.driveId } }.mapNotNull { app.drives[it] }

    override fun start(title: String, work: (Job) -> Report): Job = app.jobs.start(title, work = work)

    override fun changed(drive: Drive, paths: List<String>) {
        if (drive is LocalDrive) app.storage.announce(paths.map(drive::file))
        app.jobs.changed()
    }

    override val version: Int get() = app.jobs.version.value

    override fun look(out: JsonObjectBuilder) {
        val style = app.store.config.value.style
        val look = Look.of(style, app.wallpaper.accent.value, true)
        fun css(c: androidx.compose.ui.graphics.Color) = c.toArgb().let { "rgba(${it shr 16 and 255},${it shr 8 and 255},${it and 255},${"%.3f".format(java.util.Locale.ROOT, (it ushr 24) / 255f)})" }
        out.put("name", Settings.Global.getString(app.contentResolver, "device_name")?.ifBlank { null } ?: Build.MODEL)
        out.put("style", if (style == LookStyle.GLASS) "GLASS" else "PLAIN")
        out.put("battery", app.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
        out.put("vars", buildJsonObject {
            put("page", css(look.page)); put("sheet", css(look.sheet)); put("card", css(look.card)); put("on", css(look.accent)); put("onink", css(look.onAccent))
            put("dim", css(look.dim)); put("rule", css(look.rule)); put("veil", css(look.veil))
        })
    }

    override fun asset(path: String): InputStream? = try {
        @Suppress("ResourceType") // A font is read as well as any raw file.
        if (path == "web/archivo.ttf") app.resources.openRawResource(R.font.archivo) else app.assets.open(path)
    } catch (_: IOException) {
        null
    }

    override fun thumb(drive: Drive, path: String, entry: Entry): ByteArray? {
        val file = (drive as? LocalDrive)?.file(path) ?: return null
        val kind = Kind.of(entry)
        if (kind != Kind.IMAGE && kind != Kind.VIDEO && kind != Kind.APP) return null
        val key = "${drive.id}/$path/${entry.time}"
        val picture = Pictures.cached(key) ?: runBlocking { Pictures.thumb(app, key, file, kind) } ?: return null
        return picture.asAndroidBitmap().bytes(kind == Kind.APP)
    }

    private fun Bitmap.bytes(clear: Boolean) = ByteArrayOutputStream().also { compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()

    override fun wallpaper(): ByteArray? = try {
        picture.readBytes()
    } catch (_: IOException) {
        null
    }

    fun gifts(place: Place, paths: List<String>): List<Gift> {
        val drive = app.drives[place.drive] ?: throw FilesException(Trouble.OFFLINE)
        return paths.map { Gift(drive, it, drive.stat(it) ?: throw FilesException(Trouble.MISSING)) }
    }

    private companion object {
        const val PORT = 8080
    }
}
