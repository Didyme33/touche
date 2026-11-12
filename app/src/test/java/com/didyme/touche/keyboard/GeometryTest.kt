package com.didyme.touche.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class GeometryTest {
    private val layout = LayoutParser.parseLayout(
        """
        name = Test
        a b c d
        SHIFT:1.5 e DELETE:1.5
        x y
        """.trimIndent()
    )
    private val g = Geometry(layout, Metrics(width = 400f, keyHeight = 50f, gapH = 6f, gapV = 10f, padSide = 0f, padTop = 5f, padBottom = 5f))

    @Test fun keysAreSizedByWeight() {
        assertEquals(94f, g.keys[0].width, 0.01f)
        assertEquals(144f, g.keys[4].width, 0.01f)
        assertEquals(5f + 3 * 50f + 2 * 10f + 5f, g.height, 0.01f)
    }

    @Test fun hitAreasCoverGapsAndEdges() {
        assertEquals(0, g.hit(0f, 0f))           // coin haut gauche, dans la marge
        assertEquals(3, g.hit(399f, 30f))        // bord droit
        assertEquals(1, g.hit(101f, 30f))        // dans l'espace entre a et b, côté b
        assertEquals(0, g.hit(99f, 30f))         // côté a
        assertEquals(5, g.hit(200f, 64f))        // espace vertical sous la 1re rangée → 2e rangée
        assertEquals(4, g.hit(10f, 85f))
    }

    @Test fun shortRowIsCentred() {
        // Rangée « x y » : 2 unités sur 4, centrée.
        val x = g.keys[7]
        assertEquals(103f, x.left, 0.01f)
        assertEquals(0f, x.hitLeft, 0.01f)       // mais sa zone de toucher va jusqu'au bord
        assertEquals(7, g.hit(5f, 150f))
        assertEquals(-1, g.hit(5f, 300f))
    }
}
