package io.github.burnout293.explorer.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.ByName
import io.github.burnout293.explorer.files.Clean
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Idle
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.jobs.Outcome
import io.github.burnout293.explorer.system.Apps
import io.github.burnout293.explorer.system.Installer
import io.github.burnout293.explorer.system.Storage
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private enum class AppsBy(val label: String) { MINE("Installées"), SIZE("Par taille"), SYSTEM("Système") }

@Composable
fun AppsPage() {
    val actions = LocalActions.current
    val shell = actions.shell
    val app = actions.app
    val version by app.jobs.version.collectAsState()
    var by by remember { mutableStateOf(AppsBy.MINE) }
    var word by remember { mutableStateOf("") }
    val all by produceState<List<Apps.App>?>(null, version) { value = withContext(Dispatchers.IO) { Apps(app).list().sortedWith(compareBy(ByName) { it.name }) } }
    val shown = remember(all, by, word) {
        all.orEmpty().filter { (by == AppsBy.SYSTEM) == it.system && word.trim().lowercase() in "${it.name} ${it.id}".lowercase() }.let { list -> if (by == AppsBy.SIZE) list.sortedByDescending { it.size } else list }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Applis", { shell.back() })
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 40.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(12.dp)) {
                    Field(word, { word = it }, "Nom de l’appli", glyph = R.drawable.g_search)
                    Choices(AppsBy.entries.map { it to it.label }, by) { by = it }
                    Text(if (all == null) "Lecture des applis" else if (shown.isEmpty()) "Aucune appli" else "${shown.size} ${if (shown.size == 1) "appli" else "applis"}, ${Texts.size(shown.sumOf { it.size })} sans leurs données", style = Type.small, color = LocalLook.current.dim)
                }
            }
            items(shown, key = { it.id }) { one ->
                ListLine(one.name, "Version ${one.version}, ${Texts.size(one.size)}", { shell.sheet { AppSheet(one) } }, leading = { AppFace(one.id) })
            }
        }
    }
}

@Composable
private fun AppFace(id: String) {
    val app = LocalActions.current.app
    val icon by produceState<ImageBitmap?>(null, id) { value = withContext(Dispatchers.IO) { runCatching { app.packageManager.getApplicationIcon(id).toBitmap(126, 126).asImageBitmap() }.getOrNull() } }
    icon?.let { Image(it, null, Modifier.size(42.dp)) } ?: Tile { Glyph(R.drawable.g_package, null) }
}

