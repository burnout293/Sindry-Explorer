package io.github.burnout293.explorer.web

import android.app.WallpaperManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import io.github.burnout293.explorer.ExplorerApp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.LookStyle
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.jobs.Job
import io.github.burnout293.explorer.ui.Look
import io.github.burnout293.explorer.ui.Pictures
import java.io.ByteArrayOutputStream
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
    val code: String = "",
    val token: String = "",
    val readOnly: Boolean = false,
    val dav: Boolean = false,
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

    @Synchronized
    private fun open(): Site {
        site?.let { return it }
        val made = Site(this, full = false)
        val door = HttpServer(PORT) { made.answer(it) }
        door.start()
        made.onCode = { code -> if (code == null) stop("Trop de codes faux : l’accès s’est éteint.") else _state.value = _state.value.copy(code = code) }
        site = made
        server = door
        AccessService.start(app)
        return made
    }

    fun openPc() {
        val site = open()
        site.renew()
        site.full = true
        _state.value = _state.value.copy(full = true, port = server!!.actual, code = site.code, token = site.token, note = null)
    }

    fun offer(gifts: List<Gift>) {
        val site = open()
        site.gifts = gifts
        _state.value = _state.value.copy(gifts = gifts, port = server!!.actual, token = site.token, note = null)
    }

    fun closePc() {
        site?.full = false
        site?.renew()
        _state.value = _state.value.copy(full = false)
        if (!_state.value.on) stop()
    }

    fun closeGifts() {
        site?.gifts = null
        _state.value = _state.value.copy(gifts = null)
        if (!_state.value.on) stop()
    }

    fun readOnly(on: Boolean) {
        _state.value = _state.value.copy(readOnly = on)
        site?.readOnly = on
    }

    fun dav(on: Boolean) {
        _state.value = _state.value.copy(dav = on)
        site?.dav = on
    }

    @Synchronized
    fun stop(note: String? = null) {
        val door = server
        server = null
        site = null
        // The wishes stay for the next time.
        _state.value = WebState(readOnly = _state.value.readOnly, dav = _state.value.dav, note = note)
        // Closing sockets is refused on the main thread.
        if (door != null) Thread { door.close() }.start()
        AccessService.stop(app)
    }

    /** Called now and then: nobody must leave the door open for the night. */
    fun checkIdle() {
        val site = site ?: return
        if (System.currentTimeMillis() - site.used > IDLE) stop("Éteint après 15 min sans activité.")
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

    /** The wallpaper of the phone, when Android lets it be read; the page has its own otherwise. */
    override fun wallpaper(): ByteArray? = try {
        WallpaperManager.getInstance(app).drawable?.let { picture ->
            val part = (2400f / maxOf(picture.intrinsicWidth, picture.intrinsicHeight, 1)).coerceAtMost(1f)
            val bitmap = Bitmap.createBitmap((picture.intrinsicWidth * part).toInt().coerceAtLeast(1), (picture.intrinsicHeight * part).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            picture.setBounds(0, 0, bitmap.width, bitmap.height)
            picture.draw(Canvas(bitmap))
            bitmap.bytes(false)
        }
    } catch (_: RuntimeException) {
        null
    }

    fun gifts(place: Place, paths: List<String>): List<Gift> {
        val drive = app.drives[place.drive] ?: throw FilesException(Trouble.OFFLINE)
        return paths.map { Gift(drive, it, drive.stat(it) ?: throw FilesException(Trouble.MISSING)) }
    }

    private companion object {
        const val PORT = 8080
        const val IDLE = 15 * 60_000L
    }
}
