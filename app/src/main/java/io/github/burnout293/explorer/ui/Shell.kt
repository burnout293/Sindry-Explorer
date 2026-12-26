package io.github.burnout293.explorer.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.burnout293.explorer.data.Config
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.SortBy
import io.github.burnout293.explorer.system.Storage

sealed interface Page {
    data object Home : Page
    data object Browse : Page
    /** Another [turn] is another search, with an empty field and the keyboard ready. */
    data class Find(val place: Place? = null, val turn: Int = 0) : Page
    data object Settings : Page
    data object Trash : Page
    data object Net : Page
    data object Access : Page
    data object Licences : Page
    data object Tiles : Page
    data object Cloud : Page
    data object Usb : Page
    data object Apps : Page
    data object Clean : Page
    data class Sweep(val what: Junk) : Page
    data object Give : Page

    /** A file shown by the app itself. [folder] is where to look for the next picture or song. */
    data class View(val place: Place, val entry: Entry) : Page
}

enum class Junk(val label: String) { TWINS("Doublons"), BIG("Gros fichiers"), APPS("APK déjà installés"), EMPTY("Dossiers vides") }

/** One side of the double view: its tabs, and what is selected in the one shown. */
class Pane(first: Place) {
    val tabs = mutableStateListOf(first)
    var tab by mutableIntStateOf(0)
    val selection = mutableStateListOf<String>()
    var place: Place
        get() = tabs[tab]
        set(value) {
            tabs[tab] = value
            selection.clear()
        }

    /** A folder shown with the latest files first, whatever the usual order. */
    var fresh by mutableStateOf<Place?>(null)

    /** How the folder on screen is sorted, and whether backwards. */
    fun order(config: Config): Pair<SortBy, Boolean> = if (fresh == place) SortBy.DATE to true else config.sort to config.down

    /** What is on screen, for "select all" and to come back without a blank. */
    var listing by mutableStateOf<Listing?>(null)

    // Each folder keeps its scroll while the app lives.
    private val lists = HashMap<Place, LazyListState>()
    private val grids = HashMap<Place, LazyGridState>()
    fun list(place: Place) = lists.getOrPut(place) { LazyListState() }
    fun grid(place: Place) = grids.getOrPut(place) { LazyGridState() }

    /** Where to come back when the top of an archive is left. */
    val ways = HashMap<String, Place>()

    fun show(index: Int) {
        tab = index
        selection.clear()
    }

    fun open(place: Place) {
        tabs += place
        show(tabs.lastIndex)
    }

    fun close(index: Int) {
        if (tabs.size == 1) return
        val shown = tab
        tabs.removeAt(index)
        show(if (index < shown) shown - 1 else shown.coerceAtMost(tabs.lastIndex))
    }

    fun toggle(name: String) {
        if (!selection.remove(name)) selection += name
    }
}

/** Files waiting to be pasted. */
data class Clip(val drive: String, val paths: List<String>, val move: Boolean)

data class Message(val text: String, val action: String? = null, val run: () -> Unit = {})

/** Where the user is. */
class Shell {
    val pages = mutableStateListOf<Page>(Page.Home)
    val page: Page get() = pages.last()
    val panes = mutableStateListOf(Pane(Place(Storage.PHONE)))
    var active by mutableIntStateOf(0)
    var double by mutableStateOf(false)
    val pane: Pane get() = panes[if (double) active else 0]
    var clip by mutableStateOf<Clip?>(null)
    var message by mutableStateOf<Message?>(null)
    /** What the last search for useless files found. */
    var cleaning by mutableStateOf<io.github.burnout293.explorer.files.Clean?>(null)
    var query by mutableStateOf("")
    val sheets = mutableStateListOf<@Composable () -> Unit>()

    fun say(text: String, action: String? = null, run: () -> Unit = {}) {
        message = Message(text, action, run)
    }

    fun sheet(content: @Composable () -> Unit) {
        sheets.clear()
        sheets += content
    }

    fun closeSheet() {
        sheets.removeLastOrNull()
    }

    fun go(page: Page) {
        sheets.clear()
        stay = null
        if (page is Page.Find) query = ""
        if (page != this.page) pages += page
    }

    fun open(place: Place) {
        sheets.clear()
        pane.place = place
        pane.fresh = null
        if (page != Page.Browse) pages += Page.Browse
    }

    /** Goes to a page asked from outside, without piling it up at each time. */
    fun turnTo(page: Page) {
        if (page == this.page) return sheets.clear()
        pages.remove(page)
        go(page)
    }

    fun findAnew() {
        val last = pages.filterIsInstance<Page.Find>().maxOfOrNull { it.turn } ?: 0
        pages.removeAll { it is Page.Find }
        go(Page.Find(turn = last + 1))
    }

    fun openFresh(place: Place) {
        stay = null
        if (page != Page.Browse) pages.remove(Page.Browse)
        open(place)
        pane.fresh = place
    }

    /** Goes into an archive, from where it is. */
    fun enter(drive: String) {
        if (page == Page.Browse) pane.ways[drive] = pane.place
        open(Place(drive))
    }

    fun toggleDouble() {
        if (!double && panes.size == 1) panes += Pane(Place(Storage.PHONE))
        double = !double
        active = 0
        panes.forEach { it.selection.clear() }
    }

    fun home() {
        sheets.clear()
        pages.removeRange(1, pages.size)
        pane.selection.clear()
    }

    /** Asked before a page is left; true to stay. */
    var stay: (() -> Boolean)? = null

    /** False when there is nothing left to go back from. */
    fun back(): Boolean {
        when {
            sheets.isNotEmpty() -> closeSheet()
            stay?.invoke() == true -> Unit
            page == Page.Browse && pane.selection.isNotEmpty() -> pane.selection.clear()
            page == Page.Browse && pane.place.path.isNotEmpty() -> pane.place = pane.place.copy(path = Paths.parent(pane.place.path))
            page == Page.Browse && pane.ways[pane.place.drive] != null -> pane.place = pane.ways.remove(pane.place.drive)!!
            pages.size > 1 -> pages.removeAt(pages.lastIndex)
            else -> return false
        }
        return true
    }
}
