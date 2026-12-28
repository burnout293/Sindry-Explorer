package io.github.burnout293.explorer.view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.TextFile
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.replace
import io.github.burnout293.explorer.files.trouble
import io.github.burnout293.explorer.ui.ConfirmSheet
import io.github.burnout293.explorer.ui.DetailsSheet
import io.github.burnout293.explorer.ui.Empty
import io.github.burnout293.explorer.ui.GlyphButton
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.LocalLook
import io.github.burnout293.explorer.ui.TopBar
import io.github.burnout293.explorer.ui.Type
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Beyond this a text is only shown, and only its beginning. */
private const val EDITABLE = 512 * 1024

private class Loaded(val file: TextFile?, val trouble: Trouble? = null, val cut: Boolean = false)

@Composable
fun TextView(place: Place, entry: Entry) {
    val actions = LocalActions.current
    val shell = actions.shell
    val drive = actions.app.drives[place.drive]
    val loaded by produceState<Loaded?>(null) {
        value = withContext(Dispatchers.IO) {
            try {
                val bytes = (drive ?: throw FilesException(Trouble.OFFLINE)).read(place.path).use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    while (out.size() <= EDITABLE) out.write(buffer, 0, input.read(buffer).takeIf { it > 0 } ?: break)
                    out.toByteArray()
                }
                val cut = bytes.size > EDITABLE
                // A cut must not fall in the middle of a letter.
                Loaded(TextFile.of(if (cut) bytes.copyOf(bytes.lastIndexOf('\n'.code.toByte()).takeIf { it > 0 } ?: EDITABLE) else bytes), cut = cut)
            } catch (e: IOException) {
                Loaded(null, e.trouble())
            }
        }
    }
    val text = loaded?.file
    val state = remember(text) { TextFieldState(text?.text.orEmpty()) }
    var saved by remember(text) { mutableStateOf(text?.text.orEmpty()) }
    val fixed = loaded?.cut == true || drive?.readOnly != false
    fun changed() = !fixed && text != null && !state.text.contentEquals(saved)

    DisposableEffect(state, saved) {
        shell.stay = {
            if (changed()) {
                shell.sheet { ConfirmSheet("Quitter sans enregistrer ?", "Tes changements seront perdus.", "Quitter") { shell.stay = null; shell.closeSheet(); shell.back() } }
                true
            } else false
        }
        onDispose { shell.stay = null }
    }
    val dirty by remember(state) { derivedStateOf { changed() } }
    DisposableEffect(dirty) {
        val draft = Any()
        if (dirty) actions.app.drafts += draft
        onDispose { actions.app.drafts -= draft }
    }
    fun save() {
        val now = state.text.toString()
        val bytes = text?.bytes(now) ?: return shell.say("Un caractère n’existe pas dans l’encodage de ce fichier")
        actions.quietly({ drive!!.replace(place.path, bytes) }) { saved = now; actions.app.jobs.changed(); shell.say("Enregistré") }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(entry.name, { shell.back() }) {
            if (text != null && !fixed) GlyphButton(R.drawable.g_save, "Enregistrer", onClick = ::save)
            GlyphButton(R.drawable.g_info, "Détails") { shell.sheet { DetailsSheet(place, entry) } }
        }
        val style = Type.small.copy(fontFamily = FontFamily.Monospace, lineHeight = 21.sp)
        Box(Modifier.weight(1f)) {
            when {
                loaded == null -> Unit
                loaded?.trouble != null -> Empty(R.drawable.g_circle_alert, loaded!!.trouble!!.text + ".")
                text == null -> Empty(R.drawable.g_file, "Ce fichier ne contient pas du texte.")
                fixed -> Column {
                    if (loaded?.cut == true) Text("Fichier trop gros pour être modifié ici : seul son début est affiché.", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), style = Type.small, color = LocalLook.current.dim)
                    SelectionContainer { LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp)) { items(text.text.lines()) { Text(it, style = style) } } }
                }
                else -> BasicTextField(state, Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 6.dp).navigationBarsPadding(), textStyle = style, cursorBrush = SolidColor(LocalLook.current.accent))
            }
        }
    }
}
