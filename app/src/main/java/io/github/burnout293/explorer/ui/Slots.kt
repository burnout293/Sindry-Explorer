package io.github.burnout293.explorer.ui

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.burnout293.explorer.Actions
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Badge
import io.github.burnout293.explorer.data.Config
import io.github.burnout293.explorer.data.HomeStyle
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.data.Slot
import io.github.burnout293.explorer.data.Tool
import io.github.burnout293.explorer.data.dressed
import io.github.burnout293.explorer.data.moved
import io.github.burnout293.explorer.data.slots
import io.github.burnout293.explorer.data.toggled
import io.github.burnout293.explorer.data.withoutFolder
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.system.Drives
import io.github.burnout293.explorer.system.Storage
import kotlin.math.roundToInt

/** The yellow of a folder shortcut. */
val FolderYellow = Color(0xFFF3C55B)
private val OnFolder = Color(0xFF33260A)

/** The icons one can choose. Their names are saved: they must stay. */
val Badges: Map<String, Int> = linkedMapOf(
    "star" to R.drawable.g_star, "heart" to R.drawable.g_heart, "bookmark" to R.drawable.g_bookmark, "folder" to R.drawable.g_folder, "house" to R.drawable.g_house,
    "download" to R.drawable.g_download, "text" to R.drawable.g_file_text, "image" to R.drawable.g_image, "camera" to R.drawable.g_camera, "film" to R.drawable.g_film,
    "music" to R.drawable.g_music, "headphones" to R.drawable.g_headphones, "mic" to R.drawable.g_mic, "tv" to R.drawable.g_tv, "gamepad" to R.drawable.g_gamepad_2,
    "briefcase" to R.drawable.g_briefcase, "school" to R.drawable.g_graduation_cap, "book" to R.drawable.g_book_open, "receipt" to R.drawable.g_receipt, "bank" to R.drawable.g_landmark,
    "calendar" to R.drawable.g_calendar, "mail" to R.drawable.g_mail, "user" to R.drawable.g_user, "users" to R.drawable.g_users, "baby" to R.drawable.g_baby,
    "paw" to R.drawable.g_paw_print, "car" to R.drawable.g_car, "plane" to R.drawable.g_plane, "map" to R.drawable.g_map, "cart" to R.drawable.g_shopping_cart,
    "utensils" to R.drawable.g_utensils, "coffee" to R.drawable.g_coffee, "gift" to R.drawable.g_gift, "sport" to R.drawable.g_dumbbell, "trophy" to R.drawable.g_trophy,
    "key" to R.drawable.g_key, "lock" to R.drawable.g_lock, "wrench" to R.drawable.g_wrench, "code" to R.drawable.g_code, "database" to R.drawable.g_database,
    "drive" to R.drawable.g_hard_drive, "phone" to R.drawable.g_smartphone, "screen" to R.drawable.g_monitor_smartphone, "network" to R.drawable.g_network, "cloud" to R.drawable.g_cloud,
    "palette" to R.drawable.g_palette, "rocket" to R.drawable.g_rocket, "flame" to R.drawable.g_flame, "leaf" to R.drawable.g_leaf, "sun" to R.drawable.g_sun,
    "moon" to R.drawable.g_moon, "umbrella" to R.drawable.g_umbrella, "package" to R.drawable.g_package, "sparkles" to R.drawable.g_sparkles, "terminal" to R.drawable.g_terminal,
)

private val BadgeColors = listOf(
    "Couleur de départ" to 0, "Rouge" to 0xFFFF8A80, "Orange" to 0xFFFFB26B, "Jaune" to 0xFFF3C55B, "Vert" to 0xFF8FD694, "Turquoise" to 0xFF6FD6CB,
    "Bleu" to 0xFF8AB8FF, "Violet" to 0xFFC3A6FF, "Rose" to 0xFFFF9CCB, "Blanc" to 0xFFFFFFFF,
).map { (name, color) -> name to color.toLong().toInt() }

val Tool.place: Place?
    get() = when (this) {
        Tool.STORAGE -> Place(Storage.PHONE)
        Tool.DOWNLOADS -> Place(Storage.PHONE, Environment.DIRECTORY_DOWNLOADS)
        Tool.DOCUMENTS -> Place(Storage.PHONE, Environment.DIRECTORY_DOCUMENTS)
        Tool.PHOTOS -> Place(Storage.PHONE, Environment.DIRECTORY_DCIM)
        Tool.ROOT -> Place(Drives.ROOT)
        else -> null
    }

