package io.github.burnout293.explorer.web

/** A device that knocks: its address, the mark left in its browser (empty without one), and what it says it is. */
class Who(val from: String, val mark: String, val name: String)

/** Remembers the devices blocked for good, until the owner forgives them. */
interface Blocks {
    fun blocked(who: Who): Boolean
    fun block(who: Who)

    /** Too many mistakes: the device must wait. */
    fun paused(who: Who) = Unit
}

/**
 * Counts the wrong answers in a row of each device: 5 close the door to it for 5 minutes, 10 for good.
 * It outlives the page, so that turning the page off and on forgets nothing.
 */
class Gate(private val clock: () -> Long = System::currentTimeMillis) {
    private class Count(var wrong: Int = 0, var until: Long = 0)

    class Pause(val from: String, val name: String, val until: Long)

    private val counts = LinkedHashMap<String, Count>()
    private val pauses = LinkedHashMap<String, Pause>()
    private val lately = ArrayDeque<Long>()

    /** The last code used: each one is good for one use. */
    @Volatile var lastTurn = -1L

    private fun keys(door: String, who: Who) = listOf("$door ${who.from}") + if (who.mark.isEmpty()) emptyList() else listOf("$door ${who.mark}")

    /** Throws when this device may not even try. */
    @Synchronized
    fun check(door: String, who: Who, blocks: Blocks) {
        if (blocks.blocked(who)) throw HttpError(403, "Cet appareil est bloqué", -1)
        val now = clock()
        val until = keys(door, who).mapNotNull { counts[it]?.until }.maxOrNull() ?: 0
        if (until > now) throw HttpError(429, "Trop d’essais faux", seconds(until - now))
        // Many addresses at once: someone pretends to be many devices.
        while (lately.isNotEmpty() && lately.first() < now - PAUSE) lately.removeFirst()
        if (lately.size >= CROWD) throw HttpError(429, "Trop d’essais depuis plusieurs appareils", seconds(lately.first() + PAUSE - now))
    }

    /** Null when the answer is right; else, what is left before the door closes. */
    @Synchronized
    fun attempt(door: String, who: Who, blocks: Blocks, right: () -> Boolean): String? {
        check(door, who, blocks)
        val keys = keys(door, who)
        if (right()) {
            keys.forEach(counts::remove)
            return null
        }
        lately += clock()
        val wrong = keys.maxOf { counts[it]?.wrong ?: 0 } + 1
        val until = if (wrong == HALF) clock() + PAUSE else 0
        keys.forEach { counts.remove(it); counts[it] = Count(wrong, until) }
        while (counts.size > 2000) counts.remove(counts.keys.first())
        if (wrong >= 2 * HALF) {
            forgive(who.from, who.mark)
            blocks.block(who)
        } else if (until > 0) {
            pauses[who.from] = Pause(who.from, who.name, until)
            blocks.paused(who)
        }
        check(door, who, blocks)
        val left = (if (wrong < HALF) HALF else 2 * HALF) - wrong
        return "Encore $left essai${if (left > 1) "s" else ""} avant ${if (wrong < HALF) "5 minutes de blocage" else "le blocage de cet appareil"}."
    }

    /** The devices that wait now. */
    @Synchronized
    fun waiting(): List<Pause> {
        pauses.values.removeAll { it.until <= clock() }
        return pauses.values.toList()
    }

    @Synchronized
    fun forgive(from: String, mark: String = "") {
        pauses.remove(from)
        val same = counts.entries.filter { it.key.endsWith(" $from") }.map { it.value.until to it.value.wrong }
        // The mark of the same browser has the same count.
        counts.entries.removeAll { it.key.endsWith(" $from") || (mark.isNotEmpty() && it.key.endsWith(" $mark")) || (it.value.until > 0 && it.value.until to it.value.wrong in same) }
        lately.clear()
    }

    private fun seconds(time: Long) = ((time + 999) / 1000).toInt()

    private companion object {
        const val HALF = 5
        const val PAUSE = 5 * 60_000L
        const val CROWD = 30
    }
}
