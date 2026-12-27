package io.github.burnout293.explorer.data

import io.github.burnout293.explorer.files.SortBy
import io.github.burnout293.explorer.net.Server
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class LookStyle(val label: String) { GLASS("Verre flouté"), INK("Encre"), WALLPAPER("Couleurs du fond") }
/** The grid keeps the name that the older tiles had in the saved settings. */
@Serializable
enum class HomeStyle(val label: String) { LIST("Liste"), @SerialName("TILES") GRID("Grille") }
enum class ViewAs(val label: String) { LIST("Liste"), GRID("Grille"), COLUMNS("Colonnes") }

/** A place in a drive. */
@Serializable
data class Place(val drive: String, val path: String = "")

@Serializable
data class Config(
    val style: LookStyle = LookStyle.GLASS,
    val home: HomeStyle = HomeStyle.LIST,
    val view: ViewAs = ViewAs.LIST,
    val sort: SortBy = SortBy.NAME,
    val down: Boolean = false,
    val hidden: Boolean = false,
    /** 0: the bin is only emptied by hand. */
    val binDays: Int = 30,
    val lock: Boolean = false,
    /** Shows the whole system on a rooted phone. */
    val root: Boolean = false,
    val rootWrite: Boolean = false,
    val servers: List<Server> = emptyList(),
    val clouds: List<io.github.burnout293.explorer.cloud.Cloud> = emptyList(),
    val keys: Map<io.github.burnout293.explorer.cloud.Service, io.github.burnout293.explorer.cloud.Key> = emptyMap(),
    /** Folders with a shortcut on the first page. */
    val favourites: List<Place> = emptyList(),
    /** The first page: the order of its slots, those sent to "Plus…", their icons, and the bar of the storage. See HomeLayout. */
    val order: List<String> = emptyList(),
    val away: Set<String> = emptySet(),
    val badges: Map<String, Badge> = emptyMap(),
    val gauge: Boolean = true,
    /** A folder is old when nothing changed in it for that many months. */
    val oldMonths: Int = 12,
    /** The quick settings tiles that are in the panel of Android, by name. */
    val tiles: Set<String> = emptySet(),
    val pc: PcConfig = PcConfig(),
)

/** How long the PC page stays on, once turned on by a chosen Wi-Fi. */
enum class Stay(val label: String, val minutes: Int) { WIFI("Tant que ce Wi-Fi est là", 0), QUARTER("15 min sans activité", 15), HOUR("1 h sans activité", 60), HOURS("4 h sans activité", 240) }

/** A computer that stays known; [mark] is only a print of its key. */
@Serializable
data class KnownPc(val mark: String, val name: String, val until: Long)

/** A device that made too many mistakes; [mark] is the print of a mark left in its browser. */
@Serializable
data class BlockedPc(val from: String, val mark: String, val name: String, val since: Long)

@Serializable
data class PcConfig(
    val wall: String = "lagon",
    /** When the picture was chosen; 0 without one. */
    val photo: Long = 0,
    val readOnly: Boolean = false,
    val dav: Boolean = false,
    /** Key of the codes and password of the owner, encrypted by the phone: see Safe. */
    val seed: String = "",
    val word: String = "",
    val remember: Boolean = true,
    val known: List<KnownPc> = emptyList(),
    val auto: Boolean = false,
    val wifis: List<String> = emptyList(),
    val stay: Stay = Stay.WIFI,
    val https: Boolean = true,
    val blocked: List<BlockedPc> = emptyList(),
    /** The identity of the phone for encrypted pages: its certificate, and its key encrypted by the phone. */
    val cert: String = "",
    val certKey: String = "",
)
