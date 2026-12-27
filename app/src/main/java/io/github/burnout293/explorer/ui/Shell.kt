package io.github.burnout293.explorer.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Clean
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.system.Storage

sealed interface Page {
    data object Home : Page
    data object HomeEdit : Page
    data object Browse : Page
    data class Find(val place: Place? = null) : Page
    data object Settings : Page
    /** One line of the settings, opened. */
    data class Group(val what: Rubric) : Page
    data object Seek : Page
    data object Updates : Page
    data object Trash : Page
    data object Net : Page
    data object Access : Page
    data object Devices : Page
    data object Licences : Page
    data object Tiles : Page
    data object Cloud : Page
    data object Usb : Page
    data object Apps : Page
    data object Clean : Page
    data class Sweep(val what: Junk) : Page
    data object Idle : Page
    data object Give : Page

    /** A file shown by the app itself. [folder] is where to look for the next picture or song. */
    data class View(val place: Place, val entry: Entry) : Page
}

enum class Junk(val label: String) { TWINS("Doublons"), BIG("Gros fichiers"), APPS("APK déjà installés") }

/** Something open: its pages, one over the other, and the folder it is in. The first page is always the home. */
class Tab {
    /** [id] tells two visits of the same page apart. */
    class Step(val page: Page, val id: Int)

    val id = next++
    val steps = mutableStateListOf(Step(Page.Home, next++))
    val page: Page get() = steps.last().page

    private var where by mutableStateOf(Place(Storage.PHONE))
    var place: Place
        get() = where
        set(value) {
            where = value
            selection.clear()
        }
    val selection = mutableStateListOf<String>()

    /** What is on screen, for "select all" and to come back without a blank. */
    var listing by mutableStateOf<Listing?>(null)

    // Each folder keeps its scroll while the app lives.
    private val lists = HashMap<Place, LazyListState>()
    private val grids = HashMap<Place, LazyGridState>()
    fun list(place: Place) = lists.getOrPut(place) { LazyListState() }
    fun grid(place: Place) = grids.getOrPut(place) { LazyGridState() }

    /** Where to come back when the top of an archive is left. */
    val ways = HashMap<String, Place>()
    var query by mutableStateOf("")

    /** The heading that the page being opened must show. */
    var aim by mutableStateOf<String?>(null)

    /** Asked before a page is left; true to stay. */
    var stay: (() -> Boolean)? = null

    fun push(page: Page) {
        if (page != this.page) steps += Step(page, next++)
    }

    fun toggle(name: String) {
        if (!selection.remove(name)) selection += name
    }

    private companion object {
        var next = 0
    }
}

/** Files waiting to be pasted. */
data class Clip(val drive: String, val paths: List<String>, val move: Boolean)

data class Message(val text: String, val action: String? = null, val run: () -> Unit = {})

/** The tabs, those on screen, and what is shared by all of them. */
class Frame {
    val tabs = mutableStateListOf(Tab())

    /** One tab, or two in the split view. */
    val shown = mutableStateListOf(tabs[0])
    private var active by mutableIntStateOf(0)
    val tab: Tab get() = shown[active.coerceIn(shown.indices)]
    val split: Boolean get() = shown.size > 1

    /** Part of the screen given to the first half. */
    var ratio by mutableFloatStateOf(.5f)
    var drawer by mutableStateOf(false)

    var clip by mutableStateOf<Clip?>(null)
    var message by mutableStateOf<Message?>(null)
    /** What the last search for useless files found. */
    var cleaning by mutableStateOf<Clean?>(null)
    val sheets = mutableStateListOf<@Composable () -> Unit>()

    /** Told the pages that will not come back. */
    var onGone: (Tab.Step) -> Unit = {}

    fun wake(tab: Tab) {
        val at = shown.indexOf(tab)
        if (at >= 0) active = at
    }

    /** A text not saved yet must not go with its tab. */
    private fun stays(tab: Tab) = tab in shown && tab.stay?.invoke() == true

    /** In the half in use, unless the other one already shows it. */
    fun show(tab: Tab) {
        if (tab in shown) return wake(tab)
        if (stays(this.tab)) return
        shown[active.coerceIn(shown.indices)] = tab
    }

    /** A tab beside the one in use, on its first page until [then] leads it elsewhere. */
    fun make(then: Shell.() -> Unit = {}): Tab {
        val made = Tab()
        tabs.add(tabs.indexOf(tab) + 1, made)
        Shell(this, made).then()
        return made
    }

