package io.github.burnout293.explorer

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.storage.StorageManager
import io.github.burnout293.explorer.data.Backup
import io.github.burnout293.explorer.data.Badge
import io.github.burnout293.explorer.data.Config
import io.github.burnout293.explorer.data.LookStyle
import io.github.burnout293.explorer.data.PcConfig
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.data.SharedLook
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.link.Crashes
import io.github.burnout293.explorer.data.key
import io.github.burnout293.explorer.link.Hub
import io.github.burnout293.explorer.net.Protocol
import io.github.burnout293.explorer.net.Server
import java.io.File
import java.util.concurrent.CountDownLatch
import org.json.JSONArray
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager
import org.robolectric.shadows.ShadowBinder
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.StorageVolumeBuilder
import org.robolectric.annotation.Config as Setup

/** Robolectric says yes to everyone: here, only an app is of its own family. */
@Implements(className = "android.app.ApplicationPackageManager")
class Signed : ShadowApplicationPackageManager() {
    @Implementation
    override fun checkSignatures(one: Int, other: Int) = if (one == other) PackageManager.SIGNATURE_MATCH else PackageManager.SIGNATURE_NO_MATCH

    @Implementation
    override fun checkSignatures(one: String, other: String) = if (foreign) PackageManager.SIGNATURE_NO_MATCH else PackageManager.SIGNATURE_MATCH

    companion object {
        /** The app that bears the name of Core is signed by someone else. */
        var foreign = false
    }
}

/** Android lets this app see the files. */
@Implements(Environment::class)
class Allowed : ShadowEnvironment() {
    companion object {
        @JvmStatic
        @Implementation
        fun isExternalStorageManager() = true
    }
}

/** Sindry Core, as the contract describes it. */
class PretendCore : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?) = Bundle().apply {
        putBoolean("ok", !broken)
        if (method == "relay") putBoolean("on", relays) else {
            putBoolean("on", style != null)
            putString("style", style)
            color?.let { putInt("color", it) }
        }
    }

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        var broken = false
        var relays = false
        var style: String? = null
        var color: Int? = null

        fun install(app: ExplorerApp, relays: Boolean = false, style: String? = null, color: Int? = null) {
            this.broken = false
            this.relays = relays
            this.style = style
            this.color = color
            shadowOf(app.packageManager).installPackage(PackageInfo().apply {
                packageName = Hub.CORE
                applicationInfo = ApplicationInfo().apply {
                    packageName = Hub.CORE
                    enabled = true
                }
            })
            Robolectric.buildContentProvider(PretendCore::class.java).create(Hub.AUTHORITY)
        }
    }
}

/** What Sindry Core and this app say to each other. */
@RunWith(RobolectricTestRunner::class)
@Setup(application = ExplorerApp::class, sdk = [36], shadows = [Signed::class, Allowed::class])
class CoreTest {
    private val app get() = RuntimeEnvironment.getApplication() as ExplorerApp

    /** The files of the phone. */
    private lateinit var files: File

    @Before
    fun prepare() {
        files = File(app.cacheDir, "phone").apply { mkdirs() }
        val volume = StorageVolumeBuilder("primary", files, "phone", Process.myUserHandle(), Environment.MEDIA_MOUNTED).setIsPrimary(true).build()
        shadowOf(app.getSystemService(StorageManager::class.java)).run { resetStorageVolumeList(); addStorageVolume(volume) }
        app.storage.refresh()
    }

    @After
    fun close() {
        ShadowBinder.reset()
        Signed.foreign = false
    }

    /** As Core asks it. */
    private fun ask(method: String, file: File? = null, mode: Int = ParcelFileDescriptor.MODE_READ_ONLY): Bundle {
        val extras = file?.let { Bundle().apply { putParcelable("file", ParcelFileDescriptor.open(it, mode)) } }
        return app.contentResolver.call(Uri.parse("content://${app.packageName}.core"), method, null, extras)!!
    }

    private fun Bundle.ok() = getBoolean("ok").also { if (!it) assertTrue(getString("message")!!.isNotEmpty()) }

