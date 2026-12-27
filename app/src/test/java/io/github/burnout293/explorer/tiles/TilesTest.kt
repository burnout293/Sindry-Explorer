package io.github.burnout293.explorer.tiles

import io.github.burnout293.explorer.ui.Page
import io.github.burnout293.explorer.ui.Shell
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class TilesTest {
    private val android = "http://schemas.android.com/apk/res/android"
    private val manifest = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
    private val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/values/strings.xml")).getElementsByTagName("string").let { all -> (0 until all.length).associate { all.item(it).attributes.getNamedItem("name").nodeValue to all.item(it).textContent } }

    @Test fun a_ticket_works_once_and_cannot_be_guessed() {
        val tickets = Tickets()
        val ticket = tickets.make(Wish(Quick.PC, true))
        assertNull(tickets.take("ticket"))
        assertEquals(Quick.PC, tickets.take(ticket)?.quick)
        assertNull(tickets.take(ticket))
    }

    @Test fun old_tickets_are_dropped() {
        val tickets = Tickets()
        val first = tickets.make(Wish(Quick.PC, true))
        val rest = List(8) { tickets.make(Wish(Quick.SEND)) }
        assertNull(tickets.take(first))
        assertTrue(rest.all { tickets.take(it) != null })
    }

    @Test fun every_tile_is_declared_and_only_android_may_bind_it() {
        val services = manifest.getElementsByTagName("service").let { all -> (0 until all.length).map { all.item(it) as Element } }.associateBy { it.getAttributeNS(android, "name") }
        // Names of released tiles: changing one would take it away from the panel.
        assertEquals(listOf("PcTile", "SendTile"), Quick.entries.map { it.service.simpleName })
        assertEquals(Quick.entries.size, services.keys.count { it.startsWith(".tiles.") })
        for (quick in Quick.entries) {
            val service = services.getValue(".tiles.${quick.service.simpleName}")
            assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", service.getAttributeNS(android, "permission"))
            assertEquals("true", service.getAttributeNS(android, "exported"))
            assertEquals(quick.title, strings[service.getAttributeNS(android, "label").removePrefix("@string/")])
            assertTrue(quick.title, quick.title.length <= 11)
        }
    }

    @Test fun gifts_are_counted_first() {
        assertEquals(listOf("Allumé", "1 prêt", "3 prêts"), listOf(0, 1, 3).map(Subtitles::gifts))
    }

    @Test fun pages_do_not_pile_up() {
        val shell = Shell()
        repeat(3) { shell.turnTo(Page.Access); shell.turnTo(Page.Give) }
        assertEquals(3, shell.tab.steps.size)
        assertEquals(Page.Give, shell.page)
    }
}
