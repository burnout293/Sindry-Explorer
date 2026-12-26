package io.github.burnout293.explorer.data

import io.github.burnout293.explorer.files.SortBy
import io.github.burnout293.explorer.net.Server
import kotlinx.serialization.Serializable

enum class LookStyle(val label: String) { GLASS("Verre flouté"), INK("Encre"), WALLPAPER("Couleurs du fond") }
enum class HomeStyle(val label: String) { LIST("Liste"), TILES("Tuiles") }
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
    val favourites: List<Place> = emptyList(),
    /** The quick settings tiles that are in the panel of Android, by name. */
    val tiles: Set<String> = emptySet(),
)
