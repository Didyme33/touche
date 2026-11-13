package com.didyme.touche.scan

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Une ligne détectée : son cadre dans l'image d'origine et la confiance moyenne du modèle. */
data class DetectedLine(val quad: Quad, val score: Float)

/**
 * Post-traitement de DBNet (la détection de PaddleOCR), sans OpenCV.
 *
 * Le modèle rend, pour chaque pixel de l'entrée 960×960, la probabilité d'être du texte.
 * On seuille, on isole chaque tache, on l'enferme dans le rectangle d'aire minimale
 * (incliné si le texte l'est), puis on le dilate : DBNet est entraîné à prédire un
 * « noyau » plus étroit que la ligne réelle, d'où `UNCLIP`.
 *
 * Même algorithme, mêmes constantes que `models-src/proto.py` ; les tests comparent les
 * deux sur une vraie carte de probabilités.
 */
object DbPostprocess {
    const val THRESH = 0.3f
    const val BOX_THRESH = 0.6f
    const val UNCLIP = 1.5f
    const val MIN_SIZE = 3f

    /**
     * @param prob carte de probabilités, ligne par ligne, [size]×[size]
     * @param k facteur image → entrée du modèle (l'image a été réduite de ce facteur, puis complétée)
     */
    fun run(prob: FloatArray, size: Int, k: Float, imageW: Int, imageH: Int): List<DetectedLine> {
        val out = ArrayList<DetectedLine>()
        val label = IntArray(size * size)
        val stack = IntArray(size * size)
        val rowMin = IntArray(size) { Int.MAX_VALUE }
        val rowMax = IntArray(size) { -1 }
        var n = 0
        for (start in prob.indices) {
            if (prob[start] <= THRESH || label[start] != 0) continue
            // Parcours de la composante 4-connexe.
            n++
            var top = 0
            stack[top++] = start
            label[start] = n
            // L'enveloppe convexe ne dépend que des extrémités de chaque rangée : on ne garde
            // que le premier et le dernier pixel de chaque rangée, pas toute la tache.
            var count = 0
            var sum = 0.0
            var yMin = Int.MAX_VALUE
            var yMax = -1
            while (top > 0) {
                val i = stack[--top]
                val x = i % size
                val y = i / size
                count++
                sum += prob[i]
                if (y < yMin) yMin = y
                if (y > yMax) yMax = y
                if (x < rowMin[y]) rowMin[y] = x
                if (x > rowMax[y]) rowMax[y] = x
                if (x + 1 < size) push(i + 1, prob, label, n, stack, top).also { top = it }
                if (x > 0) push(i - 1, prob, label, n, stack, top).also { top = it }
                if (y + 1 < size) push(i + size, prob, label, n, stack, top).also { top = it }
                if (y > 0) push(i - size, prob, label, n, stack, top).also { top = it }
            }
            val xs = ArrayList<Int>(2 * (yMax - yMin + 1))
            val ys = ArrayList<Int>(2 * (yMax - yMin + 1))
            for (y in yMin..yMax) {
                if (rowMax[y] >= 0) {
                    xs += rowMin[y]; ys += y
                    xs += rowMax[y]; ys += y
                }
                rowMin[y] = Int.MAX_VALUE
                rowMax[y] = -1
            }
            if (count < 4) continue
            val score = (sum / count).toFloat()
            if (score < BOX_THRESH) continue
            val hull = convexHull(xs, ys)
            val r = minAreaRect(hull) ?: continue
            var (ux, uy) = r.ux to r.uy
            // Les pixels sont des carrés de côté 1 : le rectangle couvre leurs bords.
            var a0 = r.a0 - 0.5f
            var a1 = r.a1 + 0.5f
            var b0 = r.b0 - 0.5f
            var b1 = r.b1 + 0.5f
            val w = a1 - a0
            val h = b1 - b0
            if (min(w, h) < MIN_SIZE) continue
            val d = w * h * UNCLIP / (2 * (w + h))
            a0 -= d; a1 += d; b0 -= d; b1 += d
            // Le repère (u, n) doit suivre le texte : u le long du grand côté, vers la droite.
            if (a1 - a0 < b1 - b0) {
                val nux = -uy; val nuy = ux
                val na0 = b0; val na1 = b1; val nb0 = -a1; val nb1 = -a0
                ux = nux; uy = nuy; a0 = na0; a1 = na1; b0 = nb0; b1 = nb1
            }
            if (ux < 0) {
                ux = -ux; uy = -uy
                val na0 = -a1; val na1 = -a0; val nb0 = -b1; val nb1 = -b0
                a0 = na0; a1 = na1; b0 = nb0; b1 = nb1
            }
            fun corner(a: Float, b: Float) = Pt(
                ((a * ux - b * uy) / k).coerceIn(0f, imageW - 1f),
                ((a * uy + b * ux) / k).coerceIn(0f, imageH - 1f),
            )
            out += DetectedLine(Quad(corner(a0, b0), corner(a1, b0), corner(a1, b1), corner(a0, b1)), score)
        }
        return out
    }

