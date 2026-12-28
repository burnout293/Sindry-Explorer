package io.github.burnout293.explorer.ui

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.github.burnout293.explorer.BuildConfig
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Backup
import io.github.burnout293.explorer.data.HomeStyle
import io.github.burnout293.explorer.data.LookStyle
import io.github.burnout293.explorer.data.ViewAs
import io.github.burnout293.explorer.files.RootDrive
import io.github.burnout293.explorer.link.Hub
import io.github.burnout293.explorer.system.Drives
import io.github.burnout293.explorer.update.UpdateMode

private const val SEEK = "Chercher un réglage"

@Composable
private fun now(): Now {
    val app = LocalActions.current.app
    val web by app.web.state.collectAsState()
    val updates by app.updates.state.collectAsState()
    val look by app.shared.collectAsState()
    return Now(LocalConfig.current, web.full, updates, look)
}

/** The list of the settings, each with its present state. */
@Composable
fun SettingsPage() {
    val shell = LocalActions.current.shell
    val now = now()
    SimplePage("Réglages") {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 8.dp).heightIn(min = 48.dp).clip(CircleShape).background(LocalLook.current.card).clickable(role = Role.Button) { shell.go(Page.Seek) }.padding(horizontal = 16.dp, vertical = 10.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Glyph(R.drawable.g_search, null, size = 20.dp)
            Text(SEEK, style = Type.body, color = LocalLook.current.dim)
        }
        Rubric.entries.groupBy { it.common }.forEach { (common, rubrics) ->
            if (common) Heading("L’appli")
            rubrics.forEachIndexed { i, rubric ->
                if (i > 0) Rule()
                SettingLine(rubric.glyph, rubric.title, rubric.state(now)) { shell.go(rubric.page) }
            }
        }
    }
}

@Composable
private fun SettingLine(@DrawableRes glyph: Int, title: String, detail: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 9.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Glyph(glyph, null)
    Column(Modifier.weight(1f)) {
        Text(title, style = Type.strong)
        Text(detail, style = Type.small, color = LocalLook.current.dim)
    }
    Glyph(R.drawable.g_chevron_right, null, size = 20.dp, tint = LocalLook.current.dim)
}

@Composable
fun SeekPage() {
    val shell = LocalActions.current.shell
    val now = now()
    var asked by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (asked.isEmpty()) focus.requestFocus() }
    val hits = seek(asked, now)
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(SEEK, { shell.back() })
        Column(Modifier.padding(horizontal = 18.dp)) {
            Field(asked, { asked = it }, "Un mot, par exemple « wifi »", Modifier.focusRequester(focus), R.drawable.g_search, KeyboardOptions(imeAction = ImeAction.Search), trailing = { if (asked.isNotEmpty()) GlyphButton(R.drawable.g_x, "Effacer") { asked = "" } })
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp).navigationBarsPadding()) {
            if (asked.isBlank()) Rubric.entries.forEachIndexed { i, rubric ->
                if (i > 0) Rule()
                SettingLine(rubric.glyph, rubric.title, "Toute la page") { shell.found(rubric.page, null) }
            } else if (hits.isEmpty()) Hint("Aucun réglage avec ce mot. Essaie par exemple « corbeille », « mot de passe » ou « tuile ».")
            hits.forEachIndexed { i, hit ->
                if (i > 0) Rule()
                val title = hit.section.title
                val where = if (hit.what == hit.rubric.title) "Toute la page" else hit.rubric.title + if (title == null || title == hit.what) "" else ", $title"
                SettingLine(hit.rubric.glyph, hit.what, where) { if (hit.what == hit.rubric.title) shell.found(hit.rubric.page, null) else shell.found(hit.section.page ?: hit.rubric.page, title) }
            }
        }
    }
}

@Composable
fun Hint(text: String) = Text(text, Modifier.padding(vertical = 8.dp), style = Type.small, color = LocalLook.current.dim)

/** One choice among a few, with what it does. */
@Composable
fun RadioLine(title: String, detail: String, on: Boolean, onClick: () -> Unit) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = onClick).padding(vertical = 11.dp), Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(22.dp).border(if (on) 7.dp else 1.5.dp, if (on) look.accent else look.dim, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(title, style = if (on) Type.strong else Type.body)
            Text(detail, style = Type.small, color = look.dim)
        }
    }
}

/** Short facts, one under the other. */
@Composable
fun Facts(facts: List<String>) = Column(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(9.dp)) {
    facts.forEach {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Glyph(R.drawable.g_check, null, size = 20.dp)
            Text(it, Modifier.weight(1f), style = Type.small)
        }
    }
}

@Composable
fun GroupPage(rubric: Rubric) = SimplePage(rubric.title, find = true) {
    when (rubric) {
        Rubric.HOME -> Home()
        Rubric.FOLDERS -> Folders()
        Rubric.PC -> Pc()
        Rubric.SAFETY -> Safety()
        Rubric.LOOK -> Looks()
        Rubric.BACKUP -> Copies()
        Rubric.ABOUT -> About()
        // They have their own page.
        Rubric.TILES, Rubric.UPDATES -> Unit
    }
}

