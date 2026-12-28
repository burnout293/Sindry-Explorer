package io.github.burnout293.explorer.data

import io.github.burnout293.explorer.files.SortBy
import io.github.burnout293.explorer.link.Hub
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** The look Sindry Core gives to all its apps. [color]: in the place of the colour of the wallpaper. */
data class SharedLook(val style: LookStyle, val color: Int?) {
    companion object {
        /** Null when there is none, or when it is one this version does not know. */
        fun of(common: Hub.Common?): SharedLook? = common?.let { from -> LookStyle.entries.find { it.name == from.style }?.let { SharedLook(it, from.color) } }
    }
}

/**
 * What a backup holds, each thing by its name: what is added to [Config] stays out of it until someone thinks about it.
 * Never an account, a password, a key nor the name of a Wi-Fi, and nothing of what protects this phone: the lock, the root,
 * the encryption and the read-only mode of the PC page stay as they are.
 */
@Serializable
data class Backup(
    val app: String,
    val style: LookStyle,
    val home: HomeStyle,
    val gauge: Boolean,
    val favourites: List<Place>,
    val order: List<String>,
    val away: Set<String>,
    val badges: Map<String, Badge>,
    val view: ViewAs,
    val sort: SortBy,
    val down: Boolean,
    val hidden: Boolean,
    val binDays: Int,
    val oldMonths: Int,
    /** Null for a photo, that stays on its phone. */
    val wall: String?,
    val stay: Stay,
) {
    /** False for what no page of the settings can give: a wrong number of days could empty a bin. */
    private fun sound() = app == APP && binDays in BIN_DAYS && oldMonths in 1..1200 && favourites.all { place -> place.drive.isNotEmpty() && place.path.split('/').none { it == ".." } }

    companion object {
        const val APP = "sindry-explorer"
        val BIN_DAYS = listOf(7, 30, 0)
        private val WALLS = listOf("lagon", "braise", "dunes")
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

        fun write(config: Config): String = json.encodeToString(
            serializer(),
            config.run { Backup(APP, style, home, gauge, favourites, order, away, badges, view, sort, down, hidden, binDays, oldMonths, pc.wall.takeIf { it in WALLS }, pc.stay) },
        )

        /** Null when [text] is not a whole backup of this app. */
        fun read(text: String): Backup? = try {
            json.decodeFromString(serializer(), text).takeIf { it.sound() }
        } catch (_: SerializationException) {
            null
        }
    }

    /** The settings of this phone, with those of the backup. Of the shortcuts, only [kept] come back. */
    fun over(config: Config, kept: List<Place>): Config {
        val lost = (favourites - kept.toSet()).mapTo(HashSet()) { it.key }
        return config.copy(
            style = style, home = home, gauge = gauge, favourites = kept, order = order - lost, away = away - lost, badges = badges - lost,
            view = view, sort = sort, down = down, hidden = hidden, binDays = binDays, oldMonths = oldMonths,
            pc = config.pc.copy(wall = wall?.takeIf { it in WALLS } ?: config.pc.wall, stay = stay),
        )
    }
}
