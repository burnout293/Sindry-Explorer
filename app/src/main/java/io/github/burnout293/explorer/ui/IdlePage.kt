package io.github.burnout293.explorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Idle
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.system.Storage
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private val Spans = listOf(6, 12, 24, 60)
const val MOST_MONTHS = 240

fun span(months: Int): String = when {
    months == 12 -> "1 an"
    months % 12 == 0 -> "${months / 12} ans"
    else -> "$months mois"
}

/** Folders where nothing changed for long, and folders with nothing inside. Nothing is ticked beforehand. */
@Composable
fun IdlePage() {
    val actions = LocalActions.current
    val shell = actions.shell
    val store = actions.app.store
    val months = LocalConfig.current.oldMonths
    val version by actions.app.jobs.version.collectAsState()
    var empty by rememberSaveable { mutableStateOf(false) }
    var other by rememberSaveable { mutableStateOf(months !in Spans) }
    var typed by rememberSaveable { mutableStateOf("$months") }
    val chosen = remember { mutableStateListOf<String>() }
    // Read again after each change: a folder where something new came is not old any more.
    val idle by produceState<Idle?>(null, version) {
        value = withContext(Dispatchers.IO) { actions.app.drives[Storage.PHONE]?.let { drive -> try { Idle.scan(drive) { !isActive } } catch (_: CancellationException) { null } } } ?: value
    }
    val list = remember(idle, months, empty) { idle?.run { if (empty) this.empty else old(Idle.before(months)) } }
    LaunchedEffect(list) { if (list != null) chosen.retainAll(list.mapTo(HashSet()) { it.path }) }
    fun months(value: Int) = store.edit { it.copy(oldMonths = value) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Vides ou anciens", { shell.back() })
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 20.dp)) {
            item {
                Choices(listOf(false to "Anciens", true to "Vides"), empty) { empty = it; chosen.clear() }
                if (!empty) {
                    Heading("Aucun fichier modifié depuis")
                    Choices(Spans.map { it to span(it) } + (0 to "Autre"), if (other) 0 else months) { v -> other = v == 0; if (v > 0) months(v) else typed = "$months" }
                    if (other) Field(typed, { text ->
                        typed = text.filter(Char::isDigit).take(3)
                        typed.toIntOrNull()?.takeIf { it in 1..MOST_MONTHS }?.let(::months)
                    }, "Nombre de mois, de 1 à $MOST_MONTHS", Modifier.padding(top = 10.dp), options = KeyboardOptions(keyboardType = KeyboardType.Number), trailing = { Text("mois", Modifier.padding(end = 14.dp), style = Type.small) })
                }
                Text(
                    if (empty) "Des dossiers sans aucun fichier, même caché." else "La date du fichier le plus récent compte, sous-dossiers compris. Android ne dit pas quand un fichier a été ouvert : vérifie avant de supprimer.",
                    Modifier.padding(vertical = 10.dp), style = Type.small, color = LocalLook.current.dim,
                )
            }
            if (list == null) item { Empty(R.drawable.g_search, "Recherche en cours") }
            else if (list.isEmpty()) item { Empty(R.drawable.g_sparkles, if (empty) "Aucun dossier vide." else "Aucun dossier si ancien.") }
            items(list.orEmpty(), key = { it.path }) { folder ->
                val on = folder.path in chosen
                val where = Paths.parent(folder.path).ifEmpty { "Stockage principal" }
                ListLine(
                    folder.name, if (empty) where else "$where\n${Texts.size(folder.size)}, ${if (folder.files == 1) "1 fichier" else "${folder.files} fichiers"}, dernier le ${DateFormat.getDateInstance(DateFormat.SHORT).format(Date(folder.last))}",
                    { if (on) chosen -= folder.path else chosen += folder.path }, leading = { Tile { Glyph(R.drawable.g_folder, null) } },
                    trailing = {
                        GlyphButton(R.drawable.g_folder_open, "Ouvrir ${folder.name}") { shell.open(Place(Storage.PHONE, folder.path)) }
                        Glyph(if (on) R.drawable.g_square_check else R.drawable.g_square, if (on) "Choisi" else "Non choisi")
                    },
                )
            }
        }
        if (!list.isNullOrEmpty()) Row(Modifier.navigationBarsPadding().padding(horizontal = 18.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (chosen.isEmpty()) PillButton("Tout cocher", glyph = R.drawable.g_square_check) { chosen += list.map { it.path } }
            else {
                DangerButton("Supprimer ${Texts.items(chosen.size)}") { actions.delete(Place(Storage.PHONE), chosen.toList()) { chosen.clear() } }
                PillButton("Annuler") { chosen.clear() }
            }
        }
    }
}
