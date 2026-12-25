package io.github.burnout293.explorer.web

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.net.Around
import io.github.burnout293.explorer.system.Storage
import io.github.burnout293.explorer.ui.Glyph
import io.github.burnout293.explorer.ui.Heading
import io.github.burnout293.explorer.ui.Line
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.LocalLook
import io.github.burnout293.explorer.ui.SimplePage
import io.github.burnout293.explorer.ui.SwitchLine
import io.github.burnout293.explorer.ui.Type
import io.github.burnout293.explorer.ui.glyph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The addresses of the phone, read again while the page is open: the Wi-Fi may come and go. */
@Composable
private fun addresses(): List<String>? = produceState<List<String>?>(null) {
    while (true) {
        value = withContext(Dispatchers.IO) { Around.own().mapNotNull { it.hostAddress } }
        delay(3000)
    }
}.value

@Composable
private fun Qr(text: String, label: String) {
    val code = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0)) }
    Box(Modifier.size(196.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).padding(14.dp).semantics { contentDescription = label }) {
        Canvas(Modifier.fillMaxSize()) {
            // Whole pixels: a camera reads crisp squares better.
            val side = kotlin.math.floor(size.width / code.width)
            val start = kotlin.math.floor((size.width - side * code.width) / 2)
            for (y in 0 until code.height) for (x in 0 until code.width) if (code[x, y]) drawRect(Color(0xFF0B0E16), Offset(start + x * side, start + y * side), Size(side, side))
        }
    }
}

@Composable
private fun Power(on: Boolean, label: String, onClick: () -> Unit) {
    val look = LocalLook.current
    Box(
        Modifier.padding(top = 18.dp, bottom = 12.dp).size(92.dp).clip(CircleShape).background(if (on) look.accent else look.card).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Glyph(R.drawable.g_power, label, size = 38.dp, tint = if (on) look.onAccent else Color.White) }
}

@Composable
private fun Address(all: List<String>, port: Int, tail: String, content: @Composable () -> Unit) {
    val look = LocalLook.current
    Column(
        Modifier.fillMaxWidth().padding(vertical = 10.dp).clip(RoundedCornerShape(12.dp)).background(look.card).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SelectionContainer { Text("http://${all[0]}:$port", style = Type.strong) }
        Qr("http://${all[0]}:$port/$tail", "QR code de l’adresse")
        content()
        if (all.size > 1) Text("Ou ${all.drop(1).joinToString(" ou ") { "http://$it:$port" }}", style = Type.small, color = look.dim, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Soft(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Center) = Text(text, modifier.fillMaxWidth(), style = Type.small, color = LocalLook.current.dim, textAlign = align)

private const val NO_WIFI = "Pas de réseau local. Connecte-toi au Wi-Fi, ou partage la connexion du téléphone et relie l’autre appareil à ce Wi-Fi."

@Composable
fun AccessPage() {
    val actions = LocalActions.current
    val web = actions.app.web
    val state by web.state.collectAsState()
    val all = addresses()
    SimplePage("Accès PC") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Power(state.full, if (state.full) "Éteindre" else "Allumer") {
                if (state.full) web.closePc() else {
                    actions.activity.askNotifications()
                    actions.quietly({ web.openPc() }) {}
                }
            }
            if (!state.full) Soft(state.note ?: "Allume, puis retrouve tes fichiers dans le navigateur du PC. Rien à installer sur l’ordinateur.")
            else if (all?.isEmpty() == true) Soft(NO_WIFI)
            else if (all != null) {
                Soft("Allumé. Ouvre cette adresse dans le navigateur du PC, sur le même Wi-Fi.")
                Address(all, state.port, "#${state.code}") {
                    Text("Code pour cette fois", style = Type.small, color = LocalLook.current.dim)
                    Text(state.code, style = Type.result)
                }
            }
        }
        SwitchLine("Lecture seule", state.readOnly, web::readOnly)
        Soft("Le PC peut regarder et télécharger, sans rien modifier.", align = TextAlign.Start)
        SwitchLine("Lecteur réseau WebDAV", state.dav, web::dav)
        Soft(
            if (state.dav && state.full && !all.isNullOrEmpty()) "Dans l’explorateur de Windows, « Connecter un lecteur réseau » : \\\\${all[0]}@${state.port}\\dav. Nom libre, et le code comme mot de passe."
            else "Pour l’ajouter à « Ce PC » dans Windows, comme un disque.",
            align = TextAlign.Start,
        )
        Soft("L’accès s’éteint seul après 15 min sans activité. La connexion n’est pas chiffrée : garde-la pour ton Wi-Fi, pas pour un réseau public.", Modifier.padding(top = 18.dp), TextAlign.Start)
    }
}

@Composable
fun GivePage() {
    val actions = LocalActions.current
    val web = actions.app.web
    val state by web.state.collectAsState()
    val all = addresses()
    val gifts = state.gifts
    SimplePage("Vers un téléphone") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Power(gifts != null, if (gifts != null) "Éteindre" else "Allumer") {
                if (gifts != null) web.closeGifts() else {
                    actions.activity.askNotifications()
                    actions.quietly({ web.offer(emptyList()) }) {}
                }
            }
            if (gifts == null) Soft(state.note ?: "L’autre téléphone scanne un code, et une page s’ouvre pour recevoir ou envoyer. Même sur iPhone.")
            else if (all?.isEmpty() == true) Soft(NO_WIFI)
            else if (all != null) {
                Soft("L’autre téléphone scanne ce code, sur le même Wi-Fi que celui-ci.")
                Address(all, state.port, "gift#${state.token}") {}
            }
        }
        if (gifts != null) {
            Heading("À envoyer")
            if (gifts.isEmpty()) Soft("Rien pour le moment : l’autre téléphone peut seulement t’envoyer des fichiers. Ils arrivent dans ${Site.RECEIVED}.", align = TextAlign.Start)
            gifts.forEach { Line(Kind.of(it.entry).glyph, it.entry.name, if (it.entry.dir) "Dossier, envoyé en zip" else Texts.size(it.entry.size), onClick = null) }
        }
        Line(R.drawable.g_plus, "Choisir des fichiers", "Sélectionne-les, puis Plus et Vers un téléphone") { actions.shell.open(Place(Storage.PHONE)) }
        Soft("La page s’éteint seule après 15 min sans activité. Elle ne montre que les fichiers choisis ici.", Modifier.padding(top = 18.dp), TextAlign.Start)
    }
}
