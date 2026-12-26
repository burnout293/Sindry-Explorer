package io.github.burnout293.explorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.BuildConfig
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.HomeStyle
import io.github.burnout293.explorer.data.LookStyle
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.data.ViewAs
import io.github.burnout293.explorer.files.Bin
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.RootDrive
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.files.walk
import io.github.burnout293.explorer.system.Drives
import io.github.burnout293.explorer.system.Storage
import java.text.Normalizer
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A page that scrolls as a whole. */
@Composable
fun SimplePage(title: String, content: @Composable ColumnScope.() -> Unit) {
    val shell = LocalActions.current.shell
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(title, { shell.back() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 28.dp).navigationBarsPadding(), content = content)
    }
}

@Composable
fun SettingsPage() {
    val actions = LocalActions.current
    val config = LocalConfig.current
    val store = actions.app.store
    SimplePage("Réglages") {
        Heading("Apparence")
        Choices(LookStyle.entries.map { it to it.label }, config.style) { v -> store.edit { it.copy(style = v) } }
        Heading("Accueil")
        Choices(HomeStyle.entries.map { it to it.label }, config.home) { v -> store.edit { it.copy(home = v) } }
        Heading("Affichage des dossiers")
        Choices(ViewAs.entries.map { it to it.label }, config.view) { v -> store.edit { it.copy(view = v) } }
        SwitchLine("Fichiers cachés", config.hidden) { v -> store.edit { it.copy(hidden = v) } }
        Heading("Corbeille")
        Text("Ce qui attend depuis plus longtemps est effacé à l’ouverture d’Explorer.", Modifier.padding(bottom = 10.dp), style = Type.small, color = LocalLook.current.dim)
        Choices(listOf(7 to "7 jours", 30 to "30 jours", 0 to "Jamais vidée"), config.binDays) { v -> store.edit { it.copy(binDays = v) } }
        Heading("Sécurité")
        SwitchLine("Verrouiller Explorer avec l’empreinte ou le code", config.lock) { v -> store.edit { it.copy(lock = v) } }
        Heading("Volet d’Android")
        Line(R.drawable.g_layout_grid, "Tuiles rapides", "Accès PC, recherche, téléchargements et d’autres") { actions.shell.go(Page.Tiles) }
        Heading("Système")
        SwitchLine("Accès root", config.root) { on ->
            if (!on) {
                store.edit { it.copy(root = false, rootWrite = false) }
                actions.app.drives.remove(Drives.ROOT)
            } else actions.quietly({ RootDrive().works() }) { ok -> if (ok) store.edit { it.copy(root = true) } else actions.shell.say("Ce téléphone ne donne pas d’accès root") }
        }
        if (config.root) SwitchLine("Écriture en root", config.rootWrite) { on ->
            fun set() {
                store.edit { it.copy(rootWrite = on) }
                actions.app.drives.remove(Drives.ROOT)
            }
            if (!on) set() else actions.shell.sheet {
                ConfirmSheet("Autoriser l’écriture en root ?", "Une erreur dans le système peut empêcher le téléphone de démarrer, et il n’y a pas de corbeille.", "Autoriser") { actions.shell.closeSheet(); set() }
            }
        }
        Heading("À propos")
        Line(R.drawable.g_info, "Sindry Explorer ${BuildConfig.VERSION_NAME}", "Composants et licences") { actions.shell.go(Page.Licences) }
    }
}

@Composable
fun LicencesPage() {
    val actions = LocalActions.current
    val app = actions.app
    val text by produceState(emptyList<String>()) { value = withContext(Dispatchers.IO) { app.assets.open("licences.txt").bufferedReader().use { it.readText().split("\n\n") } } }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Composants et licences", { actions.shell.back() })
        LazyColumn(contentPadding = PaddingValues(18.dp)) { items(text.size) { i -> Text(text[i], Modifier.padding(bottom = 12.dp), style = Type.small) } }
    }
}

