package io.github.burnout293.explorer.view

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.system.Installer
import io.github.burnout293.explorer.ui.Flow
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.LocalLook
import io.github.burnout293.explorer.ui.PillButton
import io.github.burnout293.explorer.ui.SheetBody
import io.github.burnout293.explorer.ui.Type
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What an APK is, and whether it can replace the version in place, before Android asks for its own agreement. */
@Composable
fun InstallSheet(file: File) {
    val actions = LocalActions.current
    val shell = actions.shell
    val look = LocalLook.current
    val installer = remember { Installer(actions.app) }
    val about by produceState<Result<Installer.About?>?>(null) { value = withContext(Dispatchers.IO) { runCatching { installer.read(file) } } }
    // Read again when the user comes back from the settings.
    actions.app.jobs.version.collectAsState().value
    val state = about ?: return SheetBody(file.name, "Lecture du fichier") {}
    val app = state.getOrNull() ?: return SheetBody(file.name, "Ce fichier n’est pas une appli valable, ou il est abîmé.") {}
    val blocked = app.signer == Installer.Signer.OTHER || app.tooRecent || (app.installed != null && app.code < app.installedCode)
    SheetBody(if (app.installed == null) "Installer ${app.name} ?" else "Mettre à jour ${app.name} ?") {
        Row(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            app.icon?.let { icon -> Image(remember(icon) { icon.toBitmap(144, 144).asImageBitmap() }, null, Modifier.size(52.dp)) }
            Column {
                Text("Version ${app.version}, ${Texts.size(app.size)}", style = Type.body)
                Text(if (app.installed != null) "Installée en ${app.installed}" else app.id, style = Type.small, color = look.dim)
            }
        }
        Column(Modifier.fillMaxWidth().background(look.card, RoundedCornerShape(12.dp)).padding(14.dp), Arrangement.spacedBy(4.dp)) {
            Text("Signature", style = Type.strong)
            Text(
                when (app.signer) {
                    Installer.Signer.NEW -> "Première installation : Explorer ne peut pas dire si l’éditeur est le bon. N’installe que ce dont tu connais la source."
                    Installer.Signer.SAME -> "Même éditeur que la version installée. Tes réglages seront gardés."
                    Installer.Signer.OTHER -> "Un autre éditeur a signé la version installée. Android refusera : il faudrait d’abord la désinstaller, et perdre ses données."
                    Installer.Signer.UNKNOWN -> "La signature n’a pas pu être lue."
                },
                style = Type.small, color = look.dim,
            )
            val sharp = app.permissions.mapNotNull { SHARP[it.substringAfterLast('.')] }.distinct()
            if (sharp.isNotEmpty()) {
                Text("Accès sensibles demandés", Modifier.padding(top = 8.dp), style = Type.strong)
                Text(sharp.joinToString(", "), style = Type.small, color = look.dim)
            }
        }
        val note = when {
            app.tooRecent -> "Cette appli demande une version d’Android plus récente que la tienne."
            app.installed != null && app.code < app.installedCode -> "La version installée est plus récente : Android refuse de revenir en arrière."
            app.signer == Installer.Signer.OTHER -> null
            !installer.allowed() -> "La première fois, Android demande d’autoriser Explorer à installer des applis."
            else -> "Android demande ensuite ta confirmation."
        }
        if (note != null) Text(note, Modifier.padding(vertical = 10.dp), style = Type.small, color = look.dim)
        Flow(Modifier.padding(top = 8.dp)) {
            if (!blocked && installer.allowed()) PillButton("Installer", main = true) {
                shell.closeSheet()
                actions.quietly({ installer.install(file) { wrong -> shell.say(wrong ?: "${app.name} est installée") } }) {}
            }
            else if (!blocked) PillButton("Autoriser", main = true) { actions.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${actions.app.packageName}"))) }
            PillButton(if (blocked) "Fermer" else "Annuler", onClick = shell::closeSheet)
        }
    }
}

private val SHARP = mapOf(
    "READ_SMS" to "SMS", "RECEIVE_SMS" to "SMS", "SEND_SMS" to "SMS", "READ_CONTACTS" to "contacts", "WRITE_CONTACTS" to "contacts", "RECORD_AUDIO" to "micro", "CAMERA" to "appareil photo",
    "ACCESS_FINE_LOCATION" to "position", "ACCESS_BACKGROUND_LOCATION" to "position en permanence", "READ_CALL_LOG" to "journal d’appels", "CALL_PHONE" to "appels",
    "MANAGE_EXTERNAL_STORAGE" to "tous les fichiers", "SYSTEM_ALERT_WINDOW" to "affichage par-dessus les autres applis", "REQUEST_INSTALL_PACKAGES" to "installation d’autres applis", "BIND_DEVICE_ADMIN" to "administration du téléphone",
)
