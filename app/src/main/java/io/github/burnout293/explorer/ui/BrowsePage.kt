package io.github.burnout293.explorer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.data.ViewAs
import io.github.burnout293.explorer.files.ArchiveDrive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.SortBy
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.arranged
import io.github.burnout293.explorer.files.trouble
import io.github.burnout293.explorer.system.Storage
import io.github.burnout293.explorer.net.glyph
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a folder holds, or why it could not be read. [place] tells whether it is the one on screen. */
class Listing(val place: Place, val entries: List<Entry>, val trouble: Trouble? = null)

@Composable
fun BrowsePage() {
    val actions = LocalActions.current
    val shell = actions.shell
    val pane = shell.pane
    val picked = pane.selection.size
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (picked > 0) TopBar(Texts.items(picked), pane.selection::clear, back = R.drawable.g_x) {
            GlyphButton(R.drawable.g_square_check, "Tout sélectionner") { pane.listing?.let { l -> pane.selection.clear(); pane.selection += l.entries.map { it.name } } }
        } else TopBar(actions.title(pane.place), { shell.back() }) {
            GlyphButton(R.drawable.g_search, "Rechercher ici") { shell.go(Page.Find(pane.place)) }
            GlyphButton(R.drawable.g_ellipsis_vertical, "Plus") { shell.sheet { FolderSheet(pane) } }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth >= 640.dp
            Row(Modifier.fillMaxSize()) {
                if (wide) Column(Modifier.width(208.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 10.dp, end = 6.dp)) { Tree() }
                if (shell.double && !wide) Column(Modifier.weight(1f)) { shell.panes.forEachIndexed { i, p -> PaneView(p, i, Modifier.weight(1f)) } }
                else if (shell.double) shell.panes.forEachIndexed { i, p -> PaneView(p, i, Modifier.weight(1f)) }
                else PaneView(shell.panes[0], 0, Modifier.weight(1f))
            }
        }
        ActionBar()
    }
}

fun io.github.burnout293.explorer.Actions.title(place: Place): String = Paths.name(place.path).ifEmpty { app.drives[place.drive]?.name ?: "Injoignable" }

@Composable
private fun PaneView(pane: Pane, index: Int, modifier: Modifier) {
    val actions = LocalActions.current
    val shell = actions.shell
    val config = LocalConfig.current
    val look = LocalLook.current
    val place = pane.place
    val version by actions.app.jobs.version.collectAsState()
    val raw by produceState<Listing?>(pane.listing?.takeIf { it.place == place }, place, version) {
        if (value?.place != place) value = null
        value = withContext(Dispatchers.IO) {
            try {
                Listing(place, (actions.app.drives[place.drive] ?: throw FilesException(Trouble.OFFLINE)).list(place.path))
            } catch (e: IOException) {
                Listing(place, emptyList(), e.trouble())
            }
        }
    }
    val (sort, down) = pane.order(config)
    val listing = remember(raw, sort, down, config.hidden) { raw?.let { Listing(it.place, it.entries.arranged(sort, down, config.hidden), it.trouble) } }
    LaunchedEffect(listing) {
        pane.listing = listing
        // What was selected may have gone since.
        if (listing != null) pane.selection.retainAll(listing.entries.mapTo(HashSet()) { it.name })
    }
    val active = !shell.double || shell.active == index
    fun wake() {
        if (!active) {
            shell.pane.selection.clear()
            shell.active = index
        }
    }
    Column(modifier.fillMaxSize().then(if (shell.double && active) Modifier.border(1.dp, look.accent.copy(alpha = .55f), RoundedCornerShape(4.dp)) else Modifier)) {
        Tabs(pane, ::wake)
        Crumbs(place) { wake(); pane.place = it }
        val open = { entry: Entry -> wake(); if (pane.selection.isNotEmpty()) pane.toggle(entry.name) else actions.open(Place(place.drive, Paths.join(place.path, entry.name)), entry) }
        val pick = { entry: Entry -> wake(); pane.toggle(entry.name) }
        when {
            listing == null -> Unit
            listing.trouble != null -> Column(Modifier.verticalScroll(rememberScrollState())) {
                Empty(
                    R.drawable.g_circle_alert,
                    if (listing.trouble == Trouble.DENIED && place.drive == Storage.PHONE && place.path.startsWith("Android/")) "Android ne laisse pas voir ce dossier. Seul un accès root peut l’ouvrir." else listing.trouble.text + ".",
                )
                Box(Modifier.fillMaxWidth(), Alignment.Center) { PillButton("Réessayer", glyph = R.drawable.g_refresh_cw) { actions.app.storage.refresh(); actions.app.jobs.changed() } }
            }
            listing.entries.isEmpty() -> Empty(R.drawable.g_folder_open, "Ce dossier est vide.")
            else -> Entries(listing, pane, active, open, pick)
        }
    }
}

