package io.github.burnout293.explorer.ui

import android.content.ContentResolver
import android.content.Context
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.Actions
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.HomeStyle
import io.github.burnout293.explorer.data.Place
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

/** A line or a tile of the first page. */
class Door(val glyph: Int, val title: String, val note: String?, val open: () -> Unit)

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
    val known = buildList {
        add(Place(Storage.PHONE, Environment.DIRECTORY_DOWNLOADS) to (R.drawable.g_download to "Téléchargements"))
        add(Place(Storage.PHONE, Environment.DIRECTORY_DOCUMENTS) to (R.drawable.g_file_text to "Documents"))
        add(Place(Storage.PHONE, Environment.DIRECTORY_DCIM) to (R.drawable.g_image to "Photos"))
        config.favourites.forEach { add(it to (R.drawable.g_star to Paths.name(it.path).ifEmpty { actions.app.drives[it.drive]?.name ?: "Favori" })) }
    }
    val facts by produceState(Facts(), version, drives, config.favourites) {
        withContext(Dispatchers.IO) {
            val resolver = actions.app.contentResolver
            value = Facts(
                phone?.space(), sum(resolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI) + sum(resolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI),
                sum(resolver, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI), drives.filter { it.hasBin }.sumOf { runCatching { Bin(it).list().size }.getOrDefault(0) },
                phone?.let { recent(actions.app, it) }.orEmpty(),
                known.associate { (place, _) -> place to (actions.app.drives[place.drive] as? LocalDrive)?.let { runCatching { it.list(place.path).count { e -> !e.hidden } }.getOrNull() } },
                drives.associate { it.id to it.space() },
            )
        }
    }
    val doors = buildList {
        known.forEach { (place, look) ->
            val there = facts.counts[place]
            // A usual folder that this phone does not have is not worth a line.
            if (there != null || place in config.favourites) add(Door(look.first, look.second, there?.let(Texts::items)) { shell.open(place) })
        }
        drives.filter { it.id != Storage.PHONE }.forEach { d ->
            add(Door(R.drawable.g_usb, d.name, facts.spaces[d.id]?.let { "${Texts.size(it.free)} libres sur ${Texts.size(it.total)}" }) { shell.open(Place(d.id)) })
        }
        if (disks.isNotEmpty()) add(Door(R.drawable.g_hard_drive, "Disques USB", "Lire un disque de Windows, retirer une clé") { shell.go(Page.Usb) })
        addAll(moreDoors(actions, web))
        add(Door(R.drawable.g_trash_2, "Corbeille", if (facts.binned == 0) "Vide" else Texts.items(facts.binned)) { shell.go(Page.Trash) })
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Explorer", null) {
            GlyphButton(R.drawable.g_search, "Rechercher") { shell.go(Page.Find()) }
            GlyphButton(R.drawable.g_settings, "Réglages") { shell.go(Page.Settings) }
        }
        val tiles = config.home == HomeStyle.TILES
        LazyVerticalGrid(
            GridCells.Adaptive(if (tiles) 158.dp else 320.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(if (tiles) 10.dp else 0.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { PhoneCard(facts) { shell.open(Place(Storage.PHONE)) } }
            items(doors) { door -> if (tiles) DoorTile(door) else Line(door.glyph, door.title, door.note, onClick = door.open) }
            if (facts.recent.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { Heading("Récents") }
                items(facts.recent, span = { if (tiles) GridItemSpan(maxLineSpan) else GridItemSpan(1) }) { (place, entry) ->
                    ListLine(
                        entry.name, "${date(entry.time)}, ${Texts.size(entry.size)}, ${Paths.name(Paths.parent(place.path)).ifEmpty { "Stockage interne" }}", { actions.open(place, entry) },
                        leading = { Face(place, entry, Modifier.size(42.dp)) },
                    )
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun PhoneCard(facts: Facts, onClick: () -> Unit) {
    val look = LocalLook.current
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(look.card).clickable(role = Role.Button, onClick = onClick).padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Glyph(R.drawable.g_smartphone, null)
            Text("Stockage interne", Modifier.weight(1f), style = Type.strong)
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

@Composable
private fun DoorTile(door: Door) = Column(
    Modifier.heightIn(min = 104.dp).clip(RoundedCornerShape(12.dp)).background(LocalLook.current.card).clickable(role = Role.Button, onClick = door.open).padding(14.dp),
    verticalArrangement = Arrangement.SpaceBetween,
) {
    Glyph(door.glyph, null)
    Column(Modifier.padding(top = 14.dp)) {
        Text(door.title, style = Type.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(door.note.orEmpty(), style = Type.small, color = LocalLook.current.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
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

/** The doors to the other pages of the app. */
private fun moreDoors(actions: Actions, web: io.github.burnout293.explorer.web.WebState): List<Door> = actions.app.store.config.value.let { config ->
    listOfNotNull(
        Door(R.drawable.g_monitor_smartphone, "Accès PC", if (web.full) "Allumé" else "Éteint") { actions.shell.go(Page.Access) },
        Door(R.drawable.g_qr_code, "Vers un téléphone", if (web.gifts != null) "Allumé" else "Par QR code, sans rien installer") { actions.shell.go(Page.Give) },
        Door(R.drawable.g_network, "Réseau", if (config.servers.isEmpty()) "PC, NAS, box, serveurs" else config.servers.joinToString(", ") { it.name }) { actions.shell.go(Page.Net) },
        Door(R.drawable.g_cloud, "Cloud", if (config.clouds.isEmpty()) "Google Drive, OneDrive, Dropbox" else config.clouds.joinToString(", ") { it.name }) { actions.shell.go(Page.Cloud) },
        Door(R.drawable.g_layout_grid, "Applis", "Ouvrir, extraire l’APK, désinstaller") { actions.shell.go(Page.Apps) },
        Door(R.drawable.g_sparkles, "Nettoyage", "Doublons, gros fichiers, APK inutiles") { actions.shell.go(Page.Clean) },
        if (config.root) Door(R.drawable.g_terminal, "Système", if (config.rootWrite) "Root, lecture et écriture" else "Root, lecture seule") { actions.shell.open(Place(Drives.ROOT)) } else null,
    )
}

/** Every drive the side panel can lead to. */
fun Actions.openDrives(): List<Drive> = app.store.config.value.let { config ->
    app.storage.drives.value + app.usb.state.value.open.values.flatten() + (config.servers.map { it.driveId } + config.clouds.map { it.driveId }).mapNotNull { app.drives[it] } + listOfNotNull(if (config.root) app.drives[Drives.ROOT] else null)
}