    private fun export() = File(app.cacheDir, "out").let {
        assertTrue(ask("export", it, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE).ok())
        it.readText()
    }

    private fun restore(text: String) = ask("restore", File(app.cacheDir, "in").apply { writeText(text) }).ok()

    private fun wait(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            ShadowLooper.idleMainLooper()
            assertTrue("too long", System.currentTimeMillis() < end)
            Thread.sleep(5)
        }
    }

    @Test
    fun strangersGetNothing() {
        ShadowBinder.setCallingUid(12345)
        val was = app.store.config.value
        listOf("hello", "may_install", "status", "clear_crashes", "export", "restore").forEach { assertThrows(it, SecurityException::class.java) { ask(it) } }
        assertEquals(was, app.store.config.value)
    }

    @Test
    fun answersToEverythingItAnnounces() {
        val hello = ask("hello")
        assertTrue(hello.ok())
        assertEquals(1, hello.getInt("contract"))
        assertEquals(listOf("hello", "may_install", "status", "clear_crashes", "export", "restore"), hello.getStringArray("methods")!!.toList())
        assertFalse(ask("dance").ok())
        assertFalse("without its file", ask("export").ok())
    }

    @Test
    fun waitsForWhatIsGoingOn() {
        fun answer() = ask("may_install").run { if (ok()) null else getString("message") }
        assertNull(answer())
        app.shown = true
        assertEquals("l’appli est ouverte", answer())
        app.shown = false
        val end = CountDownLatch(1)
        app.jobs.start("Copie de secret.txt") { end.await(); Report(0, 0, emptyList()) }
        wait { app.jobs.running.value.isNotEmpty() }
        assertEquals("des fichiers sont en cours de copie ou de rangement", answer())
        end.countDown()
        wait { app.jobs.running.value.isEmpty() }
        app.drafts += this
        assertEquals("un texte n’est pas enregistré", answer())
        app.drafts -= this
        assertNull(answer())
    }

    /** A phone where everything that must stay secret has a name easy to find. */
    private val full = Config(
        style = LookStyle.INK, binDays = 7, lock = true,
        servers = listOf(Server("s1", Protocol.SMB, "Serveur secret", "secret.example.org", 445, user = "secret", secret = "secret")),
        pc = PcConfig(wall = "braise", auto = true, wifis = listOf("Wifi secret"), seed = "secret", word = "secret", cert = "secret", certKey = "secret"),
    )

    @Test
    fun theReportHoldsNothingPersonal() {
        app.store.edit { full.copy(favourites = listOf(Place("phone", "Dossier secret"))) }
        Crashes.write(app, "1.4.0", IllegalStateException("https://secret.example.org"))
        val status = ask("status")
        val lines = status.getStringArray("lines")!!.toList()
        assertTrue("$lines", lines.size in 2..4 && lines.all { " : " in it })
        assertEquals("Serveurs et clouds ajoutés : 1", lines[3])
        val all = (lines + status.getString("crashes")!!).joinToString().lowercase()
        listOf("secret", "example").forEach { assertFalse("$it in $all", it in all) }
        assertEquals(1, JSONArray(status.getString("crashes")).length())
        assertTrue(ask("clear_crashes").ok())
        assertEquals("[]", ask("status").getString("crashes"))
    }

    @Test
    fun settingsGoAndComeBack() {
        File(files, "Ici").mkdirs()
        val here = Place("phone", "Ici")
        val gone = Place("phone", "Parti")
        val far = Place("net:s1", "partage")
        val stranger = Place("net:autre", "partage")
        val shortcuts = listOf(here, gone, far, stranger)
        app.store.edit { full.copy(favourites = shortcuts, order = listOf("PC", "phone:/Parti", "phone:/Ici"), away = setOf("CLOUD", "phone:/Parti"), badges = mapOf("phone:/Parti" to Badge("star"), "PC" to Badge("tv", 5))) }
        val saved = export()
        assertEquals("the same text as the backup of the app", Backup.write(app.store.config.value), saved)
        assertFalse(saved, "secret" in saved.lowercase())
        app.store.edit { full.copy(style = LookStyle.GLASS, binDays = 0, lock = false, pc = full.pc.copy(wall = "lagon", readOnly = true)) }
        val changed = app.store.config.value
        val wrong = listOf(
            "", "{}", "[]", "texte", "{\"app\":\"autre\"}", "{\"app\":\"${Backup.APP}\"}", saved.dropLast(5), saved.replace(Backup.APP, "sindry-news"),
            // A day of waiting that no page gives would empty the bin.
            saved.replace("\"binDays\": 7", "\"binDays\": 1"), saved.replace("Ici", "../Ici"),
        )
        wrong.forEach {
            assertFalse(it, restore(it))
            assertEquals("nothing changed", changed, app.store.config.value)
        }
        assertTrue(restore(saved))
        val now = app.store.config.value
        assertEquals(listOf(here, far), now.favourites)
        assertEquals(listOf("PC", "phone:/Ici"), now.order)
        assertEquals(LookStyle.INK, now.style)
        assertEquals(7, now.binDays)
        assertEquals("braise", now.pc.wall)
        assertEquals(Badge("tv", 5), now.badges["PC"])
        assertFalse("what protects this phone stays", now.lock)
        assertTrue(now.pc.readOnly)
        assertEquals(full.servers, now.servers)
        assertEquals("secret", now.pc.seed)
    }

    @Test
    fun aFolderThatIsNotThereIsLeftAside() {
        val lost = Place("phone", "Parti")
        val config = Config(favourites = listOf(lost), order = listOf(lost.key, "PC"), away = setOf(lost.key), badges = mapOf(lost.key to Badge("star")))
        val back = Backup.read(Backup.write(config))!!.over(Config(), emptyList())
        assertEquals(Config(order = listOf("PC")), back)
    }

    @Test
    fun withoutCoreNothingChanges() {
        app.updates.askRelay()
        app.askLook()
        repeat(20) { ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        assertFalse(app.updates.state.value.relayed)
        assertNull(app.shared.value)
    }

    @Test
    fun anotherAppUnderTheNameOfCoreIsIgnored() {
        PretendCore.install(app, relays = true, style = "WALLPAPER", color = 5)
        app.updates.askRelay()
        app.askLook()
        wait { app.updates.state.value.relayed && app.shared.value != null }
        // The true one is replaced by one signed otherwise, which answers the same.
        Signed.foreign = true
        assertFalse("the last answer no longer counts", Hub.relayed(app))
        assertNull(Hub.looked(app))
        app.updates.askRelay()
        app.askLook()
        wait { !app.updates.state.value.relayed && app.shared.value == null }
        assertFalse(Hub.relays(app))
        assertNull(Hub.look(app))
        assertTrue("forgotten", app.getSharedPreferences("sindry_core", 0).all.isEmpty())
    }

    @Test
    fun followsTheRelayAndTheLook() {
        PretendCore.install(app, relays = true, style = "WALLPAPER", color = 5)
        app.store.edit { it.copy(style = LookStyle.INK) }
        app.updates.askRelay()
        app.askLook()
        wait { app.updates.state.value.relayed && app.shared.value == SharedLook(LookStyle.WALLPAPER, 5) }
        assertEquals("its own choice is kept", LookStyle.INK, app.store.config.value.style)
        // Core does not answer: what it said last stands.
        PretendCore.broken = true
        assertTrue(Hub.relays(app))
        // The shared look is turned off, and Core tells it.
        PretendCore.broken = false
        PretendCore.style = null
        app.contentResolver.notifyChange(Hub.style, null)
        app.askLook()
        wait { app.shared.value == null }
        // A style made after this version.
        PretendCore.style = "NEON"
        app.askLook()
        repeat(20) { ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        assertNull(app.shared.value)
        shadowOf(app.packageManager).deletePackage(Hub.CORE)
        app.updates.askRelay()
        wait { !app.updates.state.value.relayed }
    }
}
