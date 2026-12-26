package io.github.burnout293.explorer.net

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
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.trouble
import io.github.burnout293.explorer.system.Safe
import io.github.burnout293.explorer.ui.Choices
import io.github.burnout293.explorer.ui.ConfirmSheet
import io.github.burnout293.explorer.ui.Empty
import io.github.burnout293.explorer.ui.Field
import io.github.burnout293.explorer.ui.Flow
import io.github.burnout293.explorer.ui.GlyphButton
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
import java.io.IOException
import java.util.UUID
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Protocol.glyph
    get() = when (this) {
        Protocol.SMB -> R.drawable.g_monitor
        Protocol.SFTP -> R.drawable.g_terminal
        Protocol.FTP -> R.drawable.g_server
        Protocol.DAV -> R.drawable.g_network
    }

@Composable
fun NetPage() {
    val actions = LocalActions.current
    val shell = actions.shell
    val servers = LocalConfig.current.servers
    var found by remember { mutableStateOf<List<Around.Found>?>(null) }
    var looking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SimplePage("Réseau") {
        if (servers.isEmpty()) Empty(R.drawable.g_network, "Ajoute ton PC, ton NAS, ta box ou un serveur : ses fichiers s’ouvrent comme un dossier du téléphone.")
        servers.forEach { server ->
            Line(server.protocol.glyph, server.name, "${server.protocol.label}, ${server.host}", trailing = {
                GlyphButton(R.drawable.g_ellipsis_vertical, "Modifier ${server.name}") {
                    shell.sheet {
                        SheetBody(server.name) {
                            Line(R.drawable.g_pencil, "Modifier") { shell.sheet { ServerSheet(server) } }
                            Line(R.drawable.g_trash_2, "Oublier", "Les fichiers du serveur ne changent pas") {
                                shell.sheet { ConfirmSheet("Oublier ${server.name} ?", "Seule la connexion est retirée d’Explorer. Les fichiers du serveur ne changent pas.", "Oublier") { shell.closeSheet(); actions.forget(server) } }
                            }
                        }
                    }
                }
            }) { shell.open(Place(server.driveId)) }
        }
        Flow(Modifier.padding(top = 14.dp)) {
            PillButton("Ajouter une connexion", main = true, glyph = R.drawable.g_plus) { shell.sheet { ServerSheet(null) } }
            PillButton(if (looking) "Recherche en cours" else "Chercher autour", glyph = R.drawable.g_wifi) {
                if (!looking) scope.launch {
                    looking = true
                    found = withContext(Dispatchers.IO) { Around.look() }
                    looking = false
                }
            }
        }
        found?.let { list ->
            Heading("Sur ce réseau")
            if (list.isEmpty()) Text("Rien trouvé. Vérifie que le téléphone est sur le même Wi-Fi, et que le partage est activé sur l’autre appareil.", style = Type.small, color = LocalLook.current.dim)
            list.forEach { f ->
                f.protocols.forEach { p -> Line(p.glyph, f.name, "${p.label}, ${f.host}") { shell.sheet { ServerSheet(Server("", p, if (f.name == f.host) "" else f.name, f.host, p.port)) } } }
            }
        }
    }
}

fun Actions.forget(server: Server) {
    app.drives.remove(server.driveId)
    app.store.edit { c -> c.copy(servers = c.servers.filter { it.id != server.id }, favourites = c.favourites.filter { it.drive != server.driveId }) }
}

