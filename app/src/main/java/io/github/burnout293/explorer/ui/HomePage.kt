package io.github.burnout293.explorer.ui

import android.content.ContentResolver
import android.content.Context
import android.os.Bundle
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.Actions
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.HomeStyle
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.data.Slot
import io.github.burnout293.explorer.data.Tool
import io.github.burnout293.explorer.data.slots
import io.github.burnout293.explorer.files.Bin
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Space
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.system.Drives
import io.github.burnout293.explorer.system.Storage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class Facts(val space: Space? = null, val pictures: Long = 0, val sounds: Long = 0, val binned: Int = 0, val recent: List<Pair<Place, Entry>> = emptyList(), val counts: Map<Place, Int?> = emptyMap(), val spaces: Map<String, Space?> = emptyMap())

@Composable
fun HomePage() {
    val actions = LocalActions.current
    val shell = actions.shell
    val config = LocalConfig.current
    val version by actions.app.jobs.version.collectAsState()
    val web by actions.app.web.state.collectAsState()
    val disks = actions.app.usb.state.collectAsState().value.disks
    val drives by actions.app.storage.drives.collectAsState()
    val phone = drives.firstOrNull { it.id == Storage.PHONE }
    val slots = config.slots()
    // The folders whose content is counted.
    val places = slots.mapNotNull { slot -> when (slot) { is Slot.Folder -> slot.place; is Slot.Of -> slot.tool.place.takeIf { slot.tool != Tool.ROOT } } }
    val facts by produceState(Facts(), version, drives, places) {
        withContext(Dispatchers.IO) {
            val resolver = actions.app.contentResolver
            value = Facts(
                phone?.space(), sum(resolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI) + sum(resolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI),
                sum(resolver, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI), drives.filter { it.hasBin }.sumOf { runCatching { Bin(it).list().size }.getOrDefault(0) },
                phone?.let { recent(actions.app, it) }.orEmpty(),
                places.associateWith { place -> (actions.app.drives[place.drive] as? LocalDrive)?.let { runCatching { it.list(place.path).count { e -> !e.hidden } }.getOrNull() } },
                drives.associate { it.id to it.space() },
            )
        }
    }
    fun note(slot: Slot): String? = when (slot) {
        is Slot.Folder -> facts.counts[slot.place]?.let(Texts::items) ?: if (slot.place.drive == Storage.PHONE) null else actions.app.drives[slot.place.drive]?.name
        is Slot.Of -> when (slot.tool) {
            Tool.STORAGE -> facts.space?.let { "${Texts.size(it.free)} libres" }
            Tool.DOWNLOADS, Tool.DOCUMENTS, Tool.PHOTOS -> facts.counts[slot.tool.place]?.let(Texts::items)
            Tool.PC -> if (web.full) "Allumé" else "Éteint"
            Tool.SEND -> if (web.gifts != null) "Allumé" else "Par QR code, sans rien installer"
            Tool.NET -> if (config.servers.isEmpty()) "PC, NAS, box, serveurs" else config.servers.joinToString(", ") { it.name }
            Tool.CLOUD -> if (config.clouds.isEmpty()) "Google Drive, OneDrive, Dropbox, NAS" else config.clouds.joinToString(", ") { it.name }
            Tool.APPS -> "Ouvrir, extraire l’APK, désinstaller"
            Tool.CLEAN -> "Doublons, gros fichiers, dossiers anciens"
            Tool.TRASH -> if (facts.binned == 0) "Vide" else Texts.items(facts.binned)
            Tool.ROOT -> if (config.rootWrite) "Root, lecture et écriture" else "Root, lecture seule"
        }
    }
    // A usual folder that this phone does not have is not worth a place.
    val here = slots.filterNot { it is Slot.Of && (it.tool == Tool.DOCUMENTS || it.tool == Tool.PHOTOS || it.tool == Tool.DOWNLOADS) && it.tool.place in facts.counts && facts.counts[it.tool.place] == null }
    val (away, front) = here.partition { it.key in config.away }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Explorer", null) {
            GlyphButton(R.drawable.g_search, "Rechercher") { shell.go(Page.Find()) }
            GlyphButton(R.drawable.g_settings, "Réglages") { shell.go(Page.Settings) }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val grid = config.home == HomeStyle.GRID
            LazyVerticalGrid(
                if (!grid) GridCells.Adaptive(320.dp) else if (maxWidth < 560.dp) GridCells.Fixed(3) else GridCells.Adaptive(118.dp),
                Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(if (grid) 6.dp else 0.dp),
            ) {
                @Composable fun door(title: String, note: String?, onLong: (() -> Unit)?, open: () -> Unit, face: @Composable () -> Unit) =
                    if (grid) Cell(title, open, onLong, face) else ListLine(title, note, open, onLong = onLong, leading = face)
                if (config.gauge) item(key = "gauge", span = { GridItemSpan(maxLineSpan) }) { PhoneCard(facts) { shell.open(Place(Storage.PHONE)) } }
                items(drives.filter { it.id != Storage.PHONE }, key = { "drive " + it.id }) { d ->
                    door(d.name, facts.spaces[d.id]?.let { "${Texts.size(it.free)} libres sur ${Texts.size(it.total)}" }, null, { shell.open(Place(d.id)) }) { Big(R.drawable.g_usb, grid) }
                }
                if (disks.isNotEmpty()) item(key = "usb") { door("Disques USB", "Lire un disque de Windows, retirer une clé", null, { shell.go(Page.Usb) }) { Big(R.drawable.g_hard_drive, grid) } }
                items(front, key = { it.key }) { slot ->
                    door(actions.name(slot), note(slot), { shell.sheet { SlotSheet(slot) } }, { shell.enter(slot) }) { SlotFace(slot, if (grid) 56.dp else 42.dp) }
                }
                if (away.isNotEmpty()) item(key = "more") { door("Plus…", away.joinToString(", ") { actions.name(it) }, null, { shell.sheet { MoreSheet(away) } }) { Big(R.drawable.g_ellipsis, grid) } }
                if (facts.recent.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { Heading("Récents") }
                    items(facts.recent, span = { if (grid) GridItemSpan(maxLineSpan) else GridItemSpan(1) }) { (place, entry) ->
                        ListLine(
                            entry.name, "${date(entry.time)}, ${Texts.size(entry.size)}, ${Paths.name(Paths.parent(place.path)).ifEmpty { "Stockage principal" }}", { actions.open(place, entry) },
                            leading = { Face(place, entry, Modifier.size(42.dp)) },
                        )
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.navigationBarsPadding()) }
            }
        }
    }
}

