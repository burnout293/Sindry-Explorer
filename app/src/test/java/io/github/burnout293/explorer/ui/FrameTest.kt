package io.github.burnout293.explorer.ui

import io.github.burnout293.explorer.data.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameTest {
    private val frame = Frame()
    private val shell = Shell(frame)
    private fun place(path: String) = Place("phone", path)

    @Test fun each_tab_goes_back_by_itself() {
        shell.open(place("A/B"))
        val first = frame.tab
        frame.show(frame.make { go(Page.Access) })
        assertEquals(Page.Access, shell.page)
        assertTrue(shell.back())
        assertEquals(Page.Home, shell.page)
        assertFalse("nothing left here", shell.back())
        frame.show(first)
        assertEquals(place("A/B"), shell.tab.place)
        assertTrue(shell.back())
        assertEquals(place("A"), shell.tab.place)
        shell.back()
        shell.back()
        assertEquals(Page.Home, shell.page)
    }

    @Test fun two_halves_at_most_and_the_touched_one_is_in_use() {
        shell.open(place("A"))
        val first = frame.tab
        val second = frame.make { go(Page.Trash) }
        frame.splitWith(second)
        assertEquals(listOf(first, second), frame.shown.toList())
        assertSame(first, frame.tab)
        assertNull("the trash is no folder", shell.beside)
        val third = frame.make { open(place("C")) }
        frame.splitWith(third)
        assertEquals(listOf(first, third), frame.shown.toList())
        assertEquals(place("C"), shell.beside)
        frame.wake(third)
        assertEquals(place("A"), shell.beside)
        // A tab already in the other half is only touched.
        frame.show(first)
        assertEquals(listOf(first, third), frame.shown.toList())
        assertSame(first, frame.tab)
        frame.unsplit(first)
        assertEquals(listOf(third), frame.shown.toList())
        assertEquals("the tab stays open", 3, frame.tabs.size)
        assertNull(shell.beside)
    }

    @Test fun splitting_takes_the_neighbour_or_makes_a_tab() {
        frame.splitWith()
        assertEquals(2, frame.tabs.size)
        assertTrue(frame.split)
        frame.unsplit()
        frame.splitWith()
        assertEquals(2, frame.tabs.size)
    }

    @Test fun closing_always_leaves_something() {
        val gone = mutableListOf<Page>()
        frame.onGone = { gone += it.page }
        shell.open(place("A"))
        val first = frame.tab
        frame.splitWith()
        val second = frame.shown[1]
        frame.close(first)
        assertEquals(listOf(second), frame.shown.toList())
        assertEquals(listOf(Page.Home, Page.Browse), gone)
        frame.close(second)
        assertEquals(1, frame.tabs.size)
        assertEquals(Page.Home, shell.page)
        repeat(3) { frame.show(frame.make { go(Page.Net) }) }
        frame.splitWith()
        frame.closeAll()
        assertEquals(1, frame.tabs.size)
        assertEquals(frame.tabs.toList(), frame.shown.toList())
        assertEquals(Page.Home, shell.page)
    }

    @Test fun an_unsaved_text_keeps_its_tab() {
        shell.go(Page.Settings)
        shell.stay = { true }
        val text = frame.tab
        val other = frame.make()
        frame.show(other)
        frame.close(text)
        frame.closeAll()
        assertSame(text, frame.tab)
        assertTrue(other in frame.tabs)
        shell.back()
        assertEquals(Page.Settings, shell.page)
        shell.stay = null
        frame.show(other)
        assertSame(other, frame.tab)
    }

    @Test fun a_closed_tab_does_not_touch_the_others() {
        val first = frame.tab
        val old = Shell(frame, first)
        old.stay = { true }
        val second = frame.make()
        first.stay = null
        frame.show(second)
        shell.stay = { true }
        frame.close(first)
        // Its page says goodbye after it was closed.
        old.stay = null
        assertTrue(second.stay != null)
        assertSame("what ends late goes to the tab in use", second, old.tab)
    }

    @Test fun asked_from_outside_a_page_is_not_piled_up() {
        shell.turnTo(Page.Access)
        shell.go(Page.Devices)
        shell.turnTo(Page.Access)
        assertEquals(listOf(Page.Home, Page.Devices, Page.Access), frame.tab.steps.map { it.page })
    }

    @Test fun an_archive_leads_back_to_its_folder() {
        shell.open(place("A"))
        shell.enter("zip:1")
        assertEquals(Place("zip:1"), shell.tab.place)
        shell.back()
        assertEquals(place("A"), shell.tab.place)
    }
}
