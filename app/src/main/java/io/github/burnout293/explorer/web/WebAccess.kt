package io.github.burnout293.explorer.web

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import io.github.burnout293.explorer.ExplorerApp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.BlockedPc
import io.github.burnout293.explorer.data.KnownPc
import io.github.burnout293.explorer.data.LookStyle
import io.github.burnout293.explorer.data.PcConfig
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.Transfer
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.jobs.Job
import io.github.burnout293.explorer.net.Around
import io.github.burnout293.explorer.system.Safe
import io.github.burnout293.explorer.ui.Look
import io.github.burnout293.explorer.ui.Pictures
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.Socket
import java.security.GeneralSecurityException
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
    /** Of the page for another phone, and of the PC page without encryption. */
    val port: Int = 0,
    /** Of the encrypted page; 0 without one. */
    val safePort: Int = 0,
    /** The name that this phone answers to; empty without one. */
    val name: String = "",
    val token: String = "",
    /** On because the phone is on a chosen Wi-Fi: it goes off when it leaves. */
    val home: Boolean = false,
    /** Why it turned itself off. */
    val note: String? = null,
) {
    val on get() = full || gifts != null

    /** Where the PC page is, by its address or name. */
    fun url(host: String) = if (safePort > 0) "https://$host:$safePort" else "http://$host:$port"
}

