package io.github.burnout293.explorer.ui

import androidx.annotation.DrawableRes
import io.github.burnout293.explorer.BuildConfig
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Config
import io.github.burnout293.explorer.data.SharedLook
import io.github.burnout293.explorer.tiles.Quick
import io.github.burnout293.explorer.update.UpdateState
import java.text.Normalizer

/**
 * What a page of settings holds, for the search. [title] is the heading to scroll to, null for the top of the page.
 * [settings] and the titles are the words on screen; [words] are those of the explanations, or other names people use.
 */
class Section(val title: String?, val settings: List<String>, val words: List<String> = emptyList(), val page: Page? = null, val shown: (Now) -> Boolean = { true })

/** What the settings are now. [look]: the one of Sindry Core, when it is shared. */
class Now(val config: Config, val pcOn: Boolean = false, val updates: UpdateState = UpdateState(), val look: SharedLook? = null)

/** The lines of the settings, in their order. The common ones come last, the same in all the Sindry apps. */
enum class Rubric(val title: String, @param:DrawableRes val glyph: Int, val common: Boolean, val sections: List<Section>) {
    HOME(
        "Accueil", R.drawable.g_house, false,
        listOf(Section(null, listOf("Liste", "Grille", "Personnaliser l’accueil"), listOf("Ordre, outils visibles, icônes, raccourcis", "Barre du stockage"))),
    ),
    FOLDERS(
        "Dossiers et corbeille", R.drawable.g_folder, false,
        listOf(
            Section("Affichage des dossiers", listOf("Liste", "Grille", "Colonnes", "Fichiers cachés"), listOf("Tableau, vignettes, nom, date, taille, type")),
            Section("Corbeille", listOf("7 jours", "30 jours", "Jamais vidée"), listOf("Durée avant d’effacer, vider, supprimer")),
        ),
    ),
    PC(
        "Accès PC", R.drawable.g_monitor, false,
        listOf(
            Section(null, listOf("Ouvrir l’Accès PC"), listOf("Ordinateur, navigateur, adresse, code")),
            Section("Appareils", emptyList(), listOf("PC connectés, bloqués, débloquer, déconnecter"), Page.Access),
            Section("Fond de la page", listOf("Choisir une photo du téléphone"), listOf("Lagon, Braise, Dunes, fond d’écran, image"), Page.Access),
            Section("Allumage automatique", listOf("Sur mes Wi-Fi"), listOf("Réseau, localisation, batterie, redémarrage, rester allumé"), Page.Access),
            Section("Allumage automatique", listOf("Rester allumé"), page = Page.Access) { it.config.pc.auto },
            Section("Sécurité", listOf("Connexion chiffrée (HTTPS)", "Ajouter à mon appli MFA", "Mot de passe fixe", "Proposer « Se souvenir de ce PC »", "Lecture seule"), listOf("HTTP, chiffrement, Authenticator, code à 6 chiffres"), Page.Access),
            Section("Sécurité", listOf("Empreinte du certificat"), page = Page.Access) { it.config.pc.https },
            Section("Lecteur réseau de Windows", listOf("Dans « Ce PC »"), listOf("WebDAV, disque, Explorateur de fichiers"), Page.Access),
        ),
    ),
    SAFETY(
        "Sécurité et root", R.drawable.g_shield_check, false,
        listOf(
            Section("Sécurité", listOf("Verrouiller Explorer avec l’empreinte ou le code"), listOf("Verrou, protéger, mot de passe")),
            Section("Système", listOf("Accès root"), listOf("Racine, dossiers d’Android, téléphone rooté")),
            Section("Système", listOf("Écriture en root"), shown = { it.config.root }),
        ),
    ),
    LOOK(
        "Apparence", R.drawable.g_palette, true,
        listOf(
            Section(null, listOf("Verre flouté", "Encre", "Couleurs du fond"), listOf("Thème, style, couleur, fond d’écran, sombre")) { it.look == null },
            Section(null, emptyList(), listOf("Thème, style, couleur, fond d’écran, sombre, Sindry Core")) { it.look != null },
        ),
    ),
    TILES(
        "Tuiles rapides", R.drawable.g_layout_grid, true,
        listOf(Section(null, listOf("Accès PC", "Envoi QR"), listOf("Volet d’Android, bouton, raccourci")), Section("Ce qu’elles font", emptyList(), listOf("Appui, appui long"))),
    ),
    UPDATES(
        "Mises à jour", R.drawable.g_refresh_cw, true,
        listOf(
            Section(null, listOf("Automatique", "Prévenir", "Ne rien faire", "Vérifier maintenant"), listOf("Nouvelle version, GitHub, installer, télécharger, notification, données mobiles")) { !it.updates.relayed },
            Section(null, emptyList(), listOf("Nouvelle version, installer, Sindry Core")) { it.updates.relayed },
            Section("Nouveautés de cette version", emptyList(), listOf("Changements")),
        ),
    ),
    BACKUP(
        "Sauvegarde", R.drawable.g_upload, true,
        listOf(Section(null, listOf("Enregistrer une sauvegarde", "Remettre une sauvegarde"), listOf("Exporter, importer, restaurer, copie des réglages, autre téléphone"))),
    ),
    ABOUT(
        "À propos", R.drawable.g_info, true,
        listOf(Section(null, listOf("Page sur GitHub", "Composants et licences"), listOf("Version, vie privée, publicité, statistiques, code source"))),
    );

