package io.github.burnout293.explorer.web

import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MdnsTest {
    private val own = InetAddress.getByName("192.0.2.24") as Inet4Address

    @Test fun only_the_own_name_is_answered() {
        val asked = Mdns.question("sindry.local")
        val (bytes, alone) = Mdns.answer(asked, asked.size, "sindry.local", own, false)!!
        assertFalse(alone)
        assertTrue(bytes.toList().windowed(4).any { it == own.address.toList() })
        assertTrue(Mdns.answer(asked, asked.size, "sindry.local", own, true)!!.second)
        val other = Mdns.question("imprimante.local")
        assertNull(Mdns.answer(other, other.size, "sindry.local", own, false))
        assertNull("an answer is not a question", Mdns.answer(bytes, bytes.size, "sindry.local", own, false))
    }

    @Test fun a_name_of_another_phone_is_left_to_it() {
        val said = Mdns.said("sindry.local", own)
        assertTrue(Mdns.taken(said, said.size, "sindry.local", emptySet()))
        assertFalse("its own voice", Mdns.taken(said, said.size, "sindry.local", setOf(own)))
        assertFalse(Mdns.taken(said, said.size, "sindry-2.local", emptySet()))
    }

    @Test fun broken_packets_are_ignored() {
        val dice = java.util.Random(1)
        repeat(20_000) {
            val b = ByteArray(dice.nextInt(60)).also(dice::nextBytes)
            Mdns.answer(b, b.size, "sindry.local", own, false)
            Mdns.taken(b, b.size, "sindry.local", emptySet())
        }
        val loop = byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0xC0.toByte(), 12)
        assertNull(Mdns.answer(loop, loop.size, "sindry.local", own, false))
    }

    @Test fun only_the_same_network_is_near() {
        fun near(a: String, prefix: Int) = LocalName.near(InetAddress.getByName(a), own, prefix)
        assertTrue(near("192.0.2.200", 24))
        assertFalse(near("192.0.3.1", 24))
        assertTrue(near("192.0.3.1", 23))
        assertEquals(false, near("::1", 24))
    }
}
