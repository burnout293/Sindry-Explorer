package io.github.burnout293.explorer.net

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.Actions
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.trouble
import io.github.burnout293.explorer.jobs.Outcome
import io.github.burnout293.explorer.system.Safe
import io.github.burnout293.explorer.ui.Field
import io.github.burnout293.explorer.ui.Flow
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.LocalLook
import io.github.burnout293.explorer.ui.PillButton
import io.github.burnout293.explorer.ui.Secret
import io.github.burnout293.explorer.ui.SheetBody
import io.github.burnout293.explorer.ui.Type
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun Actions.keep(server: Server) {
    app.drives.remove(server.driveId)
    app.store.edit { c -> c.copy(servers = if (c.servers.any { it.id == server.id }) c.servers.map { if (it.id == server.id) server else it } else c.servers + server) }
}

/** Shown before a certificate that nobody vouches for is accepted. */
@Composable
fun TrustSheet(print: String, onYes: () -> Unit, onNo: () -> Unit) =
    SheetBody("Ce serveur est-il le tien ?", "Son certificat n’est garanti par personne. C’est courant pour un appareil de la maison. Explorer retiendra son empreinte et refusera tout autre certificat à sa place.") {
        Text(print.chunked(24).joinToString("\n"), Modifier.padding(vertical = 10.dp), style = Type.small.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
        Flow {
            PillButton("Faire confiance", main = true, onClick = onYes)
            PillButton("Annuler", onClick = onNo)
        }
    }

/** A NAS or a cloud of the user's own: an address and a password, Explorer finds the rest. */
@Composable
fun NasSheet(brand: Brand) {
    val actions = LocalActions.current
    val shell = actions.shell
    val scope = rememberCoroutineScope()
    var where by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var word by remember { mutableStateOf("") }
    var say by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf<String?>(null) }
    var print by remember { mutableStateOf("") }
    // The one way whose certificate was accepted.
    var only by remember { mutableStateOf<Way?>(null) }
    // Nextcloud signs in through the browser; ownCloud, and those who prefer it, by a password.
    var byPassword by remember { mutableStateOf(brand != Brand.NEXTCLOUD) }

    fun connect(address: Address, ways: List<Way>) {
        busy = true
        scope.launch {
            val id = UUID.randomUUID().toString()
            val secret = Safe.lock(word)
            val name = if (brand == Brand.OTHER) address.host else brand.label
            val result = withContext(Dispatchers.IO) {
                attempt(ways, word, { Server(id, it.protocol, name, address.host, it.port, user.trim(), secret, it.path, it.secure, print, cloud = true) }) { say = "Essai de ${it.protocol.label}, port ${it.port}" }
            }
            busy = false
            say = ""
            when (result) {
                is Tried.In -> { actions.keep(result.server); shell.closeSheet(); shell.open(Place(result.server.driveId)) }
                is Tried.Ask -> { only = result.way; asked = result.print }
                is Tried.No -> say = result.why
            }
        }
    }

    fun submit() {
        if (busy) return
        val address = Address.of(where) ?: run { say = "Écris l’adresse, par exemple nas.exemple.fr"; return }
        if (brand != Brand.NEXTCLOUD) return connect(address, only?.let(::listOf) ?: brand.ways(address))
        val base = NextLogin.base(address) ?: run { say = "Cette adresse n’est pas valable"; return }
        if (byPassword) return connect(address, listOf(NextLogin.server(base, "", "", "", "", "").run { Way(protocol, port, secure, path) }))
        busy = true
        say = "Recherche de ton cloud"
        scope.launch {
            val login = NextLogin(base, print)
            var page: String? = null
            val failure = withContext(Dispatchers.IO) { try { page = login.start(); null } catch (e: IOException) { e } }
            busy = false
            say = ""
            val unknown = failure?.let(Trust::reason) as? UnknownServer
            val door = page
            when {
                unknown != null -> asked = unknown.print
                failure != null -> say = "Ton cloud ne répond pas. Vérifie son adresse et ta connexion."
                door == null -> { byPassword = true; say = "Ce serveur ne propose pas l’identification par le navigateur. Écris ton identifiant et un mot de passe d’application, à créer dans ses réglages de sécurité." }
                else -> { shell.closeSheet(); actions.signIn(login, base, print, door) }
            }
        }
    }

    val unknown = asked
    if (unknown != null) return TrustSheet(unknown, { print = unknown; asked = null; submit() }) { asked = null; only = null }
    SheetBody(brand.label) {
        Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
            brand.steps.forEachIndexed { i, step -> Text("${i + 1}. $step", style = Type.small) }
            Field(where, { where = it; print = ""; only = null }, if (brand == Brand.OTHER) "Adresse, par exemple https://app.koofr.net/dav/Koofr" else "Adresse, par exemple nas.exemple.fr", options = KeyboardOptions(keyboardType = KeyboardType.Uri))
            if (byPassword) {
                Field(user, { user = it }, "Identifiant", options = KeyboardOptions(keyboardType = KeyboardType.Email))
                Secret(word, { word = it }, "Mot de passe", ::submit)
            }
        }
        Text(say, Modifier.padding(vertical = 10.dp), style = Type.small)
        val address = Address.of(where)
        if (address?.scheme == "http" || address?.scheme == "dav") Text("En http, ton mot de passe circule en clair : seulement chez toi, jamais par Internet.", Modifier.padding(bottom = 10.dp), style = Type.small)
        Flow {
            PillButton("Se connecter", main = true, onClick = ::submit)
            PillButton("Annuler", onClick = shell::closeSheet)
        }
        if (byPassword) Text("Le mot de passe est chiffré par le téléphone et n’en sort que vers ton serveur.", Modifier.padding(top = 12.dp), style = Type.small, color = LocalLook.current.dim)
    }
}

/** Waits for the user to agree in the browser. */
private fun Actions.signIn(login: NextLogin, base: okhttp3.HttpUrl, print: String, page: String) {
    var made: Server? = null
    var why: String? = null
    app.jobs.start("Connexion à ${base.host}", { outcome ->
        val server = made
        when {
            outcome is Outcome.Cancelled -> Unit
            server == null -> shell.say(why ?: "Connexion impossible")
            else -> { keep(server); shell.say("${server.name} est connecté", "Ouvrir") { shell.open(Place(server.driveId)) } }
        }
    }) { job ->
        val end = System.currentTimeMillis() + 15 * 60_000
        var got: NextLogin.Login? = null
        while (got == null && !job.cancelled && System.currentTimeMillis() < end) {
            Thread.sleep(1500)
            // The network may blink while the user is in the browser.
            got = try { login.ask() } catch (_: IOException) { null }
        }
        if (job.cancelled) throw java.util.concurrent.CancellationException()
        if (got == null) why = "La connexion a pris trop de temps" else {
            val server = NextLogin.server(base, UUID.randomUUID().toString(), "Nextcloud", got.user, Safe.lock(got.password), print)
            try {
                (server.drive(got.password) as DavDrive).use { it.list("") }
                made = server
            } catch (e: IOException) {
                why = (e as? FilesException)?.message ?: e.trouble().takeIf { it != Trouble.FAILED }?.text
            }
        }
        Report(1, 0, emptyList())
    }
    launch(Intent(Intent.ACTION_VIEW, Uri.parse(page)))
}