@Composable
private fun Home() {
    val actions = LocalActions.current
    val config = LocalConfig.current
    val look = LocalLook.current
    val wallpaper by actions.app.wallpaper.accent.collectAsState()
    Previews(HomeStyle.entries.map { it to it.label }, config.home, 150f, { home(look, wallpaper, it, config.gauge) }) { v -> actions.app.store.edit { it.copy(home = v) } }
    Hint(
        when (config.home) {
            HomeStyle.LIST -> "Un outil par ligne, avec son état ou ce qu’il contient."
            HomeStyle.GRID -> "Trois par ligne quand le téléphone est droit, pour en voir plus d’un coup."
        },
    )
    Line(R.drawable.g_pencil, "Personnaliser l’accueil", "Ordre, outils visibles, icônes, raccourcis") { actions.shell.go(Page.HomeEdit) }
}

@Composable
private fun Folders() {
    val actions = LocalActions.current
    val store = actions.app.store
    val config = LocalConfig.current
    val look = LocalLook.current
    val wallpaper by actions.app.wallpaper.accent.collectAsState()
    Heading("Affichage des dossiers")
    Previews(ViewAs.entries.map { it to it.label }, config.view, 150f, { folder(look, wallpaper, it) }) { v -> store.edit { it.copy(view = v) } }
    Hint(
        when (config.view) {
            ViewAs.LIST -> "La date et la taille sous chaque nom."
            ViewAs.GRID -> "De grandes vignettes, pratiques pour les photos."
            ViewAs.COLUMNS -> "Un tableau avec le nom, la date et la taille. Touche un titre de colonne pour trier."
        } + " Vaut pour tous les dossiers.",
    )
    SwitchLine("Fichiers cachés", config.hidden) { v -> store.edit { it.copy(hidden = v) } }
    Heading("Corbeille")
    Hint("Ce qui attend depuis plus longtemps est effacé à l’ouverture d’Explorer.")
    Choices(Backup.BIN_DAYS.zip(listOf("7 jours", "30 jours", "Jamais vidée")), config.binDays) { v -> store.edit { it.copy(binDays = v) } }
}

@Composable
private fun Pc() {
    val actions = LocalActions.current
    val shell = actions.shell
    val pc = LocalConfig.current.pc
    Text("Tes fichiers dans le navigateur de l’ordinateur, sans câble. Ces lignes mènent aux réglages, dans la page de l’Accès PC.", Modifier.padding(bottom = 12.dp), style = Type.small, color = LocalLook.current.dim)
    PillButton("Ouvrir l’Accès PC", glyph = R.drawable.g_monitor) { shell.go(Page.Access) }
    Column(Modifier.padding(top = 10.dp)) {
        @Composable fun door(glyph: Int, section: String, detail: String) = Line(glyph, section, detail, trailing = { Glyph(R.drawable.g_chevron_right, null, size = 20.dp, tint = LocalLook.current.dim) }) { shell.go(Page.Access, section) }
        door(R.drawable.g_list, "Appareils", "Les PC connectés et ceux qui sont bloqués")
        door(R.drawable.g_image, "Fond de la page", "Ce que tu vois sur l’ordinateur")
        door(R.drawable.g_wifi, "Allumage automatique", if (pc.auto) "Activé sur les Wi-Fi que tu as choisis" else "Désactivé")
        door(R.drawable.g_lock, "Sécurité", if (pc.https) "Connexion chiffrée, mot de passe, lecture seule" else "Connexion non chiffrée, mot de passe, lecture seule")
        door(R.drawable.g_hard_drive, "Lecteur réseau de Windows", if (pc.dav) "Activé" else "Désactivé")
    }
}

@Composable
private fun Safety() {
    val actions = LocalActions.current
    val store = actions.app.store
    val config = LocalConfig.current
    Heading("Sécurité")
    SwitchLine("Verrouiller Explorer avec l’empreinte ou le code", config.lock) { v -> store.edit { it.copy(lock = v) } }
    Hint("Demandé quand Explorer démarre, et quand une tuile le rappelle. Pas à chaque retour d’une autre appli. Un téléphone sans verrou ne demande rien.")
    Heading("Système")
    SwitchLine("Accès root", config.root) { on ->
        if (!on) {
            store.edit { it.copy(root = false, rootWrite = false) }
            actions.app.drives.remove(Drives.ROOT)
        } else actions.quietly({ RootDrive().works() }) { ok -> if (ok) store.edit { it.copy(root = true) } else actions.shell.say("Ce téléphone ne donne pas d’accès root") }
    }
    Hint("Ouvre les dossiers d’Android, en lecture seule au départ. Il faut un téléphone déjà rooté.")
    if (config.root) SwitchLine("Écriture en root", config.rootWrite) { on ->
        fun set() {
            store.edit { it.copy(rootWrite = on) }
            actions.app.drives.remove(Drives.ROOT)
        }
        if (!on) set() else actions.shell.sheet {
            ConfirmSheet("Autoriser l’écriture en root ?", "Une erreur dans le système peut empêcher le téléphone de démarrer, et il n’y a pas de corbeille.", "Autoriser") { actions.shell.closeSheet(); set() }
        }
    }
}

