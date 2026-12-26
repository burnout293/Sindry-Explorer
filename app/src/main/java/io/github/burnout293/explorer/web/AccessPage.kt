package io.github.burnout293.explorer.web

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.burnout293.explorer.Actions
import io.github.burnout293.explorer.ExplorerApp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Stay
import io.github.burnout293.explorer.ui.Choices
import io.github.burnout293.explorer.ui.ConfirmSheet
import io.github.burnout293.explorer.ui.Flow
import io.github.burnout293.explorer.ui.Glyph
import io.github.burnout293.explorer.ui.Heading
import io.github.burnout293.explorer.ui.Line
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.LocalConfig
import io.github.burnout293.explorer.ui.LocalLook
import io.github.burnout293.explorer.ui.PillButton
import io.github.burnout293.explorer.ui.Secret
import io.github.burnout293.explorer.ui.SheetBody
import io.github.burnout293.explorer.ui.SimplePage
import io.github.burnout293.explorer.ui.SwitchLine
import io.github.burnout293.explorer.ui.Type
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val DAY = 86_400_000L
private val NAMES = mapOf("lagon" to "Lagon", "braise" to "Braise", "dunes" to "Dunes")

@Composable
fun AccessPage() {
    val actions = LocalActions.current
    val web = actions.app.web
    val state by web.state.collectAsState()
    val pc = LocalConfig.current.pc
    val all = addresses()
    SimplePage("Accès PC") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Power(state.full, if (state.full) "Éteindre" else "Allumer") {
                if (state.full) web.closePc() else actions.openPc()
            }
            if (!state.full) Soft(state.note ?: "Allume, puis retrouve tes fichiers dans le navigateur du PC. Rien à installer sur l’ordinateur.")
            else if (all?.isEmpty() == true) Soft(NO_WIFI)
            else if (all != null) {
                Soft("Ouvre cette adresse dans le navigateur du PC, sur le même Wi-Fi.")
                Code(web, all, state.port)
            }
        }
        Heading("Fond de la page")
        Walls()
        Heading("Allumage automatique")
        Auto()
        Heading("Code et PC connus")
        Line(R.drawable.g_shield_check, "Ajouter à mon appli MFA", "Google, Microsoft Authenticator et d’autres") { actions.shell.sheet { MfaSheet() } }
        SwitchLine("Proposer « Se souvenir de ce PC »", pc.remember) { on -> web.set { it.copy(remember = on, known = if (on) it.known else emptyList()) } }
        Soft("Coché sur le PC, il évite de retaper le code pendant 30 jours. Ne le coche que sur un PC à toi.", align = TextAlign.Start)
        val now = System.currentTimeMillis()
        pc.known.filter { it.until > now }.forEach { known ->
            val days = ((known.until - now + DAY - 1) / DAY).toInt()
            Line(R.drawable.g_monitor, known.name, if (days > 1) "Encore $days jours" else "Dernier jour", trailing = { PillButton("Oublier") { web.forget(known.mark) } }, onClick = null)
        }
        Heading("Options")
        SwitchLine("Lecture seule", pc.readOnly) { on -> web.set { it.copy(readOnly = on) } }
        Soft("Le PC peut regarder et télécharger, sans rien modifier.", align = TextAlign.Start)
        SwitchLine("Mot de passe fixe", pc.word.isNotEmpty()) { on ->
            actions.shell.sheet {
                if (on) WordSheet {}
                else ConfirmSheet("Retirer le mot de passe ?", "Le code suffira sur la page web, et le lecteur réseau de Windows s’éteint.", "Retirer") { web.word("") }
            }
        }
        Soft("Demandé sur la page web en plus du code. C’est aussi la clé du lecteur réseau de Windows.", align = TextAlign.Start)
        SwitchLine("Lecteur réseau de Windows", pc.dav) { on ->
            if (on && pc.word.isEmpty()) actions.shell.sheet { WordSheet { web.set { it.copy(dav = true) } } } else web.set { it.copy(dav = on) }
        }
        Soft(
            if (pc.dav && state.full && !all.isNullOrEmpty()) "Dans l’explorateur de Windows, « Connecter un lecteur réseau » : \\\\${all[0]}@${state.port}\\dav. Nom libre, et ton mot de passe fixe."
            else "Pour ajouter le téléphone à « Ce PC », comme un disque. Le mot de passe fixe suffit pour y entrer, sans code.",
            align = TextAlign.Start,
        )
        Soft("Hors de tes Wi-Fi choisis, l’accès s’éteint après 15 min sans activité. La connexion n’est pas chiffrée : garde-la pour ton Wi-Fi, pas pour un réseau public.", Modifier.padding(top = 18.dp), TextAlign.Start)
    }
}