    /** Shows [other] beside the tab in use: the next one when nothing is said, or a new one. */
    fun splitWith(other: Tab? = null) {
        if (split) {
            if (other == null || other in shown) return
            val at = 1 - active.coerceIn(shown.indices)
            if (!stays(shown[at])) shown[at] = other
            return
        }
        val at = tabs.indexOf(tab)
        shown += other ?: tabs.getOrNull(at + 1) ?: tabs.getOrNull(at - 1) ?: make()
        active = 0
    }

    /** One half goes away; its tab stays open. */
    fun unsplit(gone: Tab = shown.first { it != tab }) {
        if (!split || stays(gone)) return
        shown.remove(gone)
        active = 0
    }

    fun close(tab: Tab) {
        if (stays(tab)) return
        val at = tabs.indexOf(tab)
        if (at < 0) return
        if (tabs.size == 1) tabs += Tab()
        tabs.removeAt(at)
        if (tab in shown) {
            if (split) shown.remove(tab) else shown[0] = tabs[at.coerceAtMost(tabs.lastIndex)]
            active = 0
        }
        tab.steps.forEach(onGone)
    }

    fun closeAll() {
        if (shown.any(::stays)) return
        val old = tabs.toList()
        val fresh = Tab()
        tabs += fresh
        shown[0] = fresh
        while (shown.size > 1) shown.removeAt(1)
        active = 0
        tabs.removeAll(old)
        old.forEach { it.steps.forEach(onGone) }
    }
}

/** Where the user is, seen from one tab: [own], or the one in use when there is none or it was closed. */
class Shell(val frame: Frame = Frame(), private val own: Tab? = null) {
    val tab: Tab get() = own?.takeIf { it in frame.tabs } ?: frame.tab
    val page: Page get() = tab.page

    /** The folder shown in the other half. */
    val beside: Place? get() = frame.shown.firstOrNull { it != tab }?.takeIf { frame.split && it.page == Page.Browse }?.place

    var clip by frame::clip
    var cleaning by frame::cleaning
    val sheets get() = frame.sheets
    var query: String
        get() = tab.query
        set(value) {
            tab.query = value
        }
    var stay: (() -> Boolean)?
        get() = tab.stay
        set(value) {
            // Never the one of another tab, when a closed one says goodbye.
            (own ?: frame.tab).stay = value
        }

    fun say(text: String, action: String? = null, run: () -> Unit = {}) {
        frame.message = Message(text, action, run)
    }

    fun sheet(content: @Composable () -> Unit) {
        // A sheet speaks for the tab in use.
        frame.wake(tab)
        sheets.clear()
        sheets += content
    }

    fun closeSheet() {
        sheets.removeLastOrNull()
    }

    fun go(page: Page, aim: String? = null) {
        sheets.clear()
        stay = null
        if (page is Page.Find) query = ""
        tab.aim = aim
        tab.push(page)
    }

    /** Leads from the search of the settings to a page, that takes its place: going back must not go through it again. */
    fun found(page: Page, aim: String?) {
        while (tab.steps.size > 1 && (this.page == Page.Seek || this.page == page || this.page is Page.Group || this.page == Page.Tiles || this.page == Page.Updates)) frame.onGone(tab.steps.removeAt(tab.steps.lastIndex))
        go(page, aim)
    }

    fun open(place: Place) {
        sheets.clear()
        tab.place = place
        tab.push(Page.Browse)
    }

    /** Goes to a page asked from outside, without piling it up at each time. */
    fun turnTo(page: Page) {
        frame.drawer = false
        if (page == this.page) return sheets.clear()
        tab.steps.filter { it.page == page }.forEach { tab.steps.remove(it); frame.onGone(it) }
        go(page)
    }

    /** Goes into an archive, from where it is. */
    fun enter(drive: String) {
        if (page == Page.Browse) tab.ways[drive] = tab.place
        open(Place(drive))
    }

    fun home() {
        sheets.clear()
        while (tab.steps.size > 1) frame.onGone(tab.steps.removeAt(tab.steps.lastIndex))
        tab.selection.clear()
    }

    /** False when there is nothing left to go back from. */
    fun back(): Boolean {
        val place = tab.place
        when {
            sheets.isNotEmpty() -> closeSheet()
            stay?.invoke() == true -> Unit
            page == Page.Browse && tab.selection.isNotEmpty() -> tab.selection.clear()
            page == Page.Browse && place.path.isNotEmpty() -> tab.place = place.copy(path = Paths.parent(place.path))
            page == Page.Browse && tab.ways[place.drive] != null -> tab.place = tab.ways.remove(place.drive)!!
            tab.steps.size > 1 -> frame.onGone(tab.steps.removeAt(tab.steps.lastIndex))
            else -> return false
        }
        return true
    }
}
