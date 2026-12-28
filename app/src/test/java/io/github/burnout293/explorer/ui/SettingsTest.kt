package io.github.burnout293.explorer.ui

import io.github.burnout293.explorer.BuildConfig
import io.github.burnout293.explorer.data.Config
import io.github.burnout293.explorer.data.LookStyle
import io.github.burnout293.explorer.data.PcConfig
import io.github.burnout293.explorer.data.SharedLook
import io.github.burnout293.explorer.data.ViewAs
import io.github.burnout293.explorer.update.Release
import io.github.burnout293.explorer.update.UpdateMode
import io.github.burnout293.explorer.update.UpdateState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    private val config = Config()
    private fun seek(asked: String, config: Config) = seek(asked, Now(config))
    private fun first(asked: String, config: Config = this.config) = seek(asked, config).firstOrNull()?.let { "${it.rubric} ${it.what}" }

    @Test fun words_are_found_without_accents_capitals_nor_hyphens() {
        for (asked in listOf("wifi", "Wi-Fi", "WIFI", " wi-fi ")) assertEquals(asked, "PC Sur mes Wi-Fi", first(asked))
        assertEquals("SAFETY Sécurité et root", first("securite"))
        assertEquals("LOOK Encre", first("encre"))
        assertEquals("UPDATES Mises à jour", first("donnees mob"))
        assertEquals("HOME Personnaliser l’accueil", first("personnaliser l'accueil"))
        assertTrue(seek("zzz", config).isEmpty())
        assertTrue(seek("  ", config).isEmpty())
        assertTrue("a sign is not a pattern", seek("(", config).size < 3)
    }

    @Test fun pages_come_before_headings_settings_and_explanations() {
        assertEquals("FOLDERS Dossiers et corbeille", first("corbeille"))
        val ranks = seek("s", config).map { it.rank }
        assertEquals(ranks.sorted(), ranks)
        assertEquals(Page.Access, seek("mot de passe fixe", config).first().section.page)
    }

    @Test fun a_setting_is_only_found_when_it_is_shown() {
        assertFalse(seek("rester allumé", config).any { it.what == "Rester allumé" })
        assertTrue(seek("rester allumé", config.copy(pc = PcConfig(auto = true))).any { it.what == "Rester allumé" })
        assertFalse(seek("écriture", config).any { it.what == "Écriture en root" })
        assertEquals("SAFETY Écriture en root", first("écriture", config.copy(root = true)))
    }

    /** The search must not lead to words that are no longer on screen. */
    @Test fun every_word_of_the_search_is_on_a_page() {
        val code = File("src/main/java").walk().filter { it.extension == "kt" && it.name != "SettingsMap.kt" }.joinToString("\n") { it.readText() }
        for (rubric in Rubric.entries) for (section in rubric.sections) {
            section.title?.let { assertTrue("$rubric, $it", "Heading(\"$it\")" in code) }
            for (name in section.settings) assertTrue("$rubric, $name", "\"$name\"" in code)
        }
    }

    @Test fun lines_tell_the_present_state() {
        val quiet = UpdateState(UpdateMode.TELL)
        fun state(rubric: Rubric, config: Config, on: Boolean = false, updates: UpdateState = quiet) = rubric.state(Now(config, on, updates))
        assertEquals("Liste, corbeille 30 jours", state(Rubric.FOLDERS, config))
        assertEquals("Colonnes, corbeille jamais vidée", state(Rubric.FOLDERS, config.copy(view = ViewAs.COLUMNS, binDays = 0)))
        assertEquals("Éteint", state(Rubric.PC, config))
        assertEquals("Allumé, s’allume seul sur tes Wi-Fi", state(Rubric.PC, config.copy(pc = PcConfig(auto = true)), true))
        assertEquals("Verrouillé, root en lecture", state(Rubric.SAFETY, config.copy(lock = true, root = true)))
        assertEquals(listOf("Aucune ajoutée", "1 ajoutée sur 2", "2 ajoutées sur 2"), listOf(emptySet(), setOf("PC"), setOf("PC", "SEND", "OLD")).map { state(Rubric.TILES, config.copy(tiles = it)) })
        assertEquals("La version 9.0.0 est disponible", state(Rubric.UPDATES, config, updates = quiet.copy(found = Release("9.0.0", "", "", 1, null))))
    }

    @Test fun with_core_the_lines_say_so_and_its_choices_are_not_found_here() {
        val now = Now(config, updates = UpdateState(relayed = true), look = SharedLook(LookStyle.INK, null))
        assertEquals("Choisie dans Sindry Core", Rubric.LOOK.state(now))
        assertEquals("Par Sindry Core, version ${BuildConfig.VERSION_NAME}", Rubric.UPDATES.state(now))
        assertTrue(seek("encre", now).isEmpty())
        assertTrue(seek("vérifier maintenant", now).isEmpty())
        assertEquals(listOf("Apparence"), seek("theme", now).map { it.what })
        assertFalse("nothing speaks of it without Core", seek("core", Now(config)).any())
    }

    @Test fun back_goes_from_a_found_setting_to_the_list() {
        val shell = Shell()
        shell.go(Page.Settings)
        shell.go(Page.Updates)
        shell.go(Page.Seek)
        shell.found(Page.Group(Rubric.FOLDERS), "Corbeille")
        assertEquals(listOf(Page.Home, Page.Settings, Page.Group(Rubric.FOLDERS)), shell.tab.steps.map { it.page })
        assertEquals("Corbeille", shell.tab.aim)
        shell.back()
        assertEquals(Page.Settings, shell.page)
        // Opened by a tile, without the list: back goes where the user was.
        shell.home()
        shell.turnTo(Page.Tiles)
        shell.go(Page.Seek)
        shell.found(Page.Tiles, null)
        assertEquals(listOf(Page.Home, Page.Tiles), shell.tab.steps.map { it.page })
    }

    @Test fun this_version_says_what_it_brings() {
        assertTrue(File("../nouveautes/${BuildConfig.VERSION_NAME}.md").readLines().any { it.startsWith("- ") })
    }
}
