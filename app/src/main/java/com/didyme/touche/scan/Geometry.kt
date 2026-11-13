package com.didyme.touche.scan

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Un point dans le repère de l'image, en pixels. */
data class Pt(val x: Float, val y: Float) {
    operator fun plus(o: Pt) = Pt(x + o.x, y + o.y)
    operator fun minus(o: Pt) = Pt(x - o.x, y - o.y)
    operator fun times(k: Float) = Pt(x * k, y * k)
    fun distanceTo(o: Pt) = hypot(x - o.x, y - o.y)
}

/**
 * Quadrilatère convexe : le cadre d'un mot ou d'une ligne tel que ML Kit le rend,
 * **incliné** si le texte l'est. Sommets dans le sens de lecture : haut-gauche,
 * haut-droit, bas-droit, bas-gauche — l'ordre de `cornerPoints`.
 *
 * On garde le quadrilatère plutôt qu'un rectangle aligné : sur une page photographiée
 * de biais, un rectangle englobant déborderait sur les lignes voisines, et le doigt
 * attraperait le mauvais mot.
 */
data class Quad(val tl: Pt, val tr: Pt, val br: Pt, val bl: Pt) {

    val corners get() = listOf(tl, tr, br, bl)

    val center get() = Pt((tl.x + tr.x + br.x + bl.x) / 4f, (tl.y + tr.y + br.y + bl.y) / 4f)

    /** Hauteur moyenne des deux côtés verticaux : la taille du corps du texte. */
    val height get() = (tl.distanceTo(bl) + tr.distanceTo(br)) / 2f

    fun contains(p: Pt): Boolean {
        // Convexe : le point est du même côté de chaque arête.
        var sign = 0
        val c = corners
        for (i in 0 until 4) {
            val a = c[i]
            val b = c[(i + 1) % 4]
            val cross = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
            if (cross == 0f) continue
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    /** 0 à l'intérieur, sinon la distance à l'arête la plus proche. */
    fun distanceTo(p: Pt): Float {
        if (contains(p)) return 0f
        val c = corners
        var best = Float.MAX_VALUE
        for (i in 0 until 4) best = min(best, segmentDistance(p, c[i], c[(i + 1) % 4]))
        return best
    }

    /**
     * Distance « de lecteur » à une ligne de texte : l'écart perpendiculaire à la ligne
     * compte plein, l'écart le long de la ligne compte pour un quart.
     *
     * Une poignée tirée loin à droite d'une ligne courte doit rester sur cette ligne,
     * pas sauter sur la ligne plus longue du dessus, pourtant plus proche en distance
     * euclidienne. Calculé dans le repère de la ligne, donc juste aussi sur un texte incliné.
     */
    fun readingDistanceTo(p: Pt): Float {
        val len = tl.distanceTo(tr)
        if (len == 0f) return distanceTo(p)
        val ux = (tr.x - tl.x) / len
        val uy = (tr.y - tl.y) / len
        val d = p - tl
        val along = d.x * ux + d.y * uy
        val across = -d.x * uy + d.y * ux
        val outAlong = max(0f, max(-along, along - len))
        val outAcross = max(0f, max(-across, across - height))
        return outAcross + outAlong * 0.25f
    }

    companion object {
        fun ofRect(left: Float, top: Float, right: Float, bottom: Float) =
            Quad(Pt(left, top), Pt(right, top), Pt(right, bottom), Pt(left, bottom))

        /** Le quadrilatère qui va du bord gauche de [first] au bord droit de [last] (même ligne). */
        fun span(first: Quad, last: Quad) = Quad(first.tl, last.tr, last.br, first.bl)
    }
}

internal fun segmentDistance(p: Pt, a: Pt, b: Pt): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val len2 = dx * dx + dy * dy
    if (len2 == 0f) return p.distanceTo(a)
    val t = max(0f, min(1f, ((p.x - a.x) * dx + (p.y - a.y) * dy) / len2))
    return p.distanceTo(Pt(a.x + t * dx, a.y + t * dy))
}
