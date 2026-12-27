package io.github.burnout293.explorer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.Actions
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Slot
import io.github.burnout293.explorer.data.Tool

/** Which half of the screen a page is in. */
class Spot(val index: Int, val split: Boolean, val tab: Tab)

val LocalSpot = compositionLocalOf<Spot?> { null }

/** The open tabs, one or two at a time. [page] draws one page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FrameView(page: @Composable (Page) -> Unit) {
    val actions = LocalActions.current
    val frame = actions.shell.frame
    val holder = rememberSaveableStateHolder()
    SideEffect { frame.onGone = { holder.removeState("${it.id}") } }
    // A film or a photo keeps the whole screen.
    val bar = frame.split || frame.tabs.size > 1 && frame.tab.page !is Page.View
    val commands = frame.split && frame.tab.page == Page.Browse
    Column(Modifier.fillMaxSize().then(if (bar) Modifier.statusBarsPadding() else Modifier)) {
        if (bar) TabBar(frame)
        Halves(frame, Modifier.weight(1f)) { tab, index, level ->
            val under = commands || frame.split && level && index == 0
            Half(frame, tab, index, holder, if (under) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier, page)
        }
        if (commands) ActionBar()
    }
}

/** Lays out one tab, or two with a handle between them. Always the same nodes: a page does not start again when the screen is split. */
@Composable
private fun Halves(frame: Frame, modifier: Modifier, half: @Composable (Tab, Int, Boolean) -> Unit) = androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxSize()) {
    // One over the other on a phone held upright.
    val level = maxHeight > maxWidth
    val length = with(androidx.compose.ui.platform.LocalDensity.current) { (if (level) maxHeight else maxWidth).toPx() }
    Layout({
        frame.shown.forEachIndexed { i, tab -> key(tab.id) { Box(Modifier.clipToBounds()) { half(tab, i, level) } } }
        if (frame.split) key("grip") {
            val grip = remember { arrayOfNulls<LayoutCoordinates>(1) }
            Box(Modifier.onPlaced { grip[0] = it }.pointerInput(level, length) {
                // Measured on the page: the handle itself moves under the finger.
                detectDragGestures { change, _ ->
                    change.consume()
                    val at = grip[0]?.takeIf { it.isAttached }?.run { parentLayoutCoordinates?.localPositionOf(this, change.position) } ?: return@detectDragGestures
                    frame.ratio = ((if (level) at.y else at.x) / length).coerceIn(.2f, .8f)
                }
            }.semantics { contentDescription = "Changer la taille des deux parties" }, Alignment.Center) {
                Box(Modifier.then(if (level) Modifier.size(46.dp, 5.dp) else Modifier.size(5.dp, 46.dp)).background(Color.White.copy(alpha = .7f), CircleShape))
            }
        }
    }, Modifier.fillMaxSize()) { nodes, room ->
        val w = room.maxWidth
        val h = room.maxHeight
        if (nodes.size < 3) {
            val all = nodes.map { it.measure(Constraints.fixed(w, h)) }
            return@Layout layout(w, h) { all.forEach { it.place(0, 0) } }
        }
        val grip = 24.dp.roundToPx()
        val whole = ((if (level) h else w) - grip).coerceAtLeast(0)
        val first = (whole * frame.ratio).toInt()
        fun fixed(size: Int) = if (level) Constraints.fixed(w, size) else Constraints.fixed(size, h)
        val a = nodes[0].measure(fixed(first))
        val b = nodes[1].measure(fixed(whole - first))
        val g = nodes[2].measure(fixed(grip))
        layout(w, h) {
            a.place(0, 0)
            if (level) { g.place(0, first); b.place(0, first + grip) } else { g.place(first, 0); b.place(first + grip, 0) }
        }
    }
}

@Composable
private fun Half(frame: Frame, tab: Tab, index: Int, holder: SaveableStateHolder, modifier: Modifier, page: @Composable (Page) -> Unit) {
    val whole = LocalActions.current
    val look = LocalLook.current
    val actions = remember(tab) { Actions(whole.activity, whole.app, Shell(frame, tab)) }
    val split = frame.split
    val spot = remember(index, split, tab) { Spot(index, split, tab) }
    Box(
        modifier.fillMaxSize()
            // Seen before what is touched, and left to it.
            .pointerInput(tab) { awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); frame.wake(tab) } }
            .then(if (split && frame.tab == tab) Modifier.border(1.dp, look.accent.copy(alpha = .55f), RoundedCornerShape(6.dp)) else Modifier),
    ) {
        val step = tab.steps.last()
        CompositionLocalProvider(LocalActions provides actions, LocalSpot provides spot) {
            key(step.id) { holder.SaveableStateProvider("${step.id}") { page(step.page) } }
        }
    }
}

fun Actions.title(tab: Tab): String = when (val page = tab.page) {
    Page.Home -> "Accueil"
    Page.HomeEdit -> "Personnaliser"
    Page.Browse -> title(tab.place)
    is Page.Find -> "Rechercher"
    Page.Settings, Page.Seek -> "Réglages"
    is Page.Group -> page.what.title
    Page.Updates -> "Mises à jour"
    Page.Trash -> "Corbeille"
    Page.Net -> "Réseau"
    Page.Access -> "Accès PC"
    Page.Devices -> "Appareils"
    Page.Licences -> "Licences"
    Page.Tiles -> "Tuiles rapides"
    Page.Cloud -> "Cloud"
    Page.Usb -> "Disques USB"
    Page.Apps -> "Applis"
    Page.Clean -> "Nettoyage"
    is Page.Sweep -> page.what.label
    Page.Idle -> "Vides ou anciens"
    Page.Give -> "Vers un téléphone"
    is Page.View -> page.entry.name
}

