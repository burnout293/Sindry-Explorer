package io.github.burnout293.explorer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.data.ViewAs
import io.github.burnout293.explorer.files.Clash
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.SortBy
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.files.walk
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SheetBody(title: String, why: String? = null, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 22.dp)) {
        Text(title, style = Type.heading)
        if (why != null) Text(why, Modifier.padding(top = 6.dp, bottom = 6.dp), style = Type.small, color = LocalLook.current.dim)
        content()
    }

@Composable
fun DangerButton(text: String, onClick: () -> Unit) = Row(
    Modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFFC93A36)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Glyph(R.drawable.g_trash_2, null, size = 19.dp)
    Text(text, style = Type.label)
}

@Composable
fun ConfirmSheet(title: String, why: String, button: String, onYes: () -> Unit) {
    val shell = LocalActions.current.shell
    SheetBody(title, why) {
        Flow(Modifier.padding(top = 12.dp)) {
            DangerButton(button, onYes)
            PillButton("Annuler", onClick = shell::closeSheet)
        }
    }
}

@Composable
fun ClashSheet(names: List<String>, onChoose: (Clash) -> Unit) = SheetBody(
    when (names.size) {
        1 -> "${names[0]} existe déjà ici"
        2 -> "${names[0]} et 1 autre existent déjà ici"
        else -> "${names[0]} et ${names.size - 1} autres existent déjà ici"
    },
    "Rien n’est remplacé sans ton accord. Deux dossiers du même nom sont réunis, sauf si tu gardes les deux.",
) {
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton("Garder les deux", Modifier.fillMaxWidth(), main = true) { onChoose(Clash.BOTH) }
        PillButton("Passer ces fichiers", Modifier.fillMaxWidth()) { onChoose(Clash.SKIP) }
        DangerButton("Remplacer") { onChoose(Clash.REPLACE) }
    }
}

@Composable
fun NameSheet(title: String, value: String, onName: (String, (String) -> Unit) -> Unit) {
    var text by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(value, androidx.compose.ui.text.TextRange(0, value.lastIndexOf('.').takeIf { it > 0 } ?: value.length))) }
    var wrong by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun submit() {
        val name = text.text.trim()
        wrong = Paths.problem(name)
        if (wrong == null) onName(name) { wrong = it }
    }
    SheetBody(title) {
        FieldValue(text, { text = it; wrong = null }, "Nom", Modifier.padding(top = 12.dp), Modifier.focusRequester(focus), KeyboardOptions(imeAction = ImeAction.Done), KeyboardActions { submit() })
        Text(wrong.orEmpty(), Modifier.padding(vertical = 8.dp), style = Type.small)
        Flow {
            PillButton("Valider", main = true, onClick = ::submit)
            PillButton("Annuler", onClick = LocalActions.current.shell::closeSheet)
        }
    }
}

/** How folders are shown and sorted. */
@Composable
fun DisplaySheet() {
    val actions = LocalActions.current
    val config by actions.app.store.config.collectAsState()
    val pane = actions.shell.pane
    val (sort, down) = pane.order(config)
    fun order(by: SortBy, back: Boolean) {
        pane.fresh = null
        actions.app.store.edit { it.copy(sort = by, down = back) }
    }
    SheetBody("Affichage") {
        Column(Modifier.padding(top = 10.dp)) { Choices(ViewAs.entries.map { it to it.label }, config.view) { v -> actions.app.store.edit { it.copy(view = v) } } }
        Heading("Trier par")
        Choices(SortBy.entries.map { it to it.label }, sort) { v -> order(v, v == SortBy.DATE || v == SortBy.SIZE) }
        SwitchLine("Ordre inverse", down) { v -> order(sort, v) }
        SwitchLine("Fichiers cachés", config.hidden) { v -> actions.app.store.edit { it.copy(hidden = v) } }
    }
}

fun date(time: Long): String = if (time <= 0) "Date inconnue" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

@Composable
fun DetailsSheet(place: Place, entry: Entry) {
    val actions = LocalActions.current
    val weight by produceState<Pair<Long, Int>?>(if (entry.dir) null else entry.size to 1) {
        if (entry.dir) withContext(Dispatchers.IO) {
            var size = 0L
            var files = 0
            actions.app.drives[place.drive]?.walk(place.path) { _, e -> if (!e.dir) { size += e.size.coerceAtLeast(0); files++ }; true }
            value = size to files
        }
    }
    SheetBody(entry.name) {
        val drive = actions.app.drives[place.drive]
        listOf(
            "Type" to Kind.of(entry).label,
            "Taille" to (weight?.let { Texts.size(it.first) } ?: "Calcul en cours"),
            "Contient" to if (entry.dir) weight?.let { "${it.second} fichiers" }.orEmpty() else "",
            "Modifié" to date(entry.time),
            "Dossier" to "${drive?.name.orEmpty()}/${Paths.parent(place.path)}".trimEnd('/'),
            "Lien" to if (entry.link) "Oui" else "",
        ).filter { it.second.isNotEmpty() }.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(label, Modifier.weight(.35f), style = Type.body, color = LocalLook.current.dim)
                Text(value, Modifier.weight(1f), style = Type.body)
            }
        }
    }
}

@Composable
fun PasswordSheet(name: String, onWord: (String, (String) -> Unit) -> Unit) {
    var word by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    SheetBody(name, "Cette archive est protégée par un mot de passe.") {
        Column(Modifier.padding(top = 8.dp)) { Secret(word, { word = it; wrong = "" }, "Mot de passe", { onWord(word) { wrong = it } }, Modifier.focusRequester(focus)) }
        Text(wrong, Modifier.padding(vertical = 8.dp), style = Type.small)
        Flow {
            PillButton("Ouvrir", main = true) { if (word.isNotEmpty()) onWord(word) { wrong = it } }
            PillButton("Annuler", onClick = LocalActions.current.shell::closeSheet)
        }
    }
}

/** A field that hides what is typed, unless asked otherwise. */
@Composable
fun Secret(value: String, onChange: (String) -> Unit, hint: String, onDone: () -> Unit = {}, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    Field(
        value, onChange, hint, modifier, options = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, imeAction = ImeAction.Done), actions = KeyboardActions { onDone() },
        hidden = !shown, trailing = { GlyphButton(R.drawable.g_eye_off, if (shown) "Cacher" else "Montrer") { shown = !shown } },
    )
}
