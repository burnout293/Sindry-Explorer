package io.github.burnout293.explorer.cloud

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.Actions
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.trouble
import io.github.burnout293.explorer.jobs.Outcome
import io.github.burnout293.explorer.net.Brand
import io.github.burnout293.explorer.net.NasSheet
import io.github.burnout293.explorer.net.ServerLine
import io.github.burnout293.explorer.system.Safe
import io.github.burnout293.explorer.ui.ConfirmSheet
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
import io.github.burnout293.explorer.ui.Type
import java.io.IOException
import java.util.UUID

fun Cloud.drive(key: Pass, onPass: (String) -> Unit): Drive {
    val account = Account(service, key.id, key.secret, Safe.unlock(pass)) { onPass(Safe.lock(it)) }
    return when (service) {
        Service.GOOGLE -> GoogleDrive(driveId, name, account)
        Service.ONEDRIVE -> OneDrive(driveId, name, account)
        Service.DROPBOX -> Dropbox(driveId, name, account)
    }
}

/** Where the user registers their own Explorer, and how. */
private val Service.console
    get() = when (this) {
        Service.GOOGLE -> "https://console.cloud.google.com/apis/credentials"
        Service.ONEDRIVE -> "https://entra.microsoft.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade"
        Service.DROPBOX -> "https://www.dropbox.com/developers/apps"
    }

private val Service.steps
    get() = when (this) {
        Service.GOOGLE -> listOf(
            "Crée un projet, puis active « Google Drive API ».",
            "Écran de consentement : type Externe, puis publie l’application (« En production ») : sinon Google coupe l’accès au bout de 7 jours.",
            "Identifiants, Créer, ID client OAuth, type « Application de bureau ».",
            "Copie ici l’ID client et le code secret.",
        )
        Service.ONEDRIVE -> listOf(
            "Nouvelle inscription, comptes : « organisation et comptes Microsoft personnels ».",
            "URI de redirection : « Client public (mobile et bureau) », avec l’adresse ci-dessous.",
            "Copie ici l’ID d’application (client).",
        )
        Service.DROPBOX -> listOf(
            "Create app, « Scoped access », puis « Full Dropbox ».",
            "Permissions : coche account_info.read, files.metadata.read et write, files.content.read et write, puis Submit.",
            "Settings : ajoute l’adresse ci-dessous dans Redirect URIs.",
            "Copie ici l’App key.",
        )
    }

@Composable
fun CloudPage() {
    val shell = LocalActions.current.shell
    val actions = LocalActions.current
    val config = LocalConfig.current
    SimplePage("Cloud") {
        config.clouds.forEach { cloud ->
            Line(R.drawable.g_cloud, cloud.name, cloud.service.label, trailing = {
                GlyphButton(R.drawable.g_ellipsis_vertical, "Modifier ${cloud.name}") {
                    shell.sheet {
                        SheetBody(cloud.name) {
                            Line(R.drawable.g_refresh_cw, "Se reconnecter", "Si le service ne reconnaît plus Explorer") { shell.closeSheet(); actions.signIn(cloud.service, cloud) }
                            Line(R.drawable.g_log_out, "Déconnecter", "Les fichiers en ligne ne changent pas") {
                                shell.sheet {
                                    ConfirmSheet("Déconnecter ${cloud.name} ?", "Explorer oublie ce compte. Les fichiers en ligne ne changent pas.", "Déconnecter") {
                                        shell.closeSheet()
                                        actions.app.drives.remove(cloud.driveId)
                                        actions.app.store.edit { c -> c.copy(clouds = c.clouds.filter { it.id != cloud.id }, favourites = c.favourites.filter { it.drive != cloud.driveId }) }
                                    }
                                }
                            }
                        }
                    }
                }
            }) { shell.open(Place(cloud.driveId)) }
        }
        config.servers.filter { it.cloud }.forEach { ServerLine(it) }
        Heading("Ajouter un compte")
        Service.entries.forEach { service ->
            val key = remember(config.keys) { config.pass(service) }
            Line(R.drawable.g_plus, service.label, if (key == null) "À préparer une première fois" else "Prêt : la connexion se fait dans ton navigateur", trailing = {
                if (key != null) GlyphButton(R.drawable.g_pencil, "Identifiant ${service.label}") { shell.sheet { KeySheet(service) } }
            }) { if (key == null) shell.sheet { KeySheet(service) } else actions.signIn(service, null) }
        }
        Heading("Mon NAS ou un autre cloud")
        Brand.entries.forEach { brand -> Line(if (brand == Brand.NEXTCLOUD || brand == Brand.OTHER) R.drawable.g_cloud else R.drawable.g_hard_drive, brand.label, brand.note) { shell.sheet { NasSheet(brand) } } }
        Text("Pour Google Drive, OneDrive et Dropbox, ton mot de passe n’est jamais vu par Explorer. L’accès donné par le service est chiffré sur ce téléphone et n’en sort pas.", Modifier.padding(top = 14.dp), style = Type.small, color = LocalLook.current.dim)
    }
}

