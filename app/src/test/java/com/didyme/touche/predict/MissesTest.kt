package com.didyme.touche.predict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MissesTest {
    private val day = 24 * 3600 * 1000L
    private fun miss(t: Long, typed: String = "cadeua") =
        Miss(t, Miss.Kind.FLAGGED, typed, "", "", "pour ton", listOf("cadeua", "cadeaux", "caduc"), "c(+0.1,-0.3)")

    @Test fun keepsAtMost300AndForgetsAfter30Days() {
        val m = Misses()
        for (i in 0 until 310) m.add(miss(1_000_000L + i))
        assertEquals(300, m.size())
        assertEquals(1_000_309L, m.all().first().time)
        m.add(miss(1_000_000L + 31 * day))
        assertEquals(1, m.size())
    }

    @Test fun sameMillisecondIsShifted() {
        val m = Misses()
        m.add(miss(5)); m.add(miss(5))
        assertEquals(listOf(6L, 5L), m.all().map { it.time })
    }

    @Test fun roundTripWithNoteAndOddCharacters() {
        val m = Misses()
        m.add(miss(10, "a\tb|c"))
        m.setNote(10, "cadeau\n")
        val back = Misses.parse(m.serialize()).all().single()
        assertEquals("a b|c", back.typed)
        assertEquals("cadeau", back.note)
        assertEquals(listOf("cadeua", "cadeaux", "caduc"), back.bar)
        assertEquals("c(+0.1,-0.3)", back.touches)
    }

    @Test fun exportListsEveryMiss() {
        val m = Misses()
        m.add(miss(10)); m.setNote(10, "cadeau")
        val e = m.export("0.9.3", 20)
        assertTrue(e, e.contains("signalé"))
        assertTrue(e, e.contains("voulu : cadeau"))
        assertTrue(e, e.contains("frappe : c(+0.1,-0.3)"))
        assertTrue(e, e.contains("cadeua · cadeaux · caduc"))
    }

    @Test fun lastTwoWords() {
        assertEquals("pour ton", Misses.lastWords("Merci pour ton "))
        assertEquals("", Misses.lastWords("Bonjour\n"))
        assertEquals("a", Misses.lastWords("a"))
    }

    @Test fun touchOffsetsAndNearestKey() {
        // Deux touches côte à côte, larges de 10, rangée haute de 20.
        val p = Proximity(charArrayOf('a', 'z'), floatArrayOf(5f, 15f), floatArrayOf(10f, 10f), 10f, 20f)
        val t = Typed(); t.add("a", 6f, 4f); t.add("z", 9f, 10f); t.add("a")
        assertEquals("a(+0.1,-0.3) z(-0.6,+0.0)≈a a(?)", Misses.touches(t, p))
        assertEquals("␣ près de z(+0.2,+1.0)", Misses.spaceTouch(17f, 30f, p))
    }
}