@Composable
fun TrashPage() {
    val actions = LocalActions.current
    val shell = actions.shell
    val config = LocalConfig.current
    val version by actions.app.jobs.version.collectAsState()
    val drives by actions.app.storage.drives.collectAsState()
    val items by produceState<List<Pair<Drive, Bin.Item>>?>(null, version, drives) {
        value = withContext(Dispatchers.IO) { drives.filter { it.hasBin }.flatMap { d -> runCatching { Bin(d).list() }.getOrDefault(emptyList()).map { d to it } }.sortedByDescending { it.second.time } }
    }
    val all = items.orEmpty()
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Corbeille", { shell.back() }) {
            if (all.isNotEmpty()) GlyphButton(R.drawable.g_trash_2, "Vider la corbeille") {
                shell.sheet { ConfirmSheet("Vider la corbeille ?", "${Texts.items(all.size)}. Cette fois, rien ne sera récupérable.", "Vider") { shell.closeSheet(); actions.erase(all) } }
            }
        }
        if (items?.isEmpty() == true) Empty(R.drawable.g_trash_2, "La corbeille est vide.")
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 40.dp)) {
            items(all, key = { it.second.id }) { (drive, item) ->
                val left = config.binDays - (System.currentTimeMillis() - item.time) / Bin.DAY
                val from = Paths.name(Paths.parent(item.from)).ifEmpty { drive.name }
                val open = {
                    shell.sheet {
                        SheetBody(Paths.name(item.from), "Venait de ${drive.name}/${Paths.parent(item.from)}".trimEnd('/') + ".") {
                            Flow(Modifier.padding(top = 12.dp)) {
                                PillButton("Remettre à sa place", main = true, glyph = R.drawable.g_undo_2) { shell.closeSheet(); actions.restore(drive, listOf(item.id)) }
                                DangerButton("Effacer pour toujours") { shell.closeSheet(); actions.erase(listOf(drive to item)) }
                            }
                        }
                    }
                }
                ListLine(
                    Paths.name(item.from), (if (config.binDays > 0) "Encore ${left.coerceAtLeast(1)} j, v" else "V") + "enait de $from", open,
                    leading = { Face(Place(drive.id, "${Bin.FOLDER}/${item.id}/${item.entry.name}"), item.entry, Modifier.size(42.dp)) },
                )
            }
        }
    }
}

private fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.lowercase()

@Composable
fun FindPage(page: Page.Find) {
    val actions = LocalActions.current
    val shell = actions.shell
    val config = LocalConfig.current
    val root = page.place ?: Place(Storage.PHONE)
    var kind by remember { mutableStateOf<Kind?>(null) }
    val hits = remember { mutableStateListOf<Pair<Place, Entry>>() }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        if (shell.query.isNotEmpty()) return@LaunchedEffect
        focus.requestFocus()
        // Just opened from a tile, the app is not in front yet: the keyboard would stay hidden.
        snapshotFlow { window.isWindowFocused }.first { it }
        keyboard?.show()
    }
    LaunchedEffect(shell.query, kind, config.hidden) {
        hits.clear()
        busy = false
        val word = plain(shell.query.trim())
        if (word.isEmpty() && kind == null) return@LaunchedEffect
        delay(300)
        busy = true
        val batch = ConcurrentLinkedQueue<Pair<Place, Entry>>()
        val drive = actions.app.drives[root.drive]
        val work = launch(Dispatchers.IO) {
            var n = 0
            drive?.walk(root.path) { path, entry ->
                if (!isActive) throw CancellationException()
                if (n >= LIMIT || (entry.hidden && !config.hidden)) return@walk false
                if ((kind == null || Kind.of(entry) == kind) && (word.isEmpty() || word in plain(entry.name))) {
                    batch += Place(root.drive, path) to entry
                    n++
                }
                true
            }
        }
        do {
            delay(120)
            val done = work.isCompleted
            while (true) hits += batch.poll() ?: break
        } while (!done)
        busy = false
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(if (page.place == null) "Rechercher" else "Rechercher dans ${actions.title(page.place)}", { shell.back() })
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 40.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(12.dp)) {
                    Field(shell.query, { shell.query = it }, "Nom du fichier", Modifier.focusRequester(focus), R.drawable.g_search, KeyboardOptions(imeAction = ImeAction.Search), trailing = { if (shell.query.isNotEmpty()) GlyphButton(R.drawable.g_x, "Effacer") { shell.query = "" } })
                    Choices(listOf(null to "Tout", Kind.FOLDER to "Dossiers", Kind.IMAGE to "Images", Kind.VIDEO to "Vidéos", Kind.AUDIO to "Audio", Kind.PDF to "PDF", Kind.ARCHIVE to "Archives", Kind.APP to "APK"), kind) { kind = it }
                    val asked = shell.query.isNotBlank() || kind != null
                    if (asked) Text(if (busy) "Recherche en cours, ${hits.size} trouvés" else if (hits.size >= LIMIT) "Les $LIMIT premiers" else if (hits.isEmpty()) "Aucun fichier trouvé" else if (hits.size == 1) "1 trouvé" else "${hits.size} trouvés", style = Type.small, color = LocalLook.current.dim)
                }
            }
            items(hits, key = { it.first.path }) { (place, entry) ->
                val dir = Place(place.drive, Paths.parent(place.path))
                ListLine(
                    entry.name, dir.path.ifEmpty { actions.title(dir) }, { actions.open(place, entry) }, leading = { Face(place, entry, Modifier.size(42.dp)) },
                    trailing = { if (!entry.dir) GlyphButton(R.drawable.g_folder_open, "Ouvrir son dossier") { shell.open(dir) } },
                )
            }
        }
    }
}

private const val LIMIT = 500