    /**
     * Recolle les fragments d'une même ligne visuelle séparés de moins de [maxGap] hauteurs,
     * **avant** la reconnaissance.
     *
     * La détection int8 coupe les lignes aux grands blancs, parfois mot par mot ; or la
     * reconnaissance lit bien moins bien un mot isolé que sa ligne entière. Mesuré sur la page
     * de test, chaîne int8 complète : 10,5 % d'erreur par caractère sans recollage, 3,6 % avec
     * (et aucun effet en float, dont les lignes sont déjà entières).
     */
    fun mergeRows(lines: List<DetectedLine>, maxGap: Float = 1.5f): List<DetectedLine> {
        if (lines.size < 2) return lines
        var dx = 0f
        var dy = 0f
        for (l in lines) { dx += l.quad.tr.x - l.quad.tl.x; dy += l.quad.tr.y - l.quad.tl.y }
        val len = hypot(dx, dy)
        if (len == 0f) return lines
        val ux = dx / len
        val uy = dy / len

        class F(var a0: Float, var a1: Float, var b0: Float, var b1: Float, var score: Float, var n: Int)
        val frames = lines.map { l ->
            val a = l.quad.corners.map { it.x * ux + it.y * uy }
            val b = l.quad.corners.map { -it.x * uy + it.y * ux }
            F(a.min(), a.max(), b.min(), b.max(), l.score, 1)
        }.sortedWith(compareBy({ (it.b0 + it.b1) / 2 }, { it.a0 }))

        val out = ArrayList<F>()
        for (f in frames) {
            val g = out.firstOrNull { g ->
                val h = min(f.b1 - f.b0, g.b1 - g.b0)
                val overlap = min(f.b1, g.b1) - max(f.b0, g.b0)
                val gap = max(f.a0, g.a0) - min(f.a1, g.a1)
                overlap > 0.6f * h && gap < maxGap * h
            }
            if (g == null) out += F(f.a0, f.a1, f.b0, f.b1, f.score, 1)
            else {
                g.a0 = min(g.a0, f.a0); g.a1 = max(g.a1, f.a1)
                g.b0 = min(g.b0, f.b0); g.b1 = max(g.b1, f.b1)
                g.score = (g.score * g.n + f.score) / (g.n + 1); g.n++
            }
        }
        return out.map { f ->
            fun p(a: Float, b: Float) = Pt(a * ux - b * uy, a * uy + b * ux)
            DetectedLine(Quad(p(f.a0, f.b0), p(f.a1, f.b0), p(f.a1, f.b1), p(f.a0, f.b1)), f.score)
        }
    }

    private fun push(j: Int, prob: FloatArray, label: IntArray, n: Int, stack: IntArray, top: Int): Int {
        if (prob[j] > THRESH && label[j] == 0) {
            label[j] = n
            stack[top] = j
            return top + 1
        }
        return top
    }

    /** Enveloppe convexe (chaîne monotone d'Andrew), sens trigonométrique. */
    internal fun convexHull(xs: List<Int>, ys: List<Int>): List<Pt> {
        val pts = xs.indices.map { xs[it] to ys[it] }.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        if (pts.size <= 2) return pts.map { Pt(it.first.toFloat(), it.second.toFloat()) }
        fun cross(o: Pair<Int, Int>, a: Pair<Int, Int>, b: Pair<Int, Int>) =
            (a.first - o.first).toLong() * (b.second - o.second) - (a.second - o.second).toLong() * (b.first - o.first)
        val lo = ArrayList<Pair<Int, Int>>()
        for (p in pts) {
            while (lo.size >= 2 && cross(lo[lo.size - 2], lo.last(), p) <= 0) lo.removeAt(lo.lastIndex)
            lo += p
        }
        val up = ArrayList<Pair<Int, Int>>()
        for (p in pts.asReversed()) {
            while (up.size >= 2 && cross(up[up.size - 2], up.last(), p) <= 0) up.removeAt(up.lastIndex)
            up += p
        }
        return (lo.dropLast(1) + up.dropLast(1)).map { Pt(it.first.toFloat(), it.second.toFloat()) }
    }

    internal class Rect(val ux: Float, val uy: Float, val a0: Float, val a1: Float, val b0: Float, val b1: Float)

    /** Rectangle d'aire minimale : l'un de ses côtés porte une arête de l'enveloppe convexe. */
    internal fun minAreaRect(hull: List<Pt>): Rect? {
        var best: Rect? = null
        var bestArea = Float.MAX_VALUE
        for (i in hull.indices) {
            val p = hull[i]
            val q = hull[(i + 1) % hull.size]
            val len = hypot(q.x - p.x, q.y - p.y)
            if (len == 0f) continue
            val ux = (q.x - p.x) / len
            val uy = (q.y - p.y) / len
            var a0 = Float.MAX_VALUE; var a1 = -Float.MAX_VALUE
            var b0 = Float.MAX_VALUE; var b1 = -Float.MAX_VALUE
            for (h in hull) {
                val a = h.x * ux + h.y * uy
                val b = -h.x * uy + h.y * ux
                a0 = min(a0, a); a1 = max(a1, a); b0 = min(b0, b); b1 = max(b1, b)
            }
            val area = (a1 - a0) * (b1 - b0)
            if (area < bestArea) {
                bestArea = area
                best = Rect(ux, uy, a0, a1, b0, b1)
            }
        }
        return best
    }
}