@Composable
private fun Looks() {
    val actions = LocalActions.current
    val config = LocalConfig.current
    val wallpaper by actions.app.wallpaper.accent.collectAsState()
    val canBlur by actions.activity.canBlur.collectAsState()
    val shared by actions.app.shared.collectAsState()
    shared?.let {
        Text("Sindry Core choisit l’apparence de tes applis : ${it.style.label}.", Modifier.padding(vertical = 10.dp), style = Type.body)
        PillButton("Ouvrir Sindry Core", onClick = actions::openCore)
        return Hint("Ton choix pour Sindry Explorer, ${config.style.label}, est gardé. Il reviendra si tu arrêtes l’apparence commune.")
    }
    Previews(LookStyle.entries.map { it to it.label }, config.style, 200f, { home(Look.of(it, wallpaper, canBlur), wallpaper, config.home, config.gauge) }) { v -> actions.app.store.edit { it.copy(style = v) } }
    Hint(
        when (config.style) {
            LookStyle.GLASS -> if (canBlur) "Ton fond d’écran, flouté et assombri, derrière l’appli." else "Ton fond d’écran, assombri, derrière l’appli. Ce téléphone ne le floute pas en ce moment."
            LookStyle.INK -> "Un bleu nuit uni. Tes choix ressortent en jaune."
            LookStyle.WALLPAPER -> "Des teintes tirées de ton fond d’écran. Elles changent avec lui."
        },
    )
    Hint("La page de l’Accès PC, sur l’ordinateur, prend la même apparence.")
}

@Composable
private fun Copies() {
    val actions = LocalActions.current
    Text("Tes réglages dans un fichier, pour les retrouver ici ou sur un autre téléphone.", Modifier.padding(bottom = 12.dp), style = Type.body)
    Flow {
        PillButton("Enregistrer une sauvegarde", glyph = R.drawable.g_download, onClick = actions::backUp)
        PillButton("Remettre une sauvegarde", glyph = R.drawable.g_upload, onClick = actions::bringBack)
    }
    Heading("Dans le fichier")
    Facts(listOf("L’accueil : ordre, outils visibles, icônes et raccourcis.", "Les préférences : apparence, affichage des dossiers, corbeille.", "Pour l’Accès PC : le fond de la page et la durée d’allumage."))
    Heading("Pas dans le fichier")
    Hint("Tes serveurs, tes comptes cloud, tes mots de passe, tes Wi-Fi et ta photo de fond : à remettre à la main. Le verrou, le root et la sécurité de l’Accès PC restent comme ils sont sur le téléphone. Tes fichiers ne sont pas copiés non plus.")
}

@Composable
private fun ColumnScope.About() {
    val actions = LocalActions.current
    val updates by actions.app.updates.state.collectAsState()
    val core = remember { actions.activity.packageManager.getLaunchIntentForPackage(Hub.CORE) != null }
    Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        // The shape and the margin that a launcher gives to the icon.
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)), Alignment.Center) {
            listOf(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground).forEach { Image(painterResource(it), null, Modifier.fillMaxSize().scale(1.5f)) }
        }
        Column {
            Text("Sindry Explorer", style = Type.heading)
            Text("Version ${BuildConfig.VERSION_NAME}", style = Type.small, color = LocalLook.current.dim)
        }
    }
    Facts(
        listOfNotNull(
            "Aucun compte, aucune publicité, aucune statistique.",
            "Tes fichiers ne vont que là où tu les envoies : ton PC, un autre téléphone, ou les services que tu ajoutes.",
            if (updates.relayed) null else if (updates.mode == UpdateMode.OFF) "Explorer n’interroge GitHub que si tu touches « Vérifier maintenant »."
            else "Pour les nouvelles versions, Explorer interroge GitHub une fois par jour. « Ne rien faire », dans Mises à jour, l’arrête.",
            if (core) "Sindry Core peut lire et remettre tes réglages, sans tes comptes ni tes mots de passe." else null,
        ),
    )
    Column(Modifier.padding(top = 10.dp)) {
        Line(R.drawable.g_external_link, "Page sur GitHub", "Code, versions et nouveautés") { actions.launch(Intent(Intent.ACTION_VIEW, "https://github.com/burnout293/Sindry-Explorer".toUri())) }
        Line(R.drawable.g_info, "Composants et licences", "Ce qui fait marcher l’appli") { actions.shell.go(Page.Licences) }
    }
}
