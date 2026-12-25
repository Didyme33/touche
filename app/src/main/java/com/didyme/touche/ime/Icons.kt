package com.didyme.touche.ime

import android.graphics.Path

/**
 * Pictogrammes des touches, tracés dans une grille de 24 × 24 comme ceux de la maquette.
 * Construits une fois ; [KeyboardView] les met à l'échelle au dessin.
 */
object Icons {
    val shift = Path().apply {
        moveTo(12f, 4f); lineTo(20f, 12f); lineTo(15.5f, 12f); lineTo(15.5f, 19f)
        lineTo(8.5f, 19f); lineTo(8.5f, 12f); lineTo(4f, 12f); close()
    }
    /** Trait sous la flèche quand les majuscules sont verrouillées. */
    val shiftLock = Path().apply { moveTo(8.5f, 22f); lineTo(15.5f, 22f) }

    val delete = Path().apply {
        moveTo(9f, 5f); lineTo(20f, 5f); lineTo(20f, 19f); lineTo(9f, 19f); lineTo(3f, 12f); close()
        moveTo(12f, 9.5f); lineTo(17f, 14.5f)
        moveTo(17f, 9.5f); lineTo(12f, 14.5f)
    }

    val enter = Path().apply {
        moveTo(19f, 5f); lineTo(19f, 12f); lineTo(6f, 12f)
        moveTo(10f, 8f); lineTo(6f, 12f); lineTo(10f, 16f)
    }

    val search = Path().apply {
        addCircle(11f, 11f, 6.5f, Path.Direction.CW)
        moveTo(16f, 16f); lineTo(20.5f, 20.5f)
    }

    val send = Path().apply {
        moveTo(4f, 12f); lineTo(20f, 4f); lineTo(14f, 20f); lineTo(11.5f, 13.5f); close()
    }

    val next = Path().apply {
        moveTo(4f, 12f); lineTo(19f, 12f)
        moveTo(14f, 7f); lineTo(19f, 12f); lineTo(14f, 17f)
    }

    val previous = Path().apply {
        moveTo(20f, 12f); lineTo(5f, 12f)
        moveTo(10f, 7f); lineTo(5f, 12f); lineTo(10f, 17f)
    }

