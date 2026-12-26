package io.github.burnout293.explorer.web

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.core.location.LocationManagerCompat
import io.github.burnout293.explorer.ExplorerApp
import io.github.burnout293.explorer.MainActivity
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.tiles.PcTile
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What Android wants before the page can turn on by itself. */
enum class Need(val title: String, val why: String) {
    LOCATION("Localisation à autoriser", "Android la demande pour donner le nom du Wi-Fi."),
    ALWAYS("Localisation : « Toujours autoriser »", "Pour reconnaître ton Wi-Fi quand Explorer est fermé."),
    GPS("Position du téléphone éteinte", "Allume-la dans le volet d’Android : sans elle, le nom du Wi-Fi reste caché."),
    BATTERY("Batterie sans restriction", "Sinon Android interdit l’allumage quand Explorer est fermé."),
}

/** What to do on a Wi-Fi. */
enum class Step { NOTHING, OPEN, CLOSE }

/**
 * Turns the PC page on when the phone joins one of the chosen Wi-Fi networks, and off when it leaves it.
 * Three things wake it, since none is enough alone: a callback while the app lives, an intent that Android
 * keeps when it does not, and a look every quarter of an hour.
 */
class Arrival(private val app: ExplorerApp) {
    private val net = app.getSystemService(ConnectivityManager::class.java)
    private val memory by lazy { app.getSharedPreferences("arrival", Context.MODE_PRIVATE) }
    private val lock = Mutex()
    private var leaving: Job? = null
    private var watching = false
    private val config get() = app.store.config.value.pc

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = look()
        override fun onLost(network: Network) {
            lost = network
            look()
        }
    }

    /** Android may tell that a network is gone, and still list it for a moment. */
    @Volatile private var lost: Network? = null

    /** Follows the choice of the user; safe to call again. */
    @Synchronized
    fun follow() {
        if (config.auto && !watching) {
            watching = true
            net.registerNetworkCallback(only(NetworkCapabilities.TRANSPORT_WIFI), callback)
            // Only once: again, it would start the quarter over and stop a look under way.
            if (jobs().getPendingJob(JOB) == null) jobs().schedule(JobInfo.Builder(JOB, ComponentName(app, ArrivalJob::class.java)).setPeriodic(QUARTER).setPersisted(true).build())
        } else if (!config.auto && watching) {
            watching = false
            net.unregisterNetworkCallback(callback)
            net.unregisterNetworkCallback(knock(COMING))
            net.unregisterNetworkCallback(knock(GOING))
            jobs().cancel(JOB)
            leaving?.cancel()
        }
    }

    fun look(done: () -> Unit = {}) {
        app.scope.launch {
            try {
                lock.withLock { check() }
            } catch (e: RuntimeException) {
                Log.w(TAG, "Wi-Fi not looked at", e)
            } finally {
                done()
            }
        }
    }

    private suspend fun check() {
        if (!config.auto) return
        var wifi = wifi()
        if (wifi == null) {
            // Asked again only without Wi-Fi: with one, Android would answer at once, over and over.
            net.registerNetworkCallback(only(NetworkCapabilities.TRANSPORT_WIFI), knock(COMING))
            if (app.web.state.value.home && leaving?.isActive != true) leaving = app.scope.launch {
                // A short cut must not end the sessions.
                delay(GRACE)
                if (wifi() == null) app.web.leaveHome()
            }
            return
        }
        leaving?.cancel()
        // The same care: mobile data comes back when the Wi-Fi goes, and that is the time to ask for the next one.
        if (network(NetworkCapabilities.TRANSPORT_CELLULAR) == null) net.registerNetworkCallback(only(NetworkCapabilities.TRANSPORT_CELLULAR), knock(GOING))
        var name = name()
        // The name comes a little after the network.
        repeat(3) { if (name == null && missing().isEmpty()) { delay(2000); name = name() } }
        wifi = wifi() ?: return
        val print = print(wifi)
        when (step(name, config.wifis, print, memory.getString(SEEN, null), memory.getString(CLOSED, null), app.web.state.value.home)) {
            Step.NOTHING -> Unit
            Step.CLOSE -> app.web.leaveHome()
            Step.OPEN -> {
                memory.edit { putString(SEEN, print) }
                if (app.storage.allowed() && !app.web.state.value.full && !app.web.openAlone()) propose()
            }
        }
    }

    /** Turned off by hand, or for want of use: it stays off until the next connection. Stopped by Android, it comes back. */
    fun closed() {
        wifi()?.let { memory.edit { putString(CLOSED, print(it)) } }
    }

    /** Tells one connection from another, even after a restart. */
    private fun print(wifi: Network) = "${wifi.networkHandle}/${Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)}"

    /** While the page is on: the departure must be seen even if Android did not tell it. */
    fun recheck() {
        if (wifi() == null) look()
    }

    /** Whether the phone is on a chosen Wi-Fi right now. */
    fun home(): Boolean = config.auto && wifi() != null && name() in config.wifis

    @Suppress("DEPRECATION") // The newer way only answers later, through a callback.
    private fun network(transport: Int): Network? = net.allNetworks.firstOrNull { it != lost && net.getNetworkCapabilities(it)?.hasTransport(transport) == true }
    private fun wifi() = network(NetworkCapabilities.TRANSPORT_WIFI)

    @Suppress("DEPRECATION")
    fun name(): String? = if (Need.LOCATION in missing()) null else clean(app.getSystemService(WifiManager::class.java).connectionInfo?.ssid)

    /** What is still missing, in the order to ask it. */
    fun missing(): List<Need> = buildList {
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) add(Need.LOCATION)
        else if (Build.VERSION.SDK_INT >= 29 && !has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) add(Need.ALWAYS)
        if (Build.VERSION.SDK_INT >= 28 && !LocationManagerCompat.isLocationEnabled(app.getSystemService(LocationManager::class.java))) add(Need.GPS)
        if (!app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)) add(Need.BATTERY)
    }

    private fun has(permission: String) = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun jobs() = app.getSystemService(JobScheduler::class.java)
    private fun only(transport: Int) = NetworkRequest.Builder().addTransportType(transport).build()
    private fun knock(which: Int) = PendingIntent.getBroadcast(app, which, Intent(app, ArrivalReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Android refused the service from the background: the user can still do it with a touch. */
    @SuppressLint("MissingPermission") // Without it, Android just shows nothing.
    private fun propose() {
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Wi-Fi reconnu", NotificationManager.IMPORTANCE_DEFAULT))
        val page = Intent(app, MainActivity::class.java).setAction(TileService.ACTION_QS_TILE_PREFERENCES).putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(app, PcTile::class.java))
        manager.notify(NOTE, NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.g_monitor_smartphone).setAutoCancel(true)
            .setContentTitle("Allumer l’Accès PC ?").setContentText("Tu es sur un Wi-Fi choisi. Android n’a pas laissé Explorer l’allumer seul.")
            .setContentIntent(PendingIntent.getActivity(app, 6, page, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
    }

    companion object {
        private const val TAG = "Arrival"
        private const val JOB = 7
        private const val COMING = 5
        private const val GOING = 8
        private const val NOTE = 4
        private const val CHANNEL = "arrival"
        private const val SEEN = "seen"
        private const val CLOSED = "closed"
        private const val QUARTER = 15 * 60_000L
        private const val GRACE = 60_000L

        /** Android puts quotes around a name, and has its own word for one that it hides. */
        fun clean(ssid: String?): String? = ssid?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" && it != "0x" }?.let { if (it.length > 1 && it.startsWith('"') && it.endsWith('"')) it.substring(1, it.length - 1) else it }?.ifEmpty { null }

        /** [print] tells one connection from another; [seen] is the last one that was recognised, [closed] the last one on which the page was turned off; [home] when the page is on because of a Wi-Fi. */
        fun step(name: String?, chosen: List<String>, print: String, seen: String?, closed: String?, home: Boolean): Step = when {
            name != null && name in chosen -> if (print == closed) Step.NOTHING else Step.OPEN
            // Without a name, only a connection already recognised is trusted.
            home && !(name == null && print == seen) -> Step.CLOSE
            else -> Step.NOTHING
        }
    }
}

/** Android calls it when a Wi-Fi comes, after a restart and after an update. */
class ArrivalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as ExplorerApp
        if (!app.store.config.value.pc.auto) return
        val pending = goAsync()
        app.arrival.look(pending::finish)
    }
}

/** The look of every quarter of an hour, when Android forgot to call. */
class ArrivalJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        (application as ExplorerApp).arrival.look { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}
