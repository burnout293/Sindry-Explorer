package io.github.burnout293.explorer.web

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.burnout293.explorer.ExplorerApp
import io.github.burnout293.explorer.MainActivity
import io.github.burnout293.explorer.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps the pages reachable while the screen is off, and always shows that they are on. */
class AccessService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val web get() = (application as ExplorerApp).web
    private val awake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "explorer:web").apply { setReferenceCounted(false) } }

    @Suppress("DEPRECATION")
    private val wifi by lazy { applicationContext.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "explorer:web").apply { setReferenceCounted(false) } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        awake.acquire(LONGEST)
        wifi.acquire()
        scope.launch {
            while (true) {
                delay(10_000)
                awake.acquire(LONGEST)
                web.checkIdle()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android wants the notification even for a service that is about to end.
        try {
            ServiceCompat.startForeground(this, ID, notification(), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
        } catch (e: IllegalStateException) {
            Log.w("AccessService", "No foreground service", e)
        }
        if (intent?.action == STOP) web.stop()
        if (!web.state.value.on && intent?.action != START) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        awake.release()
        wifi.release()
        super.onDestroy()
    }

    private fun notification() = run {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Accès PC et partage", NotificationManager.IMPORTANCE_LOW))
        NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.g_monitor_smartphone).setOngoing(true)
            .setContentTitle("Accès allumé").setContentText("Les fichiers partagés sont joignables sur ton Wi-Fi.")
            .setContentIntent(PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(0, "Éteindre", PendingIntent.getService(this, 3, Intent(this, AccessService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    companion object {
        private const val ID = 2
        private const val CHANNEL = "web"
        private const val START = "start"
        private const val STOP = "stop"
        private const val LONGEST = 60_000L

        fun start(context: Context) = try {
            ContextCompat.startForegroundService(context, Intent(context, AccessService::class.java).setAction(START))
            Unit
        } catch (e: IllegalStateException) {
            Log.w("AccessService", "Not started from the background", e)
            Unit
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AccessService::class.java))
        }
    }
}