@Composable
private fun Big(glyph: Int, grid: Boolean) = Tile(if (grid) 56.dp else 42.dp) { Glyph(glyph, null, size = if (grid) 29.dp else 22.dp) }

@Composable
private fun PhoneCard(facts: Facts, onClick: () -> Unit) {
    val look = LocalLook.current
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(look.card).clickable(role = Role.Button, onClick = onClick).padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        // Half a screen may be too narrow for both on one line.
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Glyph(R.drawable.g_smartphone, null)
                Text("Stockage principal", style = Type.strong)
            }
            facts.space?.let { Text("${Texts.size(it.total - it.free)} sur ${Texts.size(it.total)}", style = Type.small, color = look.dim) }
        }
        val space = facts.space
        if (space == null || space.total <= 0) Spacer(Modifier.height(25.dp)) else {
            val used = space.total - space.free
            val other = (used - facts.pictures - facts.sounds).coerceAtLeast(0)
            Meter(listOf(facts.pictures, facts.sounds, other).map { it.toFloat() / space.total })
            Text(
                listOfNotNull("Photos et vidéos ${Texts.size(facts.pictures)}", facts.sounds.takeIf { it > 0 }?.let { "musique ${Texts.size(it)}" }, "applis et autres ${Texts.size(other)}").joinToString(", "),
                style = Type.small, color = look.dim,
            )
        }
    }
}

/** A big icon over its name. */
@Composable
private fun Cell(title: String, open: () -> Unit, onLong: (() -> Unit)?, face: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).combinedClickable(role = Role.Button, onLongClick = onLong, onClick = open).padding(horizontal = 4.dp, vertical = 10.dp),
    Arrangement.spacedBy(7.dp), Alignment.CenterHorizontally,
) {
    face()
    Text(title, style = Type.small, textAlign = TextAlign.Center, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

private fun sum(resolver: ContentResolver, table: android.net.Uri): Long = try {
    resolver.query(table, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use { rows ->
        var total = 0L
        while (rows.moveToNext()) total += rows.getLong(0)
        total
    } ?: 0
} catch (_: RuntimeException) {
    0
}

/** The latest files, from Android's own index: reading the whole storage would take far too long. */
private fun recent(context: Context, phone: LocalDrive): List<Pair<Place, Entry>> = try {
    val args = Bundle().apply {
        putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.MIME_TYPE} IS NOT NULL")
        putInt(ContentResolver.QUERY_ARG_LIMIT, 60)
    }
    @Suppress("DEPRECATION")
    context.contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns.DATA), args, null)?.use { rows ->
        val found = mutableListOf<Pair<Place, Entry>>()
        while (rows.moveToNext() && found.size < 8) {
            val path = File(rows.getString(0) ?: continue).takeIf { it.startsWith(phone.root) }?.toRelativeString(phone.root) ?: continue
            if (path.split('/').any { it.startsWith(".") }) continue
            val entry = phone.stat(path) ?: continue
            if (!entry.dir) found += Place(phone.id, path) to entry
        }
        found
    }.orEmpty()
} catch (_: RuntimeException) {
    emptyList()
}

/** Every drive the side panel can lead to. */
fun Actions.openDrives(): List<Drive> = app.store.config.value.let { config ->
    app.storage.drives.value + app.usb.state.value.open.values.flatten() + (config.servers.map { it.driveId } + config.clouds.map { it.driveId }).mapNotNull { app.drives[it] } + listOfNotNull(if (config.root) app.drives[Drives.ROOT] else null)
}
