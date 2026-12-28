package io.github.burnout293.explorer

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import io.github.burnout293.explorer.tiles.Quick
import io.github.burnout293.explorer.tiles.Wish
import io.github.burnout293.explorer.ui.Page
import io.github.burnout293.explorer.ui.Root
import io.github.burnout293.explorer.ui.Shell
import io.github.burnout293.explorer.web.Alerts
import io.github.burnout293.explorer.web.Need
import java.util.function.Consumer
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val app get() = application as ExplorerApp
    val shell = Shell()

    /** Whether the phone can blur the wallpaper right now: Android turns it off to save energy. */
    val canBlur = MutableStateFlow(false)
    private var blurListener: Any? = null

    /** Whether Android lets the app see the files. */
    val allowed = MutableStateFlow(false)

    /** Locked until the fingerprint or the code is given, when the user asked for it. */
    val locked = MutableStateFlow(false)

    /** What a tile asked for, until the app is unlocked and may see the files. */
    val wish = MutableStateFlow<Wish?>(null)
    private var away = false
    private val asker = registerForActivityResult(RequestMultiplePermissions()) {
        onResume()
        askNext()
    }
    private val settler = registerForActivityResult(StartActivityForResult()) { askNext() }
    private val photographer = registerForActivityResult(PickVisualMedia()) { if (it != null) onPhoto(it) }

    /** What to do with the picture chosen for the page of the computer. */
    var onPhoto: (Uri) -> Unit = {}

    /** What is left to ask for the automatic start, each once: a refusal is not asked again. */
    private var needs = emptyList<Need>()
    private val unlocker = registerForActivityResult(StartActivityForResult()) { if (it.resultCode == RESULT_OK) locked.value = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 31) watchBlur()
        locked.value = app.store.config.value.lock
        if (savedInstanceState == null) heed(intent)
        setContent { Root(this, app) }
        if (locked.value) unlock()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // A tile must not find the door open because the app was unlocked earlier.
        if (heed(intent) && away && app.store.config.value.lock) {
            locked.value = true
            unlock()
        }
    }

    /** Only a ticket can turn something on. A long press on a tile comes from Android without one: it just shows a page. */
    private fun heed(intent: Intent): Boolean {
        // Coming back from the recent apps brings the old request again.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        if (intent.action == Alerts.DEVICES) {
            shell.turnTo(Page.Devices)
            return false
        }
        if (intent.action == UPDATES) {
            shell.turnTo(Page.Updates)
            return false
        }
        val asked = intent.getStringExtra(TICKET)?.let(app.tickets::take) ?: if (intent.action != TileService.ACTION_QS_TILE_PREFERENCES) null else {
            @Suppress("DEPRECATION")
            val tile = intent.getParcelableExtra<ComponentName>(Intent.EXTRA_COMPONENT_NAME)?.className
            Wish(Quick.entries.firstOrNull { it.service.name == tile })
        }
        if (asked != null) {
            wish.value = asked
            window.decorView.post { askPhoneCode(8) }
        }
        return asked != null
    }

    fun phoneLocked(): Boolean = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** The page waits behind the lock screen, where nothing is shown nor turned on. Android refuses until it is in place. */
    private fun askPhoneCode(tries: Int) {
        if (!phoneLocked() || wish.value == null) return
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissError() {
                if (tries > 0) window.decorView.postDelayed({ askPhoneCode(tries - 1) }, 400)
            }

            override fun onDismissCancelled() {
                wish.value = null
            }
        })
    }

    override fun onStart() {
        super.onStart()
        app.shown = true
    }

    override fun onStop() {
        away = true
        app.shown = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        away = false
        val now = app.storage.allowed()
        if (now && !allowed.value) {
            app.storage.refresh()
            app.expireBins()
        }
        allowed.value = now
        app.updates.askRelay()
        app.askLook()
        // Files may have changed while another app was in front.
        app.jobs.changed()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 31) unwatchBlur()
        super.onDestroy()
    }

    fun askStorage() {
        val page = app.storage.request()
        val asked = page != null && runCatching { startActivity(page) }.isSuccess
        if (!asked) asker.launch(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE))
    }

    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33) asker.launch(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS))
    }

    private var onProof: () -> Unit = {}
    private val prover = registerForActivityResult(StartActivityForResult()) { if (it.resultCode == RESULT_OK) onProof() }

    /** Asks for the finger or the code of the phone before something secret; at once on a phone without any lock. */
    fun prove(then: () -> Unit) {
        onProof = then
        @Suppress("DEPRECATION")
        val request = getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent("Sindry Explorer", "Pour voir ou changer la clé MFA et le mot de passe")
        if (request == null) then() else prover.launch(request)
    }

    /** At once on a phone without any lock. */
    fun unlock() {
        @Suppress("DEPRECATION")
        val request = getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent("Sindry Explorer", null)
        if (request == null) locked.value = false else unlocker.launch(request)
    }

    /** Where to write a backup, or the one to read. */
    private var onPaper: (Uri) -> Unit = {}
    private val writer = registerForActivityResult(CreateDocument("application/json")) { if (it != null) onPaper(it) }
    private val reader = registerForActivityResult(OpenDocument()) { if (it != null) onPaper(it) }

    fun newPaper(name: String, then: (Uri) -> Unit) = paper(then) { writer.launch(name) }

    // Few apps give a backup its true type.
    fun oldPaper(then: (Uri) -> Unit) = paper(then) { reader.launch(arrayOf("*/*")) }

    private fun paper(then: (Uri) -> Unit, open: () -> Unit) {
        onPaper = then
        try {
            open()
        } catch (_: ActivityNotFoundException) {
            shell.say("Ce téléphone n’a pas de quoi choisir un fichier")
        }
    }

    fun pickPhoto(then: (Uri) -> Unit) {
        onPhoto = then
        photographer.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    }

    fun ask(all: List<Need>) {
        needs = all
        askNext()
    }

    @SuppressLint("BatteryLife") // Asked only for the automatic start, that Android forbids otherwise.
    private fun askNext() {
        val need = needs.firstOrNull() ?: return
        needs = needs.drop(1)
        val missing = app.arrival.missing()
        when {
            // Android gives the wide permission only after the narrow one.
            need == Need.ALWAYS && Need.ALWAYS in missing && Build.VERSION.SDK_INT >= 29 -> asker.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            need !in missing -> askNext()
            need == Need.LOCATION -> asker.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            else -> try {
                settler.launch(if (need == Need.GPS) Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS) else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()))
            } catch (_: ActivityNotFoundException) {
                shell.say("Cet écran n’existe pas sur ce téléphone")
                askNext()
            }
        }
    }

    @RequiresApi(31)
    private fun watchBlur() {
        val listener = Consumer<Boolean> { canBlur.value = it }
        blurListener = listener
        windowManager.addCrossWindowBlurEnabledListener(listener)
    }

    @RequiresApi(31)
    private fun unwatchBlur() {
        @Suppress("UNCHECKED_CAST")
        (blurListener as? Consumer<Boolean>)?.let(windowManager::removeCrossWindowBlurEnabledListener)
    }

    fun blur(on: Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        window.attributes = window.attributes.apply {
            blurBehindRadius = if (on) (MAX_BLUR_DP * resources.displayMetrics.density).toInt() else 0
            flags = if (on) flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND else flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
        }
    }

    companion object {
        const val TICKET = "ticket"
        const val UPDATES = "explorer.UPDATES"
        private const val MAX_BLUR_DP = 26
    }
}