/** The address, and the code with the time it has left. */
@Composable
private fun Code(web: WebAccess, all: List<String>, port: Int) {
    val look = LocalLook.current
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(250)
        }
    }
    val code = Totp.code(web.seed(), Totp.turn(now))
    val left = Totp.left(now)
    Address(all, port, "#$code") {
        Row(Modifier.clearAndSetSemantics { contentDescription = "Code $code" }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Text(code.take(3) + " " + code.drop(3), style = Type.result)
            Canvas(Modifier.size(30.dp)) {
                val line = Stroke(4.dp.toPx())
                drawCircle(look.rule, size.minDimension / 2 - 2.dp.toPx(), style = line)
                val edge = 2.dp.toPx()
                drawArc(look.accent, -90f, 360f * left / 30, false, androidx.compose.ui.geometry.Offset(edge, edge), androidx.compose.ui.geometry.Size(size.width - 2 * edge, size.height - 2 * edge), style = line)
            }
        }
        Text("Change dans $left s", style = Type.small, color = look.dim)
    }
}

@Composable
private fun Walls() {
    val actions = LocalActions.current
    val web = actions.app.web
    val pc = LocalConfig.current.pc
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), Arrangement.spacedBy(10.dp)) {
        (Site.WALLS + if (pc.photo > 0) listOf(Site.PHOTO) else emptyList()).forEach { name ->
            Wall(NAMES[name] ?: "Ma photo", pc.wall == name, name, pc.photo) { web.wall = name }
        }
    }
    Flow(Modifier.padding(top = 8.dp)) {
        PillButton(if (pc.photo > 0) "Changer ma photo" else "Choisir une photo du téléphone", glyph = R.drawable.g_image) {
            actions.activity.pickPhoto { uri -> actions.quietly({ web.photo(actions.app.shrink(uri)) }) {} }
        }
    }
}

@Composable
private fun Wall(label: String, on: Boolean, name: String, version: Long, onClick: () -> Unit) {
    val app = LocalActions.current.app
    val look = LocalLook.current
    val shape = RoundedCornerShape(10.dp)
    val picture by produceState<Bitmap?>(null, name, version) {
        value = withContext(Dispatchers.IO) {
            val small = BitmapFactory.Options().apply { inSampleSize = 8 }
            try {
                if (name == Site.PHOTO) BitmapFactory.decodeFile(File(app.filesDir, "fond.jpg").path, small) else app.assets.open("web/$name.webp").use { BitmapFactory.decodeStream(it, null, small) }
            } catch (_: IOException) {
                null
            }
        }
    }
    Column(Modifier.selectable(on, role = Role.RadioButton, onClick = onClick), Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(124.dp, 78.dp).clip(shape).background(look.card).then(if (on) Modifier.border(3.dp, look.accent, shape) else Modifier)) {
            picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().then(if (on) Modifier.padding(3.dp).clip(RoundedCornerShape(7.dp)) else Modifier), contentScale = ContentScale.Crop) }
        }
        Text(label, style = Type.small, color = if (on) Color.White else look.dim)
    }
}

/** At most [side] pixels wide: enough for a computer, light enough for the Wi-Fi. */
private fun ExplorerApp.shrink(uri: Uri, side: Int = 2560): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) return ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
        val part = (side.toFloat() / maxOf(info.size.width, info.size.height)).coerceAtMost(1f)
        decoder.setTargetSize((info.size.width * part).toInt().coerceAtLeast(1), (info.size.height * part).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    fun <T> read(use: (java.io.InputStream) -> T): T = contentResolver.openInputStream(uri)?.use(use) ?: throw IOException("Image illisible")
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    read { BitmapFactory.decodeStream(it, null, size) }
    var step = 1
    while (maxOf(size.outWidth, size.outHeight) / (step * 2) >= side) step *= 2
    return read { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = step }) } ?: throw IOException("Image illisible")
}

