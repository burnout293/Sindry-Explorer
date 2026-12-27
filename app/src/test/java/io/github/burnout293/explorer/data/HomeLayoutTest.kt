package io.github.burnout293.explorer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {
    private val games = Place("phone", "Jeux")
    private val nas = Place("net:1", "films")

    private fun Config.keys() = slots().map { it.key }

    @Test fun shortcuts_come_after_the_photos_and_root_only_with_root() {
        val config = Config(favourites = listOf(games, nas))
        assertEquals(listOf("STORAGE", "DOWNLOADS", "DOCUMENTS", "PHOTOS", "phone:/Jeux", "net:1:/films", "PC"), config.keys().take(7))
        assertFalse("ROOT" in config.keys())
        assertTrue("ROOT" in config.copy(root = true).keys())
    }

    @Test fun the_order_is_kept_and_what_is_new_comes_last() {
        val config = Config(favourites = listOf(games)).moved("PC", 0).moved("phone:/Jeux", 1)
        assertEquals(listOf("PC", "phone:/Jeux", "STORAGE", "DOWNLOADS"), config.keys().take(4))
        val more = config.withFolder(nas)
        assertEquals("net:1:/films", more.keys().last())
        assertEquals(config.keys(), more.keys().dropLast(1))
        assertEquals("PC", config.moved("PC", 99).keys().last())
        assertEquals(config, config.moved("inconnu", 0))
        // Nothing twice, even from a damaged list.
        assertEquals(1, config.copy(order = listOf("PC", "PC", "perdu")).keys().count { it == "PC" })
    }

    @Test fun removing_a_shortcut_forgets_only_the_shortcut() {
        val config = Config(favourites = listOf(games, nas)).moved("phone:/Jeux", 0).toggled("phone:/Jeux").dressed("phone:/Jeux", Badge("gamepad")).dressed("PC", Badge("rocket", 5))
        assertEquals(setOf("phone:/Jeux"), config.away)
        val left = config.withoutFolder(games)
        assertEquals(listOf(nas), left.favourites)
        assertEquals(emptySet<String>(), left.away)
        assertEquals(mapOf("PC" to Badge("rocket", 5)), left.badges)
        assertFalse("phone:/Jeux" in left.order)
        assertEquals(emptySet<String>(), config.toggled("phone:/Jeux").away)
        assertEquals(emptyMap<String, Badge>(), left.dressed("PC", Badge()).badges)
        assertEquals(left, left.withFolder(nas))
    }

    @Test fun older_settings_become_the_grid() {
        assertEquals(HomeStyle.GRID, ConfigJson.decodeFromString<Config>("""{"home":"TILES"}""").home)
        assertEquals(HomeStyle.LIST, ConfigJson.decodeFromString<Config>("""{"home":"LIST","favourites":[{"drive":"phone","path":"Jeux"}]}""").home)
        val config = Config(home = HomeStyle.GRID, favourites = listOf(games), oldMonths = 24, gauge = false).moved("PC", 0).toggled("CLOUD").dressed("PC", Badge("rocket", -5))
        assertEquals(config, ConfigJson.decodeFromString<Config>(ConfigJson.encodeToString(Config.serializer(), config)))
    }
}
