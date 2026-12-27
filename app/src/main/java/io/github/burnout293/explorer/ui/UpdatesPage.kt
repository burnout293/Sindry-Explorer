package io.github.burnout293.explorer.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import io.github.burnout293.explorer.BuildConfig
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.update.UpdateMode
import io.github.burnout293.explorer.update.UpdateStep

/** What to do of a new version, and the one that waits. */
@Composable
fun UpdatesPage() {
    val actions = LocalActions.current
    val updates = actions.app.updates
    val now by updates.state.collectAsState()
    // Grows each time the app comes back in front.
    val version by actions.app.jobs.version.collectAsState()
    val copies by actions.app.jobs.running.collectAsState()
    val canNotify = remember(version) { NotificationManagerCompat.from(actions.app).areNotificationsEnabled() }
    val canInstall = remember(version) { updates.allowed }
    // Touched "Install" before Android allowed it: goes on by itself afterwards.
    var wanted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(canInstall, wanted) {
        if (canInstall && wanted) {
            wanted = false
            updates.installNow()
        }
    }
    @Composable fun hint(text: String) = Text(text, Modifier.padding(vertical = 8.dp), style = Type.small, color = LocalLook.current.dim)

    SimplePage("Mises à jour") {
        Choices(UpdateMode.entries.map { it to it.label }, now.mode) { mode ->
            updates.choose(mode)
            if (mode != UpdateMode.OFF && !canNotify) actions.activity.askNotifications()
        }
        hint(
            when (now.mode) {
                UpdateMode.AUTO -> if (Build.VERSION.SDK_INT >= 31) "Une fois par jour, Explorer cherche une nouvelle version et l’installe quand l’appli est fermée, sans copie en cours ni PC connecté."
                else "Une fois par jour, Explorer cherche une nouvelle version et la télécharge. Ton Android te demandera ensuite de confirmer l’installation."
                UpdateMode.TELL -> "Une fois par jour, Explorer cherche une nouvelle version et te prévient. Rien n’est téléchargé sans toi."
                UpdateMode.OFF -> "Explorer ne cherche rien, sauf si tu touches « Vérifier maintenant »."
            },
        )
        if (now.mode == UpdateMode.AUTO) SwitchLine("Utiliser les données mobiles", now.mobile, updates::useMobile)
        if (now.mode == UpdateMode.TELL && !canNotify) {
            Text("Android bloque les notifications : la nouvelle version sera seulement annoncée ici.", Modifier.padding(vertical = 6.dp), style = Type.body)
            PillButton("Autoriser les notifications") { actions.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, actions.app.packageName)) }
        }
        if (!canInstall && (wanted || now.mode == UpdateMode.AUTO)) {
            Text("Android veut d’abord ton accord pour qu’Explorer installe ses mises à jour. Active « Autoriser cette source », puis reviens ici.", Modifier.padding(vertical = 8.dp), style = Type.body)
            PillButton("Donner mon accord", glyph = R.drawable.g_settings) { actions.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${actions.app.packageName}".toUri())) }
        }
        Heading("Version ${BuildConfig.VERSION_NAME}")
        val found = now.found
        if (found != null) {
            Text("La version ${found.version} est disponible.", Modifier.padding(bottom = 6.dp), style = Type.body)
            if (found.notes.isNotEmpty()) hint(found.notes)
        }
        val doing = when (now.step) {
            UpdateStep.NONE -> now.message
            UpdateStep.CHECKING -> "Recherche en cours"
            UpdateStep.LOADING -> "Téléchargement, ${now.percent} %"
            UpdateStep.INSTALLING -> "Installation en cours. L’appli va se fermer."
        }
        if (doing != null) Text(doing, Modifier.padding(bottom = 10.dp), style = Type.body)
        if (now.step == UpdateStep.NONE) Flow(Modifier.padding(top = 6.dp)) {
            if (found != null) PillButton("Installer (${Texts.size(found.size)})", main = true, glyph = R.drawable.g_download) {
                if (copies.isNotEmpty()) actions.shell.say("Attends la fin de la copie : l’installation ferme Explorer") else if (canInstall) updates.installNow() else wanted = true
            }
            PillButton("Vérifier maintenant", glyph = R.drawable.g_refresh_cw, onClick = updates::checkNow)
        }
        hint("Les nouvelles versions viennent de la page de Sindry Explorer sur GitHub. Elles doivent être signées par le même auteur que celle-ci.")
    }
}