@Composable
private fun KeySheet(service: Service) {
    val actions = LocalActions.current
    val shell = actions.shell
    val old = LocalConfig.current.keys[service]
    var id by remember { mutableStateOf(old?.id.orEmpty()) }
    var secret by remember { mutableStateOf("") }
    SheetBody(service.label, "Chaque service demande que l’application soit inscrite chez lui. C’est gratuit et à faire une seule fois, plutôt sur un ordinateur.") {
        Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
            service.steps.forEachIndexed { i, step -> Text("${i + 1}. $step", style = Type.small) }
            Flow {
                PillButton("Ouvrir le site", glyph = R.drawable.g_external_link) { actions.launch(Intent(Intent.ACTION_VIEW, Uri.parse(service.console))) }
                if (service != Service.GOOGLE) PillButton("Copier l’adresse de retour", glyph = R.drawable.g_copy) {
                    actions.app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Explorer", back(service)))
                }
            }
            if (service != Service.GOOGLE) Text(back(service), style = Type.small, color = LocalLook.current.dim)
            Field(id, { id = it.trim() }, if (service == Service.DROPBOX) "App key" else "ID client")
            if (service == Service.GOOGLE) Secret(secret, { secret = it.trim() }, if (old?.secret.isNullOrEmpty()) "Code secret" else "Code secret (inchangé)")
        }
        Flow(Modifier.padding(top = 14.dp)) {
            PillButton("Enregistrer", main = true) {
                if (id.isNotEmpty() && (service != Service.GOOGLE || secret.isNotEmpty() || old?.secret?.isNotEmpty() == true)) {
                    val key = Key(id, if (secret.isEmpty()) old?.secret.orEmpty() else Safe.lock(secret))
                    actions.app.store.edit { it.copy(keys = it.keys + (service to key)) }
                    // Open accounts still use the old one.
                    actions.app.store.config.value.clouds.filter { it.service == service }.forEach { actions.app.drives.remove(it.driveId) }
                    shell.closeSheet()
                } else shell.say("Il manque un identifiant")
            }
            PillButton("Annuler", onClick = shell::closeSheet)
        }
    }
}

private fun back(service: Service) = if (service == Service.ONEDRIVE) "http://localhost" else SignIn.BACK

/** [old]: the account to connect again. */
fun Actions.signIn(service: Service, old: Cloud?) {
    val key = app.store.config.value.pass(service) ?: return
    val door = SignIn(service, key.id, key.secret)
    var pass: String? = null
    var why: String? = null
    val listener = try { Return() } catch (_: IOException) { return shell.say("Une connexion est déjà en cours") }
    // A job, so that Android does not put Explorer to sleep while the browser is in front.
    app.jobs.start("Connexion à ${service.label}", { outcome ->
        val got = pass
        when {
            outcome is Outcome.Cancelled -> Unit
            got == null -> shell.say(why ?: "Connexion impossible")
            else -> {
                val config = app.store.config.value
                val count = config.clouds.count { it.service == service }
                val cloud = old?.copy(pass = Safe.lock(got)) ?: Cloud(UUID.randomUUID().toString(), service, service.label + if (count == 0) "" else " ${count + 1}", Safe.lock(got))
                app.drives.remove(cloud.driveId)
                app.store.edit { c -> c.copy(clouds = if (old == null) c.clouds + cloud else c.clouds.map { if (it.id == cloud.id) cloud else it }) }
                shell.say("${cloud.name} est connecté")
            }
        }
    }) { job ->
        try {
            val code = listener.use { it.wait(door.state, job::cancelled) }
            if (code != null) pass = door.finish(code)
        } catch (e: IOException) {
            why = (e as? FilesException)?.message ?: e.trouble().text
        }
        Report(1, 0, emptyList())
    }
    launch(Intent(Intent.ACTION_VIEW, Uri.parse(door.page)))
}