    /** Two of them are also opened from outside, by a tile or a notification. */
    val page: Page get() = when (this) {
        TILES -> Page.Tiles
        UPDATES -> Page.Updates
        else -> Page.Group(this)
    }

    /** The present state, in a few words. */
    fun state(now: Now): String = with(now) { when (this@Rubric) {
        HOME -> config.home.label
        FOLDERS -> "${config.view.label}, corbeille ${if (config.binDays > 0) "${config.binDays} jours" else "jamais vidée"}"
        PC -> (if (pcOn) "Allumé" else "Éteint") + if (config.pc.auto) ", s’allume seul sur tes Wi-Fi" else ""
        SAFETY -> (if (config.lock) "Verrouillé" else "Sans verrou") + if (!config.root) ", sans root" else if (config.rootWrite) ", root en écriture" else ", root en lecture"
        LOOK -> if (look != null) "Choisie dans Sindry Core" else config.style.label
        TILES -> Quick.entries.count { it.name in config.tiles }.let { n -> if (n == 0) "Aucune ajoutée" else if (n == 1) "1 ajoutée sur ${Quick.entries.size}" else "$n ajoutées sur ${Quick.entries.size}" }
        BACKUP -> "Accueil, raccourcis et préférences"
        UPDATES -> if (updates.relayed) "Par Sindry Core, version ${BuildConfig.VERSION_NAME}" else updates.found?.let { "La version ${it.version} est disponible" } ?: "${updates.mode.label}, version ${BuildConfig.VERSION_NAME}"
        ABOUT -> "Sindry Explorer ${BuildConfig.VERSION_NAME}"
    } }
}

/** A setting found by its words: [what] matched, in a [section] of a [rubric]. */
class Hit(val rubric: Rubric, val section: Section, val what: String, val rank: Int)

/** Without accents nor capitals; « Wi-Fi » is also « wifi ». */
fun plain(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.lowercase().replace('’', '\'')

private fun bare(text: String) = plain(text).replace(Regex("(?<=\\w)-(?=\\w)"), "")

/** The settings that answer to [asked]: names of pages first, then headings, settings, and explanations. */
fun seek(asked: String, now: Now): List<Hit> {
    val words = bare(asked).split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return emptyList()
    // The start of a word counts more than its middle.
    fun rank(text: String): Int? {
        val inside = bare(text)
        val at = words.map { word -> Regex("(?<![a-z0-9])" + Regex.escape(word)).containsMatchIn(inside) to (word in inside) }
        return if (at.any { !it.second }) null else if (at.all { it.first }) 0 else 1
    }
    val hits = Rubric.entries.flatMap { rubric ->
        val top = rubric.sections.first { it.shown(now) }
        listOfNotNull(rank(rubric.title)?.let { Hit(rubric, top, rubric.title, it) }) + rubric.sections.filter { it.shown(now) }.flatMap { section ->
            listOfNotNull(section.title?.let { title -> rank(title)?.let { Hit(rubric, section, title, 2 + it) } }) +
                section.settings.mapNotNull { name -> rank(name)?.let { Hit(rubric, section, name, 4 + it) } } +
                listOfNotNull(section.words.mapNotNull(::rank).minOrNull()?.let { Hit(rubric, section, section.title ?: rubric.title, 8 + it) })
        }
    }
    // A stable sort: at the same rank, the order of the pages.
    return hits.sortedBy { it.rank }.distinctBy { Triple(it.rubric, it.section.title, it.what) }
}