/** Turns the pages for computers and other phones on and off. Nothing listens while both are off. */
class WebAccess(private val app: ExplorerApp) : Host {
    private val _state = MutableStateFlow(WebState())
    val state: StateFlow<WebState> = _state.asStateFlow()
    private var site: Site? = null
    private var server: HttpServer? = null
    private var safe: HttpServer? = null
    private var name: LocalName? = null
    private val gate = Gate()
    private val alerts = Alerts(app)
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
        sweep()
        val made = Site(this, full = false, gate = gate)
        val door = HttpServer(PORT, null, ::welcome) { serve(made, it) }
        door.start()
        dress(made)
        site = made
        server = door
        asked = System.currentTimeMillis()
        served = AccessService.start(app)
        return made
    }

    private fun serve(site: Site, request: Request): Response {
        checkIdle()
        asked = System.currentTimeMillis()
        onAsk()
        return site.answer(request)
    }

    @Volatile private var own = 0L to emptySet<InetAddress>()

    /** Only from the local networks of the phone, or from itself: never from the mobile network. */
    private fun welcome(client: Socket): Boolean {
        val here = client.localAddress
        if (here.isLoopbackAddress || here in own.second) return true
        // The Wi-Fi may have just given another address.
        if (System.currentTimeMillis() - own.first > 2000) own = System.currentTimeMillis() to Around.own().toSet()
        return here in own.second
    }

    @Synchronized
    fun openPc() {
        val site = open()
        site.renew()
        if (pc.https && safe == null) {
            val door = HttpServer(SAFE_PORT, cert().context(), ::welcome) { serve(site, it) }
            door.start()
            safe = door
        }
        site.safePort = safe?.actual ?: 0
        site.full = true
        _state.value = _state.value.copy(full = true, home = app.arrival.home(), port = server!!.actual, safePort = site.safePort, token = site.token, note = null)
        if (name == null) name = LocalName(Around::own) { found -> _state.value = _state.value.copy(name = found) }
    }

    /** Encrypted or not: the page starts again, and whoever was in types the code again. */
    fun https(on: Boolean) {
        val was = _state.value
        set { it.copy(https = on) }
        if (!was.full) return
        stop(forNow = true)
        openPc()
        was.gifts?.let(::offer)
    }

    private var made: Cert? = null

    /** The identity of the phone, made once: browsers and computers know it again. */
    @Synchronized
    fun cert(): Cert = made ?: (stored() ?: freshCert()).also { made = it }

    private fun stored(): Cert? = try {
        val key = Safe.unlock(pc.certKey)
        if (key.isEmpty()) null else Cert.read(Base64.decode(pc.cert, Base64.NO_WRAP), Base64.decode(key, Base64.NO_WRAP)).takeIf { it.certificate.notAfter.time > System.currentTimeMillis() }
    } catch (e: GeneralSecurityException) {
        Log.w("WebAccess", "Certificate made again", e)
        null
    }

    private fun freshCert() = Cert.make(LocalName.NAMES, Around.own()).also { cert ->
        app.store.edit { it.copy(pc = it.pc.copy(cert = Base64.encodeToString(cert.certificate.encoded, Base64.NO_WRAP), certKey = Safe.lock(Base64.encodeToString(cert.key.encoded, Base64.NO_WRAP)))) }
    }

    override fun certificate(): ByteArray? = if (_state.value.safePort > 0) cert().certificate.encoded else null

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
        site?.safePort = 0
        safe?.let { door -> Thread { door.close() }.start() }
        safe = null
        name?.close()
        name = null
        _state.value = _state.value.copy(full = false, home = false, note = note, safePort = 0, name = "")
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

    override fun blocked(who: Who) = pc.blocked.any { it.from == who.from || (who.mark.isNotEmpty() && it.mark == who.mark) }

    override fun block(who: Who) {
        set { it.copy(blocked = (it.blocked.filterNot { b -> b.from == who.from } + BlockedPc(who.from, who.mark, who.name, System.currentTimeMillis())).takeLast(100)) }
        alerts.tell(Alerts.BLOCKED, "Appareil bloqué", "10 codes faux depuis ${who.from} (${who.name}). Touche pour gérer.")
    }

    override fun paused(who: Who) = alerts.tell(Alerts.BLOCKED, "Appareil bloqué 5 minutes", "5 codes faux depuis ${who.from} (${who.name}).")

    fun waiting() = gate.waiting()

    fun forgive(from: String) {
        val mark = pc.blocked.firstOrNull { it.from == from }?.mark.orEmpty()
        set { it.copy(blocked = it.blocked.filterNot { b -> b.from == from }) }
        gate.forgive(from, mark)
    }

    override fun came(who: Who) = alerts.tell(Alerts.CAME, "Nouveau PC connecté", "${who.name}, ${who.from}. Touche pour gérer.")

    fun seen() = site?.takeIf { _state.value.full }?.seen().orEmpty()
    fun cut(mark: String) { site?.cut(mark) }

    /** Android lets any app fill the clipboard, but only the one on screen read it. */
    override fun clip(text: String) {
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Accès PC", text))
        alerts.tell(Alerts.TEXT, "Texte reçu du PC", "Il est prêt à coller.")
    }

    fun offerText(text: String) { site?.offerText(text) }

    @Suppress("DEPRECATION") // Its replacement needs a callback that only lives while a page is open.
    override val wifi: String get() {
        val info = app.getSystemService(WifiManager::class.java).connectionInfo ?: return ""
        if (info.linkSpeed <= 0 || info.frequency <= 0) return ""
        return "Wi-Fi ${if (info.frequency < 3000) "2,4" else if (info.frequency < 5925) "5" else "6"} GHz, ${info.linkSpeed} Mbit/s"
    }

    // The files being received, written down so that a brutal end of the app leaves nothing behind.
    private val notes by lazy { app.getSharedPreferences("envois", Context.MODE_PRIVATE) }

    override fun pending(drive: Drive, path: String, on: Boolean) = notes.edit(commit = on) { if (on) putString("${drive.id}|$path", "") else remove("${drive.id}|$path") }

    private fun sweep() {
        val left = notes.all.keys.toList()
        if (left.isNotEmpty()) Thread {
            for (note in left) {
                val path = note.substringAfter('|')
                val drive = drives().firstOrNull { it.id == note.substringBefore('|') } ?: continue
                val name = Paths.name(path)
                if (name.startsWith(Transfer.PART) && name.endsWith(".part")) try {
                    if (drive.stat(path)?.dir == false) drive.delete(path)
                } catch (_: IOException) {
                    continue
                }
                notes.edit { remove(note) }
            }
        }.start()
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
    fun stop(note: String? = null, forNow: Boolean = false) {
        // Turned off on this Wi-Fi: it stays so until the next arrival.
        if (_state.value.home && !forNow) app.arrival.closed()
        val doors = listOfNotNull(server, safe)
        val gone = site
        name?.close()
        name = null
        server = null
        safe = null
        site = null
        _state.value = WebState(note = note)
        // Closing sockets is refused on the main thread.
        gone?.let { it.full = false; it.gifts = null; it.renew() }
        if (doors.isNotEmpty()) Thread { gone?.shut(); doors.forEach { it.close() } }.start()
        AccessService.stop(app)
    }

    /**
     * Whether closing the app would cut nobody: all is off, or the PC page turned on by itself, as it will again,
     * and has not been used for a while.
     */
    fun quiet(): Boolean = _state.value.run { !on || home && gifts == null && System.currentTimeMillis() - (site?.used ?: 0) > QUIET }

    /** Called now and then: nobody must leave the door open for the night. */
    fun checkIdle() {
        val site = site ?: return
        site.tidy()
        val now = _state.value
        if (now.home) app.arrival.recheck()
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
        val shared = app.shared.value
        val style = shared?.style ?: app.store.config.value.style
        val look = Look.of(style, shared?.color ?: app.wallpaper.accent.value, true)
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
        const val SAFE_PORT = 8443
        const val QUIET = 15 * 60_000L
    }
}
