package io.github.burnout293.explorer.jobs

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Keeps the phone from stopping the copies in progress, and shows them. */
class JobService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val jobs get() = (application as ExplorerApp).jobs

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) jobs.running.value.forEach(Job::cancel)
        try {
            ServiceCompat.startForeground(this, ID, notification(), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        } catch (e: IllegalStateException) {
            // Refused in the background: the copy goes on as long as Android keeps the app.
            Log.w("JobService", "No foreground service", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            jobs.running.collectLatest { list ->
                if (list.isEmpty()) {
                    delay(300)
                    ServiceCompat.stopForeground(this@JobService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else while (true) {
                    getSystemService(NotificationManager::class.java).notify(ID, notification())
                    delay(1000)
                }
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification() = run {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Copies en cours", NotificationManager.IMPORTANCE_LOW))
        val job = jobs.running.value.firstOrNull()
        val progress = job?.progress?.value
        val builder = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.g_files).setOngoing(true).setOnlyAlertOnce(true)
            .setContentTitle(job?.title ?: "Terminé").setContentText(progress?.name.orEmpty())
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(0, "Arrêter", PendingIntent.getService(this, 1, Intent(this, JobService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE))
        if (progress != null) builder.setProgress(1000, if (progress.bytes > 0) (progress.bytesDone * 1000 / progress.bytes).toInt() else 0, progress.bytes <= 0)
        builder.build()
    }

    companion object {
        private const val ID = 1
        private const val CHANNEL = "jobs"
        private const val STOP = "stop"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, JobService::class.java))
            } catch (e: IllegalStateException) {
                Log.w("JobService", "Not started from the background", e)
            }
        }
    }
}
