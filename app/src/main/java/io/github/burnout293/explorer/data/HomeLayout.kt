package io.github.burnout293.explorer.data

import kotlinx.serialization.Serializable

/** What the first page can lead to, in the order of a fresh install. */
enum class Tool { STORAGE, DOWNLOADS, DOCUMENTS, PHOTOS, PC, SEND, NET, CLOUD, APPS, CLEAN, TRASH, ROOT }

/** The look chosen for a tool or a folder. Empty and 0 mean the one of Explorer. */
@Serializable
data class Badge(val glyph: String = "", val color: Int = 0)

/** One thing of the first page: a tool, or the shortcut to a folder. */
sealed interface Slot {
    val key: String

    data class Of(val tool: Tool) : Slot {
        override val key get() = tool.name
    }

    data class Folder(val place: Place) : Slot {
        override val key get() = place.key
    }
}

val Place.key: String get() = "$drive:/$path"

/** Everything the first page can show, as the user arranged it. What is new comes last. */
fun Config.slots(): List<Slot> {
    val folders = favourites.map(Slot::Folder)
    val all = Tool.entries.filter { it != Tool.ROOT || root }.flatMap { if (it == Tool.PHOTOS) listOf(Slot.Of(it)) + folders else listOf(Slot.Of(it)) }
    val byKey = all.associateBy { it.key }
    val known = order.mapNotNull(byKey::get).distinct()
    return known + (all - known.toSet())
}

/** Puts [key] at the place [to] of the list. */
fun Config.moved(key: String, to: Int): Config {
    val keys = slots().mapTo(mutableListOf()) { it.key }
    if (!keys.remove(key)) return this
    keys.add(to.coerceIn(0, keys.size), key)
    return copy(order = keys)
}

/** Sent to "Plus…", or back on the page. */
fun Config.toggled(key: String): Config = copy(away = if (key in away) away - key else away + key)

fun Config.withFolder(place: Place): Config = if (place in favourites) this else copy(favourites = favourites + place)

/** Only the shortcut goes: the folder is never touched. */
fun Config.withoutFolder(place: Place): Config = copy(favourites = favourites - place, order = order - place.key, away = away - place.key, badges = badges - place.key)

fun Config.dressed(key: String, badge: Badge): Config = copy(badges = if (badge == Badge()) badges - key else badges + (key to badge))
