package io.github.burnout293.explorer.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    val news by produceState(emptyList<String>()) { value = withContext(Dispatchers.IO) { actions.app.news() } }

    SimplePage("Mises à jour", find = true) {
        if (now.relayed) {
            Text("Sindry Core s’occupe des mises à jour.", Modifier.padding(vertical = 10.dp), style = Type.body)
            PillButton("Ouvrir Sindry Core", onClick = actions::openCore)
            Hint("Ton choix pour Sindry Explorer, « ${now.mode.label} », est gardé. Il reprendra si Sindry Core n’est plus là.")
            return@SimplePage News(news)
        }
        Column(Modifier.selectableGroup()) {
            UpdateMode.entries.forEach { mode ->
                RadioLine(mode.label, what(mode), mode == now.mode) {
                    updates.choose(mode)
                    if (mode != UpdateMode.OFF && !canNotify) actions.activity.askNotifications()
                }
            }
        }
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
            if (found.notes.isNotEmpty()) Hint(found.notes)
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
        Hint("Les nouvelles versions viennent de la page de Sindry Explorer sur GitHub. Elles doivent être signées par le même auteur que celle-ci.")
        News(news)
    }
}

@Composable
private fun News(news: List<String>) {
    if (news.isEmpty()) return
    Heading("Nouveautés de cette version")
    Facts(news)
}

private fun what(mode: UpdateMode) = when (mode) {
    UpdateMode.AUTO -> if (Build.VERSION.SDK_INT >= 31) "Une fois par jour, cherche une nouvelle version et l’installe quand l’appli est fermée, sans copie en cours ni PC connecté."
    else "Une fois par jour, cherche une nouvelle version et la télécharge. Ton Android te demandera ensuite de confirmer l’installation."
    UpdateMode.TELL -> "Une fois par jour, cherche une nouvelle version et te prévient. Rien n’est téléchargé sans toi."
    UpdateMode.OFF -> "Ne cherche que si tu touches « Vérifier maintenant »."
}

/** What this version brought: the lines of nouveautes/<version>.md, the same that GitHub shows. */
private fun Context.news(): List<String> = try {
    assets.open("${BuildConfig.VERSION_NAME}.md").bufferedReader().use { it.readLines() }.filter { it.startsWith("- ") }.map { it.drop(2) }
} catch (_: IOException) {
    emptyList()
}