@Composable
private fun Entries(listing: Listing, pane: Pane, active: Boolean, open: (Entry) -> Unit, pick: (Entry) -> Unit) {
    val config = LocalConfig.current
    val look = LocalLook.current
    val place = listing.place
    @Composable fun mark(entry: Entry): Modifier {
        val on = active && entry.name in pane.selection
        return Modifier.background(if (on) look.accent.copy(alpha = .2f) else androidx.compose.ui.graphics.Color.Transparent).semantics { selected = on }.pressable("Ouvrir", { open(entry) }, { pick(entry) })
    }
    fun full(entry: Entry) = Place(place.drive, Paths.join(place.path, entry.name))
    when (config.view) {
        ViewAs.GRID -> LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxSize(), pane.grid(place), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 20.dp)) {
            items(listing.entries, key = { it.name }) { entry ->
                Column(Modifier.clip(RoundedCornerShape(12.dp)).then(mark(entry)).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Face(full(entry), entry, Modifier.fillMaxWidth().aspectRatio(1f), glyph = 34.dp)
                    Text(entry.name, Modifier.heightIn(min = 30.dp), style = Type.caption, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
        ViewAs.LIST -> LazyColumn(Modifier.fillMaxSize(), pane.list(place), contentPadding = PaddingValues(bottom = 20.dp)) {
            items(listing.entries, key = { it.name }) { entry ->
                Box(mark(entry).padding(horizontal = 14.dp)) {
                    ListLine(entry.name, listOfNotNull(if (entry.time > 0) date(entry.time) else null, if (entry.dir) null else Texts.size(entry.size)).joinToString(", "), leading = { Face(full(entry), entry, Modifier.size(42.dp)) })
                }
            }
        }
        ViewAs.COLUMNS -> BoxWithConstraints(Modifier.fillMaxSize()) {
            // Name and size always; date, then type, when there is room.
            val dates = maxWidth >= 340.dp
            val types = maxWidth >= 520.dp
            @Composable fun RowScope.cell(text: String, width: Int, end: Boolean = false) = Text(text, Modifier.width(width.dp), style = Type.small, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = if (end) TextAlign.End else TextAlign.Start)
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    ColumnTitle(pane, SortBy.NAME, Modifier.weight(1f))
                    if (dates) ColumnTitle(pane, SortBy.DATE, Modifier.width(112.dp))
                    if (types) ColumnTitle(pane, SortBy.TYPE, Modifier.width(108.dp))
                    ColumnTitle(pane, SortBy.SIZE, Modifier.width(68.dp), end = true)
                }
                Rule()
                LazyColumn(Modifier.fillMaxSize(), pane.list(place), contentPadding = PaddingValues(bottom = 20.dp)) {
                    items(listing.entries, key = { it.name }) { entry ->
                        Row(mark(entry).fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Face(full(entry), entry, Modifier.size(26.dp), glyph = 20.dp, round = 5.dp, back = false)
                            Text(entry.name, Modifier.weight(1f), style = Type.small, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            if (dates) cell(if (entry.time > 0) date(entry.time) else "", 112)
                            if (types) cell(Kind.of(entry).label, 108)
                            cell(if (entry.dir) "" else Texts.size(entry.size), 68, end = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnTitle(pane: Pane, by: SortBy, modifier: Modifier, end: Boolean = false) {
    val actions = LocalActions.current
    val config = LocalConfig.current
    val (sort, down) = pane.order(config)
    val on = sort == by
    Row(
        modifier.heightIn(min = 44.dp).clickable(onClickLabel = "Trier", role = Role.Button) {
            pane.fresh = null
            actions.app.store.edit { it.copy(sort = by, down = if (on) !down else by == SortBy.DATE || by == SortBy.SIZE) }
        },
        if (end) Arrangement.End else Arrangement.Start, Alignment.CenterVertically,
    ) {
        Text(by.label, style = Type.small.copy(fontWeight = Type.label.fontWeight), maxLines = 1)
        if (on) Glyph(if (down) R.drawable.g_chevron_down else R.drawable.g_chevron_up, if (down) "Décroissant" else "Croissant", size = 16.dp)
    }
}

@Composable
private fun Tabs(pane: Pane, wake: () -> Unit) {
    val actions = LocalActions.current
    val look = LocalLook.current
    if (pane.tabs.size == 1) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        pane.tabs.forEachIndexed { i, place ->
            val on = i == pane.tab
            Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(9.dp)).background(if (on) look.card else androidx.compose.ui.graphics.Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    actions.title(place),
                    Modifier.clickable(role = Role.Tab) { wake(); pane.show(i) }.semantics { selected = on }.padding(start = 13.dp, top = 12.dp, bottom = 12.dp, end = 2.dp).widthIn(max = 150.dp),
                    style = Type.small, color = if (on) Type.small.color else look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.size(36.dp, 44.dp).clickable(role = Role.Button) { wake(); pane.close(i) }, Alignment.Center) { Glyph(R.drawable.g_x, "Fermer l’onglet", size = 16.dp) }
            }
        }
        GlyphButton(R.drawable.g_plus, "Nouvel onglet") { wake(); pane.open(pane.place) }
    }
}

/** The way from the drive to this folder; each step leads back to it. */
@Composable
private fun Crumbs(place: Place, go: (Place) -> Unit) {
    val actions = LocalActions.current
    val look = LocalLook.current
    val scroll = rememberScrollState()
    LaunchedEffect(place, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        GlyphButton(R.drawable.g_house, "Accueil") { actions.shell.home() }
        var path = ""
        val steps = listOf((actions.app.drives[place.drive]?.name ?: "Injoignable") to "") + Paths.parts(place.path).map { path = Paths.join(path, it); it to path }
        steps.forEachIndexed { i, (name, to) ->
            Glyph(R.drawable.g_chevron_right, null, size = 14.dp, tint = look.dim)
            Text(name, Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { go(place.copy(path = to)) }.padding(horizontal = 8.dp, vertical = 12.dp), style = Type.small, color = if (i == steps.lastIndex) Type.small.color else look.dim, maxLines = 1)
        }
    }
}

/** Where to go: drives, favourites, and the folders of the drive on screen. */
@Composable
fun Tree() {
    val actions = LocalActions.current
    val shell = actions.shell
    val config = LocalConfig.current
    val look = LocalLook.current
    val here = shell.pane.place
    actions.app.storage.drives.collectAsState().value
    val folders by produceState(emptyList<String>(), here.drive) {
        value = withContext(Dispatchers.IO) {
            try { actions.app.drives[here.drive]?.list("").orEmpty().arranged(SortBy.NAME).filter { it.dir }.map { it.name } } catch (_: IOException) { emptyList() }
        }
    }
    @Composable fun row(glyph: Int, name: String, place: Place, deep: Boolean = false) = Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(9.dp)).background(if (here == place) look.card else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(role = Role.Button) { shell.open(place) }.padding(start = if (deep) 24.dp else 10.dp, end = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Glyph(glyph, null, size = if (deep) 18.dp else 20.dp)
        Text(name, style = if (deep) Type.small else Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    actions.openDrives().forEach { drive ->
        row(if (drive.id == Storage.PHONE) R.drawable.g_smartphone else actions.glyph(drive), drive.name, Place(drive.id))
        if (drive.id == here.drive) folders.forEach { row(R.drawable.g_folder, it, Place(drive.id, it), deep = true) }
    }
    if (config.favourites.isNotEmpty()) {
        Heading("Favoris")
        config.favourites.forEach { row(R.drawable.g_star, actions.title(it), it) }
    }
}

fun io.github.burnout293.explorer.Actions.glyph(drive: io.github.burnout293.explorer.files.Drive): Int = when {
    drive.id == Storage.PHONE -> R.drawable.g_smartphone
    drive.id == io.github.burnout293.explorer.system.Drives.ROOT -> R.drawable.g_terminal
    else -> app.store.config.value.servers.firstOrNull { it.driveId == drive.id }?.protocol?.glyph ?: if (drive.id.startsWith("cloud:")) R.drawable.g_cloud else if (drive.id.startsWith("usb-ntfs")) R.drawable.g_hard_drive else R.drawable.g_usb
}

private class Act(val glyph: Int, val text: String, val run: () -> Unit)

@Composable
private fun ActionBar() {
    val actions = LocalActions.current
    val shell = actions.shell
    val pane = shell.pane
    val clip = shell.clip
    val fixed = actions.app.drives[pane.place.drive]?.readOnly != false
    val acts = when {
        pane.selection.isNotEmpty() -> buildList {
            add(Act(R.drawable.g_copy, "Copier") { actions.take(false) })
            if (!fixed) {
                add(Act(R.drawable.g_scissors, "Déplacer") { actions.take(true) })
                add(Act(R.drawable.g_pencil, "Renommer", actions::rename))
                add(Act(R.drawable.g_trash_2, "Supprimer") { actions.delete(pane.place, actions.selected()) })
            }
            add(Act(R.drawable.g_ellipsis_vertical, "Plus") { shell.sheet { SelectionSheet() } })
        }
        actions.app.drives[pane.place.drive] is ArchiveDrive -> listOf(
            Act(R.drawable.g_folder_open, "Extraire ici", actions::extractHere),
            Act(R.drawable.g_folder_plus, "Extraire ailleurs", actions::extractElsewhere),
            Act(R.drawable.g_table_2, "Affichage") { shell.sheet { DisplaySheet() } },
        )
        clip != null -> buildList {
            if (!fixed) add(Act(R.drawable.g_clipboard_paste, "Coller ici (${clip.paths.size})", actions::paste))
            if (!fixed) add(Act(R.drawable.g_folder_plus, "Nouveau", actions::newFolder))
            add(Act(R.drawable.g_x, "Annuler") { shell.clip = null })
        }
        else -> buildList {
            add(Act(R.drawable.g_panel_left, "Volet") { shell.sheet { SheetBody("Aller à") { Tree() } } })
            if (!fixed) add(Act(R.drawable.g_folder_plus, "Nouveau", actions::newFolder))
            add(Act(R.drawable.g_table_2, "Affichage") { shell.sheet { DisplaySheet() } })
            add(Act(R.drawable.g_columns_2, "Double", shell::toggleDouble))
        }
    }
    Rule()
    Row(Modifier.fillMaxWidth().navigationBarsPadding()) {
        acts.forEach { act ->
            Column(
                Modifier.weight(1f).heightIn(min = 58.dp).clickable(role = Role.Button, onClick = act.run).padding(vertical = 8.dp),
                Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
            ) {
                Glyph(act.glyph, null)
                Text(act.text, style = Type.narrowCaption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun FolderSheet(pane: Pane) {
    val actions = LocalActions.current
    val shell = actions.shell
    val place = pane.place
    val loved = place in LocalConfig.current.favourites
    SheetBody(actions.title(place)) {
        Line(R.drawable.g_plus, "Nouvel onglet") { shell.closeSheet(); pane.open(place) }
        Line(R.drawable.g_star, if (loved) "Retirer des favoris" else "Ajouter aux favoris") { shell.closeSheet(); actions.favourite(place) }
        Line(R.drawable.g_refresh_cw, "Actualiser") { shell.closeSheet(); actions.app.jobs.changed() }
        Line(R.drawable.g_info, "Détails") { actions.quietly({ actions.app.drives[place.drive]?.stat(place.path) }) { it?.let { entry -> shell.sheet { DetailsSheet(place, entry.copy(name = actions.title(place))) } } } }
    }
}

@Composable
private fun SelectionSheet() {
    val actions = LocalActions.current
    val shell = actions.shell
    val pane = shell.pane
    val place = pane.place
    val names = pane.selection.toList()
    val paths = actions.selected()
    val one = pane.listing?.entries?.firstOrNull { it.name == names.singleOrNull() }
    val fixed = actions.app.drives[place.drive]?.readOnly != false
    SheetBody(if (names.size == 1) names[0] else Texts.items(names.size)) {
        if (shell.double) {
            val other = shell.panes[1 - shell.active].place
            Line(R.drawable.g_copy, "Copier vers l’autre volet", actions.title(other)) { shell.closeSheet(); pane.selection.clear(); actions.send(Clip(place.drive, paths, false), other) }
            if (!fixed) Line(R.drawable.g_scissors, "Déplacer vers l’autre volet", actions.title(other)) { shell.closeSheet(); pane.selection.clear(); actions.send(Clip(place.drive, paths, true), other) }
        }
        Line(R.drawable.g_share_2, "Partager", "Avec une autre appli") { shell.closeSheet(); actions.share(place, paths) }
        Line(R.drawable.g_qr_code, "Vers un téléphone", "Par QR code") {
            shell.closeSheet()
            pane.selection.clear()
            actions.activity.askNotifications()
            actions.quietly({ actions.app.web.run { offer(gifts(place, paths)) } }) { shell.go(Page.Give) }
        }
        if (!fixed) Line(R.drawable.g_file_archive, "Compresser en zip") { actions.compress(place, paths) }
        if (one != null && !one.dir) Line(R.drawable.g_external_link, "Ouvrir avec") { shell.closeSheet(); actions.openWith(Place(place.drive, paths[0]), one) }
        if (one != null && one.dir) {
            val folder = Place(place.drive, paths[0])
            Line(R.drawable.g_plus, "Ouvrir dans un onglet") { shell.closeSheet(); pane.open(folder) }
            Line(R.drawable.g_star, if (folder in LocalConfig.current.favourites) "Retirer des favoris" else "Ajouter aux favoris") { shell.closeSheet(); pane.selection.clear(); actions.favourite(folder) }
        }
        if (one != null) Line(R.drawable.g_info, "Détails") { shell.sheet { DetailsSheet(Place(place.drive, paths[0]), one) } }
    }
}
