package io.github.burnout293.explorer.web

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.burnout293.explorer.ExplorerApp
import io.github.burnout293.explorer.MainActivity
import io.github.burnout293.explorer.R

/** Tells when a computer comes in, when a device is blocked, and when a text arrives. */
class Alerts(private val app: ExplorerApp) {
    private val manager get() = app.getSystemService(NotificationManager::class.java)

    fun tell(id: Int, title: String, text: String) {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Connexions à l’Accès PC", NotificationManager.IMPORTANCE_DEFAULT))
        manager.notify(
            "pc", id,
            NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.g_monitor_smartphone).setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setCategory(Notification.CATEGORY_STATUS)
                // Apart: together, Android would open the app instead of the page of the devices.
                .setGroup("pc-$id")
                .setContentIntent(PendingIntent.getActivity(app, 4, Intent(app, MainActivity::class.java).setAction(DEVICES), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .build(),
        )
    }

    companion object {
        /** Opens the page of the devices: it shows, and turns nothing on. */
        const val DEVICES = "io.github.burnout293.explorer.DEVICES"
        private const val CHANNEL = "web-devices"
        const val CAME = 10
        const val TEXT = 11
        const val BLOCKED = 12
    }
}
