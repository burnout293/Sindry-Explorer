package io.github.burnout293.explorer

import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.annotation.RequiresApi
import io.github.burnout293.explorer.ui.Root
import io.github.burnout293.explorer.ui.Shell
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
    private val asker = registerForActivityResult(RequestMultiplePermissions()) { onResume() }
    private val unlocker = registerForActivityResult(StartActivityForResult()) { if (it.resultCode == RESULT_OK) locked.value = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 31) watchBlur()
        locked.value = app.store.config.value.lock
        setContent { Root(this, app) }
        if (locked.value) unlock()
    }

    override fun onResume() {
        super.onResume()
        val now = app.storage.allowed()
        if (now && !allowed.value) {
            app.storage.refresh()
            app.expireBins()
        }
        allowed.value = now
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

    /** At once on a phone without any lock. */
    fun unlock() {
        @Suppress("DEPRECATION")
        val request = getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent("Sindry Explorer", null)
        if (request == null) locked.value = false else unlocker.launch(request)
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

    private companion object {
        const val MAX_BLUR_DP = 26
    }
}
