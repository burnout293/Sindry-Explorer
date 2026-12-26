package io.github.burnout293.explorer.tiles

import android.service.quicksettings.TileService
import androidx.annotation.DrawableRes
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.files.Entry
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * The tiles offered to the quick settings of Android.
 * The name of a service must never change: Android would drop the tile from the panel.
 */
enum class Quick(val title: String, val phrase: String, @param:DrawableRes val glyph: Int, val service: Class<out TileService>) {
    PC("Accès PC", "Allume l’accès et montre l’adresse. Un autre appui l’éteint.", R.drawable.t_pc, PcTile::class.java),
    SEND("Envoyer par QR", "Mène au QR code. Quand la page est allumée, un appui l’éteint.", R.drawable.t_send, SendTile::class.java),
    FIND("Chercher fichier", "Cherche dans tout le téléphone, clavier prêt.", R.drawable.t_find, FindTile::class.java),
    DOWNLOADS("Téléchargements", "Les plus récents en premier, et combien sont arrivés aujourd’hui.", R.drawable.t_downloads, DownloadsTile::class.java),
    CLEAN("Nettoyage", "Montre la place libre et mène au ménage.", R.drawable.t_clean, CleanTile::class.java),
}

/** What a tile asked the app to do, once it is unlocked. Without a [quick], the page of the tiles. */
data class Wish(val quick: Quick?, val turnOn: Boolean = false, val until: Long = System.currentTimeMillis() + PATIENCE) {
    companion object {
        /** Time to unlock, or to allow the files. Later, nothing must turn on by surprise. */
        const val PATIENCE = 3 * 60_000L
    }
}

/** Proves that a wish comes from a tile of this app: any app can start its first screen. Each ticket is good for one use. */
class Tickets {
    private val live = LinkedHashMap<String, Wish>()

    @Synchronized
    fun make(wish: Wish): String {
        while (live.size >= MOST) live.remove(live.keys.first())
        return UUID.randomUUID().toString().also { live[it] = wish }
    }

    @Synchronized
    fun take(ticket: String): Wish? = live.remove(ticket)

    private companion object {
        const val MOST = 8
    }
}

/** What the tiles say under their name. */
object Subtitles {
    const val NO_ACCESS = "Accès à autoriser"

    fun gifts(n: Int) = if (n == 0) "Prêt à recevoir" else if (n == 1) "1 élément proposé" else "$n éléments proposés"

    fun arrived(n: Int) = if (n == 0) "Rien de neuf" else "$n aujourd’hui"
}

/** How many files of a folder date from today. */
fun List<Entry>.today(now: Long, zone: ZoneId): Int {
    val midnight = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
    return count { !it.dir && !it.hidden && it.time >= midnight }
}
