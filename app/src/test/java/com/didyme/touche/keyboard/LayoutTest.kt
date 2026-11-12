package com.didyme.touche.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class LayoutTest {
    private fun asset(path: String) = File("src/main/assets/$path").readText()

    private fun load(name: String): LayoutSpec {
        val src = asset("layouts/$name.txt")
        val popups = LayoutParser.popupsName(src)?.let { LayoutParser.parsePopups(asset("popups/$it.txt")) } ?: emptyMap()
        return LayoutParser.parseLayout(src, popups)
    }

    @Test fun azerty() {
        val l = load("azerty")
        assertEquals("Français", l.name)
        assertEquals(4, l.rows.size)
        assertEquals("azertyuiop", l.rows[0].joinToString("") { it.text })
        assertEquals("qsdfghjklm", l.rows[1].joinToString("") { it.text })
        // Toutes les rangées font 10 unités : les touches gardent la même largeur partout.
        l.rows.forEach { row -> assertEquals(10f, row.sumOf { it.weight.toDouble() }.toFloat(), 0.001f) }
        assertEquals(KeyType.SHIFT, l.rows[2].first().type)
        assertEquals(1.5f, l.rows[2].first().weight)
        assertEquals(KeyType.DELETE, l.rows[2].last().type)
        assertEquals(KeyType.EMOJI, l.rows[3][2].type)
        assertEquals(KeyType.SPACE, l.rows[3][3].type)
    }

    @Test fun hintsAndAccents() {
        val e = load("azerty").rows[0][2]
        assertEquals("3", e.hint)
        assertEquals(listOf("3", "é", "è", "ê", "ë", "€"), e.popups.map { it.text })
        val q = load("azerty").rows[1][0]
        assertNull(q.hint)
        val comma = load("azerty").rows[3][1]
        assertEquals(KeyType.SETTINGS, comma.popups.first().type)
    }

    @Test fun symbolsKeepEqualsAndColonKeys() {
        val s2 = load("symbols2")
        // « = » dans une rangée n'est pas un en-tête.
        assertEquals(4, s2.rows.size)
        assertEquals("£$¥^°={}\\%", s2.rows[1].joinToString("") { it.text })
        val s = load("symbols")
        assertEquals(":", s.rows[2][4].text)
        s.rows.forEach { row -> assertEquals(10f, row.sumOf { it.weight.toDouble() }.toFloat(), 0.001f) }
        s2.rows.forEach { row -> assertEquals(10f, row.sumOf { it.weight.toDouble() }.toFloat(), 0.001f) }
    }
}