private val Tool.page: Page?
    get() = when (this) {
        Tool.PC -> Page.Access
        Tool.SEND -> Page.Give
        Tool.NET -> Page.Net
        Tool.CLOUD -> Page.Cloud
        Tool.APPS -> Page.Apps
        Tool.CLEAN -> Page.Clean
        Tool.TRASH -> Page.Trash
        else -> null
    }

private val Tool.glyph: Int
    get() = when (this) {
        Tool.STORAGE -> R.drawable.g_smartphone
        Tool.DOWNLOADS -> R.drawable.g_download
        Tool.DOCUMENTS -> R.drawable.g_file_text
        Tool.PHOTOS -> R.drawable.g_image
        Tool.PC -> R.drawable.g_monitor_smartphone
        Tool.SEND -> R.drawable.g_qr_code
        Tool.NET -> R.drawable.g_network
        Tool.CLOUD -> R.drawable.g_cloud
        Tool.APPS -> R.drawable.g_layout_grid
        Tool.CLEAN -> R.drawable.g_sparkles
        Tool.TRASH -> R.drawable.g_trash_2
        Tool.ROOT -> R.drawable.g_terminal
    }

fun Actions.name(slot: Slot): String = when (slot) {
    is Slot.Folder -> Paths.name(slot.place.path).ifEmpty { app.drives[slot.place.drive]?.name ?: "Dossier" }
    is Slot.Of -> when (slot.tool) {
        Tool.STORAGE -> "Stockage principal"
        Tool.DOWNLOADS -> "Téléchargements"
        Tool.DOCUMENTS -> "Documents"
        Tool.PHOTOS -> "Photos"
        Tool.PC -> "Accès PC"
        Tool.SEND -> "Vers un téléphone"
        Tool.NET -> "Réseau"
        Tool.CLOUD -> "Cloud"
        Tool.APPS -> "Applis"
        Tool.CLEAN -> "Nettoyage"
        Tool.TRASH -> "Corbeille"
        Tool.ROOT -> "Système"
    }
}

/** What leads to [place] on the first page. */
fun Actions.slot(place: Place): Slot? = if (place in app.store.config.value.favourites) Slot.Folder(place) else Tool.entries.firstOrNull { it.place == place }?.let(Slot::Of)

fun Shell.enter(slot: Slot) = when (slot) {
    is Slot.Folder -> open(slot.place)
    is Slot.Of -> slot.tool.place?.let(::open) ?: go(slot.tool.page!!)
}

/** A tool is a line drawing on a square, the shortcut to a folder is a coloured folder. */
@Composable
fun SlotFace(slot: Slot, size: Dp = 42.dp) {
    val badge = LocalConfig.current.badges[slot.key] ?: Badge()
    val chosen = Badges[badge.glyph]
    when (slot) {
        is Slot.Of -> Tile(size) { Glyph(chosen ?: slot.tool.glyph, null, size = size * .52f, tint = if (badge.color == 0) Color.White else Color(badge.color)) }
        is Slot.Folder -> Box(Modifier.size(size), Alignment.Center) {
            Glyph(R.drawable.d_folder, null, size = size, tint = if (badge.color == 0) FolderYellow else Color(badge.color))
            Glyph(chosen ?: R.drawable.g_star, null, Modifier.padding(top = size * .1f), size * .4f, OnFolder)
        }
    }
}

/** What a long press on the first page offers. */
@Composable
fun SlotSheet(slot: Slot, arranging: Boolean = false) {
    val actions = LocalActions.current
    val shell = actions.shell
    val config = LocalConfig.current
    val store = actions.app.store
    SheetBody(actions.name(slot), (slot as? Slot.Folder)?.let { "Raccourci vers ${listOfNotNull(actions.app.drives[it.place.drive]?.name, it.place.path.ifEmpty { null }).joinToString("/")}" }) {
        if (!arranging) {
            Line(R.drawable.g_plus, "Ouvrir dans un onglet") { shell.closeSheet(); shell.frame.run { show(make { enter(slot) }) } }
            Line(R.drawable.g_square_split_vertical, "Ouvrir en vue scindée") { shell.closeSheet(); shell.frame.run { splitWith(make { enter(slot) }) } }
        }
        Line(R.drawable.g_palette, "Changer l’icône") { shell.sheet { IconSheet(slot) } }
        val away = slot.key in config.away
        Line(if (away) R.drawable.g_eye else R.drawable.g_ellipsis, if (away) "Remettre sur l’accueil" else "Ranger dans « Plus… »") { shell.closeSheet(); store.edit { it.toggled(slot.key) } }
        if (slot is Slot.Folder) Line(R.drawable.g_x, "Retirer de l’accueil", "Le dossier et ses fichiers restent où ils sont") {
            shell.closeSheet()
            val before = store.config.value
            store.edit { it.withoutFolder(slot.place) }
            shell.say("Raccourci retiré, dossier intact", "Annuler") { store.edit { it.copy(favourites = before.favourites, order = before.order, away = before.away, badges = before.badges) } }
        }
        if (!arranging) Line(R.drawable.g_pencil, "Personnaliser l’accueil") { shell.go(Page.HomeEdit) }
    }
}

