package io.github.burnout293.explorer.tiles

import io.github.burnout293.explorer.data.Config
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.SortBy
import io.github.burnout293.explorer.ui.Page
import io.github.burnout293.explorer.ui.Shell
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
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
        val rest = List(8) { tickets.make(Wish(Quick.FIND)) }
        assertNull(tickets.take(first))
        assertTrue(rest.all { tickets.take(it) != null })
    }

    @Test fun every_tile_is_declared_and_only_android_may_bind_it() {
        val services = manifest.getElementsByTagName("service").let { all -> (0 until all.length).map { all.item(it) as Element } }.associateBy { it.getAttributeNS(android, "name") }
        // Names of released tiles: changing one would take it away from the panel.
        assertEquals(listOf("PcTile", "SendTile", "FindTile", "DownloadsTile", "CleanTile"), Quick.entries.map { it.service.simpleName })
        for (quick in Quick.entries) {
            val service = services.getValue(".tiles.${quick.service.simpleName}")
            assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", service.getAttributeNS(android, "permission"))
            assertEquals("true", service.getAttributeNS(android, "exported"))
            assertEquals(quick.title, strings[service.getAttributeNS(android, "label").removePrefix("@string/")])
            assertTrue(quick.title, quick.title.length <= 18)
        }
    }

    @Test fun counts_the_files_of_today() {
        val zone = ZoneId.of("Europe/Paris")
        fun at(day: Int, hour: Int, minute: Int) = ZonedDateTime.of(2026, 3, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()
        val files = listOf(Entry("hier.pdf", false, 1, at(28, 23, 59)), Entry("nuit.pdf", false, 1, at(29, 0, 0)), Entry("jour.pdf", false, 1, at(29, 9, 0)), Entry("Dossier", true, 0, at(29, 9, 0)), Entry(".pending-1", false, 1, at(29, 9, 0)))
        // The clocks change on that day.
        assertEquals(2, files.today(at(29, 12, 0), zone))
        assertEquals("Rien de neuf", Subtitles.arrived(0))
        assertEquals("1 élément proposé", Subtitles.gifts(1))
    }

    @Test fun latest_first_only_where_the_tile_leads() {
        val shell = Shell()
        val config = Config(sort = SortBy.NAME)
        val downloads = Place("phone", "Download")
        shell.openFresh(downloads)
        assertEquals(SortBy.DATE to true, shell.pane.order(config))
        shell.pane.place = Place("phone", "Documents")
        assertEquals(SortBy.NAME to false, shell.pane.order(config))
        shell.open(downloads)
        assertEquals(SortBy.NAME to false, shell.pane.order(config))
    }

    @Test fun pages_do_not_pile_up() {
        val shell = Shell()
        repeat(3) { shell.turnTo(Page.Access); shell.findAnew(); shell.openFresh(Place("phone", "Download")) }
        assertEquals(4, shell.pages.size)
        assertEquals(Page.Browse, shell.page)
        shell.query = "vieux"
        shell.findAnew()
        assertEquals("", shell.query)
    }
}