@Composable
private fun AppSheet(one: Apps.App) {
    val actions = LocalActions.current
    val shell = actions.shell
    val app = actions.app
    SheetBody(one.name, "Version ${one.version}, ${Texts.size(one.size)}\n${one.id}") {
        if (one.opens) Line(R.drawable.g_external_link, "Ouvrir") { shell.closeSheet(); app.packageManager.getLaunchIntentForPackage(one.id)?.let(actions::launch) }
        Line(R.drawable.g_download, "Extraire l’APK", "Dans ${Apps.FOLDER}") {
            shell.closeSheet()
            app.jobs.start("Extraction de ${one.name}", { outcome ->
                if (outcome is Outcome.Done) shell.say("APK extrait", "Voir") { shell.open(Place(Storage.PHONE, Apps.FOLDER)) }
                else if (outcome is Outcome.Failed) shell.say(outcome.trouble.text)
            }) {
                Apps(app).extract(one, app.drives[Storage.PHONE] ?: throw FilesException(Trouble.OFFLINE), Apps.FOLDER)
                Report(1, 0, emptyList())
            }
        }
        Line(R.drawable.g_info, "Fiche dans les réglages d’Android") { shell.closeSheet(); actions.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${one.id}"))) }
        if (one.id != app.packageName) Line(R.drawable.g_trash_2, if (one.system) "Désinstaller les mises à jour" else "Désinstaller", "Android demande confirmation") {
            shell.closeSheet()
            @Suppress("DEPRECATION")
            actions.launch(Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:${one.id}")))
        }
    }
}

/** What was found, without what has gone since. */
private fun Clean.of(what: Junk): List<List<Pair<String, Entry>>> = when (what) {
    Junk.TWINS -> twins
    Junk.BIG -> big.map(::listOf)
    Junk.APPS -> apps.map(::listOf)
}

private fun Clean.left(drive: LocalDrive?): Clean {
    fun here(all: List<Pair<String, Entry>>) = all.filter { drive?.file(it.first)?.exists() == true }
    return Clean(here(big), twins.map(::here).filter { it.size > 1 }, here(apps), idle)
}

@Composable
fun CleanPage() {
    val actions = LocalActions.current
    val shell = actions.shell
    val app = actions.app
    val version by app.jobs.version.collectAsState()
    var step by remember { mutableStateOf("") }
    LaunchedEffect(version) {
        val drive = app.drives[Storage.PHONE] as? LocalDrive ?: return@LaunchedEffect
        shell.cleaning = withContext(Dispatchers.IO) {
            shell.cleaning?.left(drive) ?: run {
                val installer = Installer(app)
                try { Clean.scan(drive, { installer.isInstalled(drive.file(it)) }, { !isActive }) { step = it } } catch (_: CancellationException) { null }
            }
        }
    }
    val found = shell.cleaning
    SimplePage("Nettoyage") {
        Text("Rien n’est effacé sans ton accord, et tout passe par la corbeille.", Modifier.padding(bottom = 8.dp), style = Type.small, color = LocalLook.current.dim)
        if (found == null) Line(R.drawable.g_search, "Recherche en cours", step, onClick = null) else {
            fun line(what: Junk, glyph: Int, count: Int, size: Long): @Composable () -> Unit = { Line(glyph, what.label, if (count == 0) "Aucun" else Texts.items(count) + if (size > 0) ", ${Texts.size(size)}" else "", onClick = if (count == 0) null else ({ shell.go(Page.Sweep(what)) })) }
            line(Junk.TWINS, R.drawable.g_files, found.twins.sumOf { it.size - 1 }, found.twinSize)()
            line(Junk.BIG, R.drawable.g_film, found.big.size, found.big.sumOf { it.second.size })()
            line(Junk.APPS, R.drawable.g_package, found.apps.size, found.apps.sumOf { it.second.size })()
            val months = LocalConfig.current.oldMonths
            val (none, old) = remember(found, months) { found.idle.empty.size to found.idle.old(Idle.before(months)).size }
            Line(R.drawable.g_folder, "Dossiers vides ou anciens", "${if (none == 0) "Aucun vide" else if (none == 1) "1 vide" else "$none vides"}, $old sans changement depuis ${span(months)}") { shell.go(Page.Idle) }
            Flow(Modifier.padding(top = 16.dp)) {
                PillButton("Chercher à nouveau", glyph = R.drawable.g_refresh_cw) { shell.cleaning = null; app.jobs.changed() }
                PillButton("Ouvrir la corbeille", glyph = R.drawable.g_trash_2) { shell.go(Page.Trash) }
            }
        }
    }
}

@Composable
fun SweepPage(what: Junk) {
    val actions = LocalActions.current
    val shell = actions.shell
    val version by actions.app.jobs.version.collectAsState()
    val phone = Place(Storage.PHONE)
    LaunchedEffect(version) { shell.cleaning = withContext(Dispatchers.IO) { shell.cleaning?.left(actions.app.drives[Storage.PHONE] as? LocalDrive) } }
    val groups = shell.cleaning?.of(what).orEmpty()
    val chosen = remember { mutableStateListOf<String>() }
    val size = groups.flatten().filter { it.first in chosen }.sumOf { it.second.size.coerceAtLeast(0) }
    fun toggle(path: String, group: List<Pair<String, Entry>>) {
        // The last copy of a file is the file itself.
        if (path in chosen) chosen -= path else if (group.size > 1 && group.count { it.first !in chosen } == 1) shell.say("Garde au moins un exemplaire") else chosen += path
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(what.label, { shell.back() })
        if (groups.isEmpty()) Empty(R.drawable.g_sparkles, "Plus rien à nettoyer ici.")
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 20.dp)) {
            if (groups.isNotEmpty()) item {
                Text(if (what == Junk.TWINS) "Des fichiers identiques, octet pour octet. Le plus ancien est en tête de chaque groupe." else "Touche ce que tu veux mettre à la corbeille.", Modifier.padding(bottom = 8.dp), style = Type.small, color = LocalLook.current.dim)
            }
            groups.forEach { group ->
                if (group.size > 1) item(key = "g" + group[0].first) { Heading("${group.size} fois ${Texts.size(group[0].second.size)}") }
                items(group, key = { it.first }) { (path, entry) ->
                    ListLine(
                        entry.name, listOfNotNull(Paths.parent(path).ifEmpty { "Stockage principal" }, if (entry.dir) null else Texts.size(entry.size)).joinToString(", "), { toggle(path, group) },
                        leading = { Face(Place(phone.drive, path), entry, Modifier.size(42.dp)) },
                        trailing = {
                            if (!entry.dir) GlyphButton(R.drawable.g_folder_open, "Ouvrir son dossier") { shell.open(Place(phone.drive, Paths.parent(path))) }
                            Glyph(if (path in chosen) R.drawable.g_square_check else R.drawable.g_square, if (path in chosen) "Choisi" else "Non choisi")
                        },
                    )
                }
            }
        }
        if (groups.isNotEmpty()) Row(Modifier.navigationBarsPadding().padding(horizontal = 18.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (chosen.isEmpty()) PillButton(if (what == Junk.TWINS) "Garder les plus anciens" else "Tout choisir", glyph = R.drawable.g_square_check) { groups.forEach { g -> chosen += (if (g.size > 1) g.drop(1) else g).map { it.first } } }
            else {
                DangerButton("Supprimer ${if (size > 0) Texts.size(size) else Texts.items(chosen.size)}") { actions.delete(phone, chosen.toList()) { chosen.clear() } }
                PillButton("Annuler") { chosen.clear() }
            }
        }
    }
}