/** [old] has an empty id when it comes from a search. */
@Composable
fun ServerSheet(old: Server?) {
    val actions = LocalActions.current
    val shell = actions.shell
    val scope = rememberCoroutineScope()
    val known = old != null && old.id.isNotEmpty()
    var protocol by remember { mutableStateOf(old?.protocol ?: Protocol.SMB) }
    var host by remember { mutableStateOf(old?.host.orEmpty()) }
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var user by remember { mutableStateOf(old?.user.orEmpty()) }
    var word by remember { mutableStateOf("") }
    var path by remember { mutableStateOf(old?.path.orEmpty()) }
    var port by remember { mutableStateOf(old?.port?.takeIf { it != old.protocol.port }?.toString().orEmpty()) }
    var secure by remember { mutableStateOf(old?.secure ?: (protocol == Protocol.DAV)) }
    var print by remember { mutableStateOf(old?.print.orEmpty()) }
    var wrong by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun connect() {
        var where = host.trim()
        // An address pasted whole: https://nas.example/dav
        val link = Regex("^(\\w+)://([^/:]+)(?::(\\d+))?(/.*)?$").find(where)
        if (link != null) {
            val (scheme, h, p, rest) = link.destructured
            where = h
            if (p.isNotEmpty()) port = p
            if (rest.length > 1) path = rest
            when (scheme.lowercase()) {
                "smb" -> protocol = Protocol.SMB
                "sftp", "ssh" -> protocol = Protocol.SFTP
                "ftp" -> { protocol = Protocol.FTP; secure = false }
                "ftps" -> { protocol = Protocol.FTP; secure = true }
                "http", "dav" -> { protocol = Protocol.DAV; secure = false }
                "https", "davs" -> { protocol = Protocol.DAV; secure = true }
            }
            host = where
        }
        if (where.isEmpty()) { wrong = "Écris l’adresse de l’appareil"; return }
        val usual = if (protocol == Protocol.DAV && !secure) 80 else protocol.port
        val number = if (port.isBlank()) usual else port.toIntOrNull()?.takeIf { it in 1..65535 } ?: run { wrong = "Ce port n’existe pas"; return }
        if (protocol == Protocol.SFTP && user.isBlank()) { wrong = "Écris le nom d’utilisateur"; return }
        val secret = word.ifEmpty { if (known) Safe.unlock(old.secret) else "" }
        busy = true
        wrong = ""
        scope.launch {
            // A path of an SMB share is written "share/folder".
            val clean = if (protocol == Protocol.SFTP || protocol == Protocol.FTP) path.trim() else Paths.parts(path.trim().replace('\\', '/')).joinToString("/")
            var server = Server(if (known) old.id else UUID.randomUUID().toString(), protocol, name.trim().ifEmpty { where }, where, number, user.trim(), Safe.lock(secret), clean, secure, print)
            val failure = withContext(Dispatchers.IO) {
                try {
                    val drive = server.drive(secret) { server = server.copy(print = it) }
                    try { drive.list("") } finally { (drive as java.io.Closeable).runCatching { close() } }
                    null
                } catch (e: IOException) {
                    e
                }
            }
            val plain = failure is SSLException && server.protocol == Protocol.DAV && Trust.reason(failure) == null && withContext(Dispatchers.IO) { speaksPlainHttp(where, number) }
            busy = false
            val unknown = failure?.let(Trust::reason) as? UnknownServer
            when {
                failure == null -> {
                    actions.app.drives.remove(server.driveId)
                    actions.app.store.edit { c -> c.copy(servers = if (known) c.servers.map { if (it.id == server.id) server else it } else c.servers + server) }
                    shell.closeSheet()
                    shell.open(Place(server.driveId))
                }
                unknown != null -> asked = unknown.print
                plain -> wrong = "Cet appareil ne répond pas en https. Décoche « Connexion chiffrée (https) » pour t’y connecter en http, sans chiffrement."
                failure is FilesException && failure.message != failure.trouble.text -> wrong = failure.message!!
                failure.trouble() == Trouble.OFFLINE -> wrong = "Appareil injoignable. Vérifie l’adresse, le port, et qu’il est allumé sur le même réseau."
                failure.trouble() == Trouble.LOGIN -> wrong = "Nom d’utilisateur ou mot de passe refusé"
                failure.trouble() == Trouble.MISSING -> wrong = "Connecté, mais ce dossier n’existe pas"
                else -> wrong = failure.trouble().text
            }
        }
    }

    val unknown = asked
    if (unknown != null) return SheetBody("Ce serveur est-il le tien ?", "Son certificat n’est garanti par personne. C’est courant pour un appareil de la maison. Explorer retiendra son empreinte et refusera tout autre certificat à sa place.") {
        Text(unknown.chunked(24).joinToString("\n"), Modifier.padding(vertical = 10.dp), style = Type.small.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
        Flow {
            PillButton("Faire confiance", main = true) { print = unknown; asked = null; connect() }
            PillButton("Annuler") { asked = null }
        }
    }
    SheetBody(if (known) "Modifier la connexion" else "Nouvelle connexion") {
        Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
            Choices(Protocol.entries.map { it to it.label }, protocol) { protocol = it; secure = it == Protocol.DAV; wrong = ""; print = "" }
            Field(host, { host = it; print = "" }, "Adresse ou nom de l’appareil", options = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Field(user, { user = it }, if (protocol == Protocol.SFTP) "Utilisateur" else "Utilisateur (vide : invité)", options = KeyboardOptions(keyboardType = KeyboardType.Email))
            Secret(word, { word = it }, if (known && old.secret.isNotEmpty()) "Mot de passe (inchangé)" else "Mot de passe", ::connect)
            Field(path, { path = it }, if (protocol == Protocol.SMB) "Partage (facultatif)" else "Dossier de départ (facultatif)", options = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Field(name, { name = it }, "Nom affiché (facultatif)")
            Field(port, { port = it }, "Port (${if (protocol == Protocol.DAV && !secure) 80 else protocol.port})", options = KeyboardOptions(keyboardType = KeyboardType.Number))
            if (protocol == Protocol.FTP || protocol == Protocol.DAV) SwitchLine(if (protocol == Protocol.FTP) "Connexion chiffrée (FTPS)" else "Connexion chiffrée (https)", secure) { secure = it }
        }
        Text(if (busy) "Connexion en cours" else wrong, Modifier.padding(vertical = 10.dp), style = Type.small)
        Text("Le mot de passe est chiffré par le téléphone." + if (protocol == Protocol.FTP && !secure || protocol == Protocol.DAV && !secure) " Sur le réseau, il circule en clair : garde cette connexion pour la maison." else "", Modifier.padding(bottom = 12.dp), style = Type.small, color = LocalLook.current.dim)
        Flow {
            PillButton("Se connecter", main = true) { if (!busy) connect() }
            PillButton("Annuler", onClick = shell::closeSheet)
        }
    }
}
