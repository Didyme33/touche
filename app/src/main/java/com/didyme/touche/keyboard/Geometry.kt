package com.didyme.touche.keyboard

/**
 * Une touche posée à l'écran : son dessin, et sa zone de toucher qui s'étend jusqu'au milieu
 * des espaces voisins (et jusqu'aux bords du clavier pour les touches du pourtour).
 * Coordonnées en pixels, relatives au haut de la zone des touches.
 */
class KeyBox(
    val spec: KeySpec,
    val row: Int,
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val hitLeft: Float, val hitTop: Float, val hitRight: Float, val hitBottom: Float,
) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
}

/** Les cotes du clavier, en pixels. */
data class Metrics(
    val width: Float,
    val keyHeight: Float,
    val gapH: Float,
    val gapV: Float,
    val padSide: Float,
    val padTop: Float,
    val padBottom: Float,
)

class Geometry(val layout: LayoutSpec, val m: Metrics) {

    val keys: List<KeyBox>
    /** Hauteur de la zone des touches (marges comprises, sans la réserve des aperçus). */
    val height: Float = m.padTop + layout.rows.size * m.keyHeight + (layout.rows.size - 1) * m.gapV + m.padBottom
    private val rowStart: IntArray

    init {
        val unitW = (m.width - 2 * m.padSide) / layout.units
        val out = ArrayList<KeyBox>()
        rowStart = IntArray(layout.rows.size + 1)
        layout.rows.forEachIndexed { r, row ->
            rowStart[r] = out.size
            val rowUnits = row.sumOf { it.weight.toDouble() }.toFloat()
            // Une rangée plus courte que la plus large est centrée.
            var x = m.padSide + (layout.units - rowUnits) * unitW / 2
            val top = m.padTop + r * (m.keyHeight + m.gapV)
            val bottom = top + m.keyHeight
            val hitTop = if (r == 0) 0f else top - m.gapV / 2
            val hitBottom = if (r == layout.rows.size - 1) height else bottom + m.gapV / 2
            val lefts = FloatArray(row.size)
            val rights = FloatArray(row.size)
            row.forEachIndexed { i, k ->
                lefts[i] = x + m.gapH / 2
                rights[i] = x + k.weight * unitW - m.gapH / 2
                x += k.weight * unitW
            }
            row.forEachIndexed { i, k ->
                val hl = if (i == 0) 0f else (rights[i - 1] + lefts[i]) / 2
                val hr = if (i == row.size - 1) m.width else (rights[i] + lefts[i + 1]) / 2
                out += KeyBox(k, r, lefts[i], top, rights[i], bottom, hl, hitTop, hr, hitBottom)
            }
        }
        rowStart[layout.rows.size] = out.size
        keys = out
    }

    /** Index de la touche sous (x, y), ou -1 hors du clavier. */
    fun hit(x: Float, y: Float): Int {
        if (y < 0f || y > height) return -1
        for (r in 0 until layout.rows.size) {
            val first = keys[rowStart[r]]
            if (y < first.hitTop || y > first.hitBottom) continue
            for (i in rowStart[r] until rowStart[r + 1]) {
                val k = keys[i]
                if (x >= k.hitLeft && x <= k.hitRight) return i
            }
            return -1
        }
        return -1
    }
}