    val done = Path().apply {
        moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f)
    }

    val smile = Path().apply {
        addCircle(12f, 12f, 8.5f, Path.Direction.CW)
        moveTo(8.5f, 14f); quadTo(12f, 17.5f, 15.5f, 14f)
        moveTo(9f, 9.5f); lineTo(9.01f, 9.5f)
        moveTo(15f, 9.5f); lineTo(15.01f, 9.5f)
    }

    val clipboard = Path().apply {
        addRoundRect(6f, 4f, 18f, 21f, 2f, 2f, Path.Direction.CW)
        moveTo(9f, 4f); lineTo(9f, 3f); lineTo(15f, 3f); lineTo(15f, 4f)
        moveTo(9f, 10f); lineTo(15f, 10f); moveTo(9f, 14f); lineTo(13f, 14f)
    }

    val gif = Path().apply {
        addRoundRect(3f, 6f, 21f, 18f, 2.5f, 2.5f, Path.Direction.CW)
        moveTo(10f, 10f); lineTo(8f, 10f); lineTo(8f, 14f); lineTo(10f, 14f); lineTo(10f, 12.4f)
        moveTo(13f, 10f); lineTo(13f, 14f)
        moveTo(16f, 14f); lineTo(16f, 10f); lineTo(18.2f, 10f); moveTo(16f, 12f); lineTo(17.8f, 12f)
    }

    /** Reformuler : une grande étincelle et une petite. */
    val spark = Path().apply {
        moveTo(12f, 3f); lineTo(13.9f, 8.1f); lineTo(19f, 10f); lineTo(13.9f, 11.9f)
        lineTo(12f, 17f); lineTo(10.1f, 11.9f); lineTo(5f, 10f); lineTo(10.1f, 8.1f); close()
        moveTo(19f, 16f); lineTo(19.8f, 18.2f); lineTo(22f, 19f); lineTo(19.8f, 19.8f)
        lineTo(19f, 22f); lineTo(18.2f, 19.8f); lineTo(16f, 19f); lineTo(18.2f, 18.2f); close()
    }

    // L'Aide IA.
    val briefcase = Path().apply {
        addRoundRect(4f, 8f, 20f, 19f, 1.5f, 1.5f, Path.Direction.CW)
        moveTo(9f, 8f); lineTo(9f, 5f); lineTo(15f, 5f); lineTo(15f, 8f); moveTo(4f, 13f); lineTo(20f, 13f)
    }
    val shorter = Path().apply { moveTo(4f, 7f); lineTo(20f, 7f); moveTo(4f, 12f); lineTo(14f, 12f); moveTo(4f, 17f); lineTo(10f, 17f) }
    val lines = Path().apply {
        moveTo(5f, 5f); lineTo(19f, 5f); moveTo(5f, 9.5f); lineTo(19f, 9.5f); moveTo(5f, 14f); lineTo(14f, 14f); moveTo(5f, 18.5f); lineTo(10f, 18.5f)
    }
    val heart = Path().apply {
        moveTo(12f, 20f); cubicTo(12f, 20f, 4.5f, 15.4f, 4.5f, 10f); cubicTo(4.5f, 5.6f, 10.2f, 4.6f, 12f, 8f)
        cubicTo(13.8f, 4.6f, 19.5f, 5.6f, 19.5f, 10f); cubicTo(19.5f, 15.4f, 12f, 20f, 12f, 20f); close()
    }
    val bulb = Path().apply {
        moveTo(9f, 18f); lineTo(15f, 18f); moveTo(10f, 21f); lineTo(14f, 21f)
        moveTo(9.5f, 15.5f); cubicTo(9.5f, 13.6f, 6f, 13f, 6f, 9f); cubicTo(6f, 1f, 18f, 1f, 18f, 9f); cubicTo(18f, 13f, 14.5f, 13.6f, 14.5f, 15.5f); close()
    }
    val reply = Path().apply {
        moveTo(10f, 7f); lineTo(4f, 12.5f); lineTo(10f, 18f); moveTo(4f, 12.5f); lineTo(14f, 12.5f); cubicTo(18f, 12.5f, 20f, 14.5f, 20f, 18.5f)
    }
    val pen = Path().apply { moveTo(4f, 20f); lineTo(5f, 16f); lineTo(16f, 5f); lineTo(19f, 8f); lineTo(8f, 19f); close(); moveTo(14f, 7f); lineTo(17f, 10f) }
    val book = Path().apply {
        moveTo(5f, 17f); lineTo(5f, 4f); lineTo(19f, 4f); lineTo(19f, 20f); lineTo(8f, 20f)
        cubicTo(4f, 20f, 4f, 14f, 8f, 14f); lineTo(19f, 14f)
    }
    val copy = Path().apply {
        addRoundRect(9f, 9f, 20f, 20f, 2f, 2f, Path.Direction.CW); moveTo(5f, 15f); lineTo(5f, 4f); lineTo(15f, 4f)
    }
    val again = Path().apply { addArc(5f, 5f, 19f, 19f, 0f, 315f); moveTo(17.4f, 3f); lineTo(17.4f, 7.2f); lineTo(13.2f, 7.2f) }

    val mic = Path().apply {
        addRoundRect(9f, 3f, 15f, 14f, 3f, 3f, Path.Direction.CW)
        moveTo(5.5f, 11f); cubicTo(5.5f, 19.7f, 18.5f, 19.7f, 18.5f, 11f)
        moveTo(12f, 17.5f); lineTo(12f, 21f)
    }

    /** Traduire : 文/A stylisé, comme dans la maquette. */
    val translate = Path().apply {
        moveTo(4f, 5f); lineTo(13f, 5f); moveTo(8.5f, 3f); lineTo(8.5f, 5f)
        moveTo(6f, 5f); cubicTo(6.8f, 8.5f, 9f, 11.2f, 12f, 13f)
        moveTo(11f, 5f); cubicTo(10.2f, 8.5f, 7.6f, 11.6f, 4f, 13.5f)
        moveTo(13f, 21f); lineTo(17f, 11f); lineTo(21f, 21f); moveTo(14.5f, 17.5f); lineTo(19.5f, 17.5f)
    }

    val close = Path().apply { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }

    /** Scanner : un cadre de visée et deux lignes de texte. */
    val scan = Path().apply {
        moveTo(4f, 8f); lineTo(4f, 5.5f); quadTo(4f, 4f, 5.5f, 4f); lineTo(8f, 4f)
        moveTo(16f, 4f); lineTo(18.5f, 4f); quadTo(20f, 4f, 20f, 5.5f); lineTo(20f, 8f)
        moveTo(20f, 16f); lineTo(20f, 18.5f); quadTo(20f, 20f, 18.5f, 20f); lineTo(16f, 20f)
        moveTo(8f, 20f); lineTo(5.5f, 20f); quadTo(4f, 20f, 4f, 18.5f); lineTo(4f, 16f)
        moveTo(8f, 10f); lineTo(16f, 10f); moveTo(8f, 14f); lineTo(13f, 14f)
    }

    /** Une image (galerie). */
    val image = Path().apply {
        addRoundRect(3.5f, 4.5f, 20.5f, 19.5f, 2.5f, 2.5f, Path.Direction.CW)
        addCircle(9f, 9.5f, 1.6f, Path.Direction.CW)
        moveTo(4f, 17f); lineTo(9f, 12f); lineTo(13f, 16f); lineTo(15.5f, 13.5f); lineTo(20f, 18f)
    }

    val flash = Path().apply { moveTo(13f, 3f); lineTo(5f, 13f); lineTo(11f, 13f); lineTo(10f, 21f); lineTo(18f, 11f); lineTo(12f, 11f); close() }

    val back = Path().apply { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f) }

    /** ⇄ : inverser le sens de la traduction. */
    val swap = Path().apply {
        moveTo(4f, 8f); lineTo(19f, 8f); moveTo(15f, 4f); lineTo(19f, 8f); lineTo(15f, 12f)
        moveTo(20f, 16f); lineTo(5f, 16f); moveTo(9f, 12f); lineTo(5f, 16f); lineTo(9f, 20f)
    }

    /** La grille de la barre d'outils : quatre touches. */
    val tools = Path().apply {
        addRoundRect(4.5f, 4.5f, 10.5f, 10.5f, 1.8f, 1.8f, Path.Direction.CW)
        addRoundRect(13.5f, 4.5f, 19.5f, 10.5f, 1.8f, 1.8f, Path.Direction.CW)
        addRoundRect(4.5f, 13.5f, 10.5f, 19.5f, 1.8f, 1.8f, Path.Direction.CW)
        addRoundRect(13.5f, 13.5f, 19.5f, 19.5f, 1.8f, 1.8f, Path.Direction.CW)
    }

    /** Roue crantée : huit dents trapézoïdales sur une couronne, et le moyeu. */
    val settings = Path().apply {
        val outer = 9.6f; val inner = 7.1f
        fun at(r: Float, deg: Double) = floatArrayOf(
            12f + r * Math.cos(Math.toRadians(deg)).toFloat(), 12f + r * Math.sin(Math.toRadians(deg)).toFloat(),
        )
        for (k in 0 until 8) {
            val a = k * 45.0 - 90
            val p0 = at(inner, a - 13.5); val p1 = at(outer, a - 8); val p2 = at(outer, a + 8); val p3 = at(inner, a + 13.5)
            if (k == 0) moveTo(p0[0], p0[1]) else lineTo(p0[0], p0[1])
            lineTo(p1[0], p1[1]); lineTo(p2[0], p2[1]); lineTo(p3[0], p3[1])
            arcTo(12f - inner, 12f - inner, 12f + inner, 12f + inner, (a + 13.5).toFloat(), 18f, false)
        }
        close()
        addCircle(12f, 12f, 3f, Path.Direction.CW)
    }
}