@Composable
private fun Auto() {
    val actions = LocalActions.current
    val web = actions.app.web
    val arrival = actions.app.arrival
    val pc = LocalConfig.current.pc
    var missing by remember { mutableStateOf(emptyList<Need>()) }
    LifecycleResumeEffect(pc.auto) {
        missing = arrival.missing()
        // An answer just given may be all that was waited for.
        if (pc.auto) arrival.look()
        onPauseOrDispose {}
    }
    fun change(auto: Boolean) {
        web.set { it.copy(auto = auto) }
        arrival.follow()
    }
    SwitchLine("Sur mes Wi-Fi", pc.auto) { on ->
        if (!on) change(false) else actions.shell.sheet {
            SheetBody("Allumer sur tes Wi-Fi", "Android demande jusqu’à trois accords. Explorer ne lit que le nom du Wi-Fi : aucune position n’est lue, gardée ni envoyée.") {
                Soft("1. Localisation, puis « Toujours autoriser » : Android y rattache le nom du Wi-Fi.\n2. Batterie sans restriction : sinon Android interdit l’allumage quand Explorer est fermé.\n3. Au redémarrage du téléphone, Explorer reprend seul.", Modifier.padding(vertical = 12.dp), TextAlign.Start)
                Flow {
                    PillButton("Continuer", main = true) {
                        actions.shell.closeSheet()
                        change(true)
                        actions.activity.ask(Need.entries)
                    }
                    PillButton("Annuler", onClick = actions.shell::closeSheet)
                }
            }
        }
    }
    Soft("L’accès s’allume en arrivant sur un Wi-Fi choisi et s’éteint en le quittant. Le code reste demandé.", align = TextAlign.Start)
    if (!pc.auto) return
    missing.forEach { need -> Line(R.drawable.g_circle_alert, need.title, need.why, trailing = { PillButton("Régler") { actions.activity.ask(if (need == Need.LOCATION) listOf(need, Need.ALWAYS) else listOf(need)) } }, onClick = null) }
    pc.wifis.forEach { name ->
        Line(R.drawable.g_wifi, name, trailing = {
            PillButton("Retirer") {
                web.set { it.copy(wifis = it.wifis - name) }
                arrival.look()
            }
        }, onClick = null)
    }
    if (pc.wifis.isEmpty()) Soft("Aucun Wi-Fi choisi pour le moment. Connecte-toi au tien, puis ajoute-le.", align = TextAlign.Start)
    Flow(Modifier.padding(vertical = 8.dp)) {
        PillButton("Ajouter le Wi-Fi actuel", glyph = R.drawable.g_plus) {
            missing = arrival.missing()
            val name = arrival.name()
            when {
                name != null && name in pc.wifis -> actions.shell.say("« $name » est déjà dans la liste")
                name != null -> {
                    web.set { it.copy(wifis = it.wifis + name) }
                    arrival.look()
                }
                Need.LOCATION in missing || Need.GPS in missing -> actions.shell.say("Android cache le nom du Wi-Fi : règle les points signalés")
                else -> actions.shell.say("Connecte-toi d’abord à ton Wi-Fi")
            }
        }
    }
    Text("Rester allumé", Modifier.padding(top = 6.dp, bottom = 8.dp), style = Type.body)
    Choices(Stay.entries.map { it to it.label }, pc.stay) { v -> web.set { it.copy(stay = v) } }
    Soft("Éteint à la main, il ne se rallume qu’à la prochaine connexion. Sur Oppo, autorise aussi le démarrage automatique d’Explorer dans les réglages du téléphone.", Modifier.padding(top = 10.dp), TextAlign.Start)
}

@Composable
private fun WordSheet(then: () -> Unit) {
    val actions = LocalActions.current
    var word by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun save() {
        if (word.length < 12) wrong = "Encore ${12 - word.length} caractère${if (word.length < 11) "s" else ""} au moins." else {
            actions.app.web.word(word)
            then()
            actions.shell.closeSheet()
        }
    }
    SheetBody("Mot de passe fixe", "12 caractères au moins. La page web le demandera avec le code. Les PC déjà connus devront s’identifier de nouveau.") {
        Column(Modifier.padding(top = 10.dp)) { Secret(word, { word = it; wrong = "" }, "Mot de passe", ::save, Modifier.focusRequester(focus)) }
        Text(wrong, Modifier.padding(vertical = 8.dp), style = Type.small)
        Flow {
            PillButton("Enregistrer", main = true, onClick = ::save)
            PillButton("Annuler", onClick = actions.shell::closeSheet)
        }
    }
}

@Composable
private fun MfaSheet() {
    val actions = LocalActions.current
    val web = actions.app.web
    val seed = remember { web.seed() }
    var alone by remember { mutableStateOf(false) }
    SheetBody("Appli MFA", "Sur ce téléphone, un appui suffit. Sur un autre, scanne le QR code. Ne montre cette clé à personne.") {
        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            Qr(Totp.link(seed), "QR code de la clé MFA")
            SelectionContainer { Text(Totp.letters(seed).chunked(4).joinToString(" "), style = Type.small, textAlign = TextAlign.Center) }
            // Said here: a message at the bottom of the screen would be behind this sheet.
            if (alone) Text("Aucune appli MFA trouvée sur ce téléphone. Installes-en une, ou scanne le QR code avec un autre.", style = Type.body, textAlign = TextAlign.Center)
        }
        Flow {
            PillButton("Ouvrir mon appli MFA", main = true) {
                try {
                    actions.activity.startActivity(Intent(Intent.ACTION_VIEW, Totp.link(seed).toUri()))
                } catch (_: ActivityNotFoundException) {
                    alone = true
                }
            }
            PillButton("Nouvelle clé") {
                actions.shell.sheet { ConfirmSheet("Changer de clé ?", "L’ancienne ne donnera plus de bons codes dans ton appli MFA, et tous les PC devront s’identifier de nouveau.", "Changer") { web.renewSeed() } }
            }
            PillButton("Fermer", onClick = actions.shell::closeSheet)
        }
    }
}
