package io.github.burnout293.explorer.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TotpTest {
    /** The examples of RFC 6238, cut to 6 digits. */
    @Test fun codes_are_those_of_authenticator_apps() {
        val seed = "12345678901234567890".encodeToByteArray()
        mapOf(59L to "287082", 1111111109L to "081804", 1111111111L to "050471", 1234567890L to "005924", 2000000000L to "279037", 20000000000L to "353130")
            .forEach { (second, code) -> assertEquals(code, Totp.code(seed, Totp.turn(second * 1000))) }
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", Totp.letters(seed))
        assertEquals("MZXW6YQ", Totp.letters("foob".encodeToByteArray()))
    }

    @Test fun the_time_left_goes_from_30_to_1() {
        assertEquals(listOf(30, 30, 1, 1, 30), listOf(0L, 1L, 29_001L, 29_999L, 30_000L).map(Totp::left))
    }

    @Test fun names_of_wifi_are_cleaned() {
        assertEquals("Maison", Arrival.clean("\"Maison\""))
        assertEquals("\"", Arrival.clean("\"\"\""))
        assertEquals("a1b2", Arrival.clean("a1b2"))
        for (none in listOf(null, "", "<unknown ssid>", "\"\"")) assertNull(Arrival.clean(none))
    }

    @Test fun the_page_follows_the_chosen_wifi() {
        fun step(name: String?, print: String, seen: String?, home: Boolean, closed: String? = null) = Arrival.step(name, listOf("Maison"), print, seen, closed, home)
        assertEquals(Step.OPEN, step("Maison", "2", "1", false))
        assertEquals("the app was stopped, by an update for instance", Step.OPEN, step("Maison", "2", "2", false))
        assertEquals("turned off by hand", Step.NOTHING, step("Maison", "2", "2", false, "2"))
        assertEquals("the next connection", Step.OPEN, step("Maison", "3", "2", false, "2"))
        assertEquals(Step.CLOSE, step("Café", "3", "2", true))
        assertEquals("turned on by hand elsewhere", Step.NOTHING, step("Café", "3", "2", false))
        assertEquals("another network without a name", Step.CLOSE, step(null, "3", "2", true))
        assertEquals("the same, whose name got hidden", Step.NOTHING, step(null, "2", "2", true))
        assertEquals(Step.NOTHING, step(null, "3", null, false))
    }
}