/** The face of a tab: the one of its tool or of its shortcut when it has one. */
@Composable
private fun TabFace(tab: Tab) {
    val actions = LocalActions.current
    val tool = when (tab.page) {
        Page.Access, Page.Devices -> Tool.PC
        Page.Give -> Tool.SEND
        Page.Net -> Tool.NET
        Page.Cloud -> Tool.CLOUD
        Page.Apps -> Tool.APPS
        Page.Clean, Page.Idle, is Page.Sweep -> Tool.CLEAN
        Page.Trash -> Tool.TRASH
        else -> null
    }
    val slot = if (tool != null) Slot.Of(tool) else if (tab.page == Page.Browse) actions.slot(tab.place) else null
    if (slot != null) SlotFace(slot, 36.dp) else Tile(36.dp) {
        Glyph(
            when (tab.page) {
                Page.Home -> R.drawable.g_house
                Page.HomeEdit -> R.drawable.g_pencil
                is Page.Find -> R.drawable.g_search
                Page.Browse -> R.drawable.g_folder
                is Page.View -> R.drawable.g_file
                Page.Usb -> R.drawable.g_hard_drive
                else -> R.drawable.g_settings
            },
            null, size = 20.dp,
        )
    }
}

@Composable
private fun TabBar(frame: Frame) {
    val actions = LocalActions.current
    val look = LocalLook.current
    val scroll = rememberLazyListState()
    LaunchedEffect(frame.tab.id, frame.tabs.size) { frame.tabs.indexOf(frame.tab).takeIf { it >= 0 }?.let { scroll.animateScrollToItem(it) } }
    LazyRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), scroll, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        itemsIndexed(frame.tabs, key = { _, tab -> tab.id }) { _, tab ->
            val on = tab in frame.shown
            val name = actions.title(tab)
            Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(9.dp)).background(if (on) look.card else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name, Modifier.clickable(role = Role.Tab) { frame.show(tab) }.semantics { selected = on }.padding(start = 13.dp, top = 12.dp, bottom = 12.dp, end = 2.dp).widthIn(max = 150.dp),
                    style = Type.small, color = if (on) Type.small.color else look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.size(36.dp, 44.dp).clickable(role = Role.Button) { frame.close(tab) }, Alignment.Center) { Glyph(R.drawable.g_x, "Fermer $name", size = 16.dp) }
            }
        }
        item(key = "+") { GlyphButton(R.drawable.g_plus, "Nouvel onglet") { frame.show(frame.make()) } }
    }
}

/** The panel of everything open. */
@Composable
fun Drawer() {
    val actions = LocalActions.current
    val shell = actions.shell
    val frame = shell.frame
    val look = LocalLook.current
    fun away(then: () -> Unit): () -> Unit = { frame.drawer = false; then() }
    AnimatedVisibility(frame.drawer, enter = fadeIn(tween(140)), exit = fadeOut(tween(140))) {
        Box(Modifier.fillMaxSize().background(Color(0xFF05080E).copy(alpha = .5f)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Fermer") { frame.drawer = false })
    }
    AnimatedVisibility(frame.drawer, enter = slideInHorizontally(tween(200)) { -it }, exit = slideOutHorizontally(tween(160)) { -it }) {
        Column(
            Modifier.fillMaxHeight().widthIn(max = 340.dp).fillMaxWidth(.84f).background(look.sheet).clickable(remember { MutableInteractionSource() }, null) {}
                .statusBarsPadding().verticalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, bottom = 20.dp).navigationBarsPadding(),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ouverts", Modifier.weight(1f), style = Type.heading)
                Box(Modifier.size(44.dp).clip(CircleShape).background(look.accent).clickable(role = Role.Button, onClick = away { frame.show(frame.make()) }), Alignment.Center) { Glyph(R.drawable.g_plus, "Nouvel onglet", tint = look.onAccent) }
            }
            frame.tabs.forEach { tab ->
                key(tab.id) {
                    val name = actions.title(tab)
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (tab in frame.shown) look.card else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.weight(1f).heightIn(min = 54.dp).clickable(role = Role.Tab, onClick = away { frame.show(tab) }).semantics { selected = tab in frame.shown }.padding(start = 8.dp),
                            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                        ) {
                            TabFace(tab)
                            Text(name, style = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        GlyphButton(R.drawable.g_x, "Fermer $name") { frame.close(tab) }
                    }
                }
            }
            Box(Modifier.padding(vertical = 12.dp)) { Rule() }
            @Composable fun row(glyph: Int, text: String, run: () -> Unit) = Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = away(run)).padding(start = 15.dp, end = 8.dp),
                Arrangement.spacedBy(19.dp), Alignment.CenterVertically,
            ) { Glyph(glyph, null); Text(text, style = Type.body) }
            if (frame.split) row(R.drawable.g_square, "Quitter la vue scindée") { frame.unsplit() } else row(R.drawable.g_square_split_vertical, "Vue scindée") { frame.splitWith() }
            row(R.drawable.g_copy_x, "Tout fermer") { frame.closeAll() }
            row(R.drawable.g_house, "Aller à l’accueil") { if (shell.stay?.invoke() != true) shell.home() }
            row(R.drawable.g_pencil, "Personnaliser l’accueil") { if (shell.stay?.invoke() != true) shell.go(Page.HomeEdit) }
            row(R.drawable.g_settings, "Réglages") { if (shell.stay?.invoke() != true) shell.go(Page.Settings) }
        }
    }
}