@Composable
private fun IconSheet(slot: Slot) {
    val actions = LocalActions.current
    val config = LocalConfig.current
    val look = LocalLook.current
    val badge = config.badges[slot.key] ?: Badge()
    fun set(new: Badge) = actions.app.store.edit { it.dressed(slot.key, new) }
    SheetBody("Icône : ${actions.name(slot)}") {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            SlotFace(slot, 56.dp)
            Flow { PillButton("Terminé", main = true, onClick = actions.shell::closeSheet); if (badge != Badge()) PillButton("Icône de départ") { set(Badge()) } }
        }
        Flow {
            BadgeColors.forEach { (name, color) ->
                val on = badge.color == color
                Box(
                    Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.RadioButton) { set(badge.copy(color = color)) }.semantics { contentDescription = name; selected = on }
                        .then(if (on) Modifier.border(2.dp, look.accent, CircleShape) else Modifier).padding(7.dp).background(if (color != 0) Color(color) else if (slot is Slot.Folder) FolderYellow else look.card, CircleShape),
                    Alignment.Center,
                ) { if (color == 0) Glyph(R.drawable.g_refresh_cw, null, size = 15.dp, tint = if (slot is Slot.Folder) OnFolder else Color.White) }
            }
        }
        Heading("Dessin")
        Flow {
            Badges.forEach { (name, glyph) ->
                val on = badge.glyph == name
                Box(
                    Modifier.size(48.dp).clip(RoundedCornerShape(13.dp)).background(look.card).clickable(role = Role.RadioButton) { set(badge.copy(glyph = name)) }.semantics { contentDescription = "Icône $name"; selected = on }
                        .then(if (on) Modifier.border(2.dp, look.accent, RoundedCornerShape(13.dp)) else Modifier),
                    Alignment.Center,
                ) { Glyph(glyph, null) }
            }
        }
    }
}

/** What is kept in "Plus…". */
@Composable
fun MoreSheet(slots: List<Slot>) {
    val shell = LocalActions.current.shell
    val actions = LocalActions.current
    SheetBody("Plus…") {
        slots.forEach { slot -> ListLine(actions.name(slot), null, { shell.enter(slot) }, onLong = { shell.sheet { SlotSheet(slot) } }, leading = { SlotFace(slot) }) }
        Line(R.drawable.g_pencil, "Personnaliser l’accueil") { shell.go(Page.HomeEdit) }
    }
}

private val RowHeight = 60.dp

/** Order, visibility and icons of the first page. */
@Composable
fun HomeEditPage() {
    val actions = LocalActions.current
    val shell = actions.shell
    val config = LocalConfig.current
    val store = actions.app.store
    val scroll = rememberScrollState()
    val look = LocalLook.current
    val height = with(LocalDensity.current) { RowHeight.toPx() }
    val saved = config.slots()
    // The order under the finger, saved when it lifts.
    val rows = remember { mutableStateListOf<Slot>() }
    var held by remember { mutableStateOf<String?>(null) }
    var shift by remember { mutableFloatStateOf(0f) }
    var top by remember { mutableFloatStateOf(0f) }
    val table = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var grab by remember { mutableFloatStateOf(0f) }
    var room by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(saved) { if (held == null) { rows.clear(); rows += saved } }
    fun settle() {
        var at = rows.indexOfFirst { it.key == held }
        if (at < 0) return
        while (shift > height / 2 && at < rows.lastIndex) { rows.add(at + 1, rows.removeAt(at)); at++; shift -= height }
        while (shift < -height / 2 && at > 0) { rows.add(at - 1, rows.removeAt(at)); at--; shift += height }
    }
    fun drop() {
        val key = held ?: return
        val at = rows.indexOfFirst { it.key == key }
        held = null
        shift = 0f
        if (at >= 0) store.edit { it.moved(key, at) }
    }
    // Near an edge, the page follows.
    LaunchedEffect(held) {
        while (held != null) {
            withFrameNanos { }
            val y = top + rows.indexOfFirst { it.key == held } * height + shift - scroll.value
            val by = if (y < height * .6f) -height / 9 else if (y > room - height * 1.6f) height / 9 else 0f
            if (by != 0f) {
                val old = scroll.value
                scroll.scrollTo((old + by).roundToInt())
                shift += scroll.value - old
                settle()
            }
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Personnaliser l’accueil", { shell.back() })
        Column(Modifier.weight(1f).onPlaced { room = it.size.height.toFloat() }.verticalScroll(scroll).padding(start = 18.dp, end = 18.dp, bottom = 28.dp).navigationBarsPadding()) {
            Choices(HomeStyle.entries.map { it to it.label }, config.home) { v -> store.edit { it.copy(home = v) } }
            SwitchLine("Barre du stockage en haut", config.gauge) { v -> store.edit { it.copy(gauge = v) } }
            Heading("Outils et dossiers")
            Text("Glisse une poignée pour changer l’ordre. Éteint, un élément se range dans « Plus… ». Touche un nom pour changer son icône.", Modifier.padding(bottom = 8.dp), style = Type.small, color = look.dim)
            Column(Modifier.onPlaced { table[0] = it; top = it.positionInParent().y }) {
                rows.forEachIndexed { index, slot ->
                    key(slot.key) {
                        val mine = held == slot.key
                        val name = actions.name(slot)
                        val on = slot.key !in config.away
                        val here by rememberUpdatedState(index)
                        val handle = remember { arrayOfNulls<LayoutCoordinates>(1) }
                        fun finger(at: Offset): Float = handle[0]?.let { own -> table[0]?.takeIf { it.isAttached && own.isAttached }?.localPositionOf(own, at)?.y } ?: 0f
                        Row(
                            Modifier.fillMaxWidth().height(RowHeight).zIndex(if (mine) 1f else 0f).graphicsLayer { translationY = if (mine) shift else 0f }
                                .clip(RoundedCornerShape(12.dp)).background(if (mine) look.sheet else Color.Transparent),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(40.dp, RowHeight).onPlaced { handle[0] = it }.pointerInput(slot.key) {
                                    // Measured on the page: the handle itself moves under the finger.
                                    detectVerticalDragGestures({ grab = finger(it) - here * height; shift = 0f; held = slot.key }, { drop() }, { drop() }) { change, _ ->
                                        change.consume()
                                        shift = finger(change.position) - grab - rows.indexOfFirst { it.key == slot.key } * height
                                        settle()
                                    }
                                }.semantics {
                                    contentDescription = "Déplacer $name"
                                    customActions = listOf(
                                        CustomAccessibilityAction("Monter") { store.edit { it.moved(slot.key, here - 1) }; true },
                                        CustomAccessibilityAction("Descendre") { store.edit { it.moved(slot.key, here + 1) }; true },
                                    )
                                },
                                Alignment.Center,
                            ) { Glyph(R.drawable.g_grip_vertical, null, tint = look.dim) }
                            Row(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button) { shell.sheet { SlotSheet(slot, true) } }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                SlotFace(slot)
                                Text(name, style = Type.body, color = if (on) Type.body.color else look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Box(
                                Modifier.size(60.dp, RowHeight).clickable(role = Role.Switch) { store.edit { it.toggled(slot.key) } }
                                    .semantics { contentDescription = "Afficher $name"; stateDescription = if (on) "Affiché" else "Dans Plus" },
                                Alignment.Center,
                            ) { SwitchMark(on) }
                        }
                    }
                }
            }
            Flow(Modifier.padding(top = 16.dp)) {
                PillButton("Ajouter un dossier", glyph = R.drawable.g_folder_plus) { shell.open(Place(Storage.PHONE)); shell.say("Ouvre le dossier, puis son menu, puis « Ajouter à l’accueil »") }
                PillButton("Ordre de départ", glyph = R.drawable.g_refresh_cw) {
                    val before = store.config.value
                    store.edit { it.copy(order = emptyList(), away = emptySet()) }
                    shell.say("Ordre de départ remis", "Annuler") { store.edit { it.copy(order = before.order, away = before.away) } }
                }
            }
        }
    }
}
