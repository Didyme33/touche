package com.didyme.touche.scan

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Regroupe des lignes isolées en blocs (paragraphes, colonnes), dans l'ordre de lecture.
 *
 * Un moteur comme PaddleOCR ne rend que des lignes, sans structure. Deux lignes vont dans
 * le même bloc si elles sont **l'une sous l'autre, serrées et en regard** (elles se
 * chevauchent le long du texte), ou **côte à côte sur la même ligne visuelle, séparées
 * par un blanc modeste**. Une gouttière de colonnes, plus large, sépare donc deux blocs.
 *
 * Tout est mesuré dans le repère du texte (sens de lecture estimé sur toute la page),
 * pour qu'une page photographiée penchée se range comme une page droite.
 */
object Blocks {
    /**
     * Interligne maximal entre deux lignes d'un même paragraphe, en hauteurs de ligne.
     * Les cadres de DBNet sont dilatés : deux lignes d'un paragraphe se touchent presque,
     * et l'espace entre deux paragraphes d'un livre (≈ 0,5 hauteur de cadre) doit les séparer.
     */
    const val MAX_LINE_GAP = 0.35f

    /** Blanc maximal entre deux fragments d'une même ligne, en hauteurs de ligne. */
    const val MAX_WORD_GAP = 1.5f

    fun group(lines: List<List<Pair<String, Quad>>>): List<List<List<Pair<String, Quad>>>> {
        val ls = lines.filter { it.isNotEmpty() }
        if (ls.isEmpty()) return emptyList()

        var dx = 0f
        var dy = 0f
        for (l in ls) for ((_, q) in l) { dx += q.tr.x - q.tl.x; dy += q.tr.y - q.tl.y }
        val len = hypot(dx, dy)
        val ux = if (len == 0f) 1f else dx / len
        val uy = if (len == 0f) 0f else dy / len
        fun along(p: Pt) = p.x * ux + p.y * uy
        fun across(p: Pt) = -p.x * uy + p.y * ux

        class Box(val a0: Float, val a1: Float, val b0: Float, val b1: Float) {
            val h get() = b1 - b0
        }
        val boxes = ls.map { l ->
            val pts = l.flatMap { it.second.corners }
            Box(pts.minOf { along(it) }, pts.maxOf { along(it) }, pts.minOf { across(it) }, pts.maxOf { across(it) })
        }

        val parent = IntArray(ls.size) { it }
        fun find(i: Int): Int { var r = i; while (parent[r] != r) r = parent[r]; parent[i] = r; return r }
        fun union(a: Int, b: Int) { parent[find(a)] = find(b) }

        for (i in boxes.indices) for (j in i + 1 until boxes.size) {
            val a = boxes[i]
            val b = boxes[j]
            val h = min(a.h, b.h)
            val alongOverlap = min(a.a1, b.a1) - max(a.a0, b.a0)
            val acrossOverlap = min(a.b1, b.b1) - max(a.b0, b.b0)
            val sameRow = acrossOverlap > 0.5f * h
            val stacked = alongOverlap > 0 && -acrossOverlap < MAX_LINE_GAP * h
            val adjacent = sameRow && -alongOverlap < MAX_WORD_GAP * h
            if (stacked || adjacent) union(i, j)
        }

        val groups = ls.indices.groupBy { find(it) }.values.toList()
        class Span(val g: List<Int>) {
            val a0 = g.minOf { boxes[it].a0 }
            val b0 = g.minOf { boxes[it].b0 }
            val b1 = g.maxOf { boxes[it].b1 }
        }
        // Ordre des blocs : de haut en bas, sauf deux blocs côte à côte (ils se chevauchent
        // sur plus de la moitié de la hauteur du plus petit), qui se lisent de gauche à
        // droite — deux colonnes, ou un titre et son numéro de page.
        val order = groups.map { Span(it) }.sortedBy { it.b0 }.toMutableList()
        var swapped = true
        while (swapped) {
            swapped = false
            for (i in 0 until order.size - 1) {
                val x = order[i]
                val y = order[i + 1]
                val overlap = min(x.b1, y.b1) - max(x.b0, y.b0)
                if (overlap > 0.5f * min(x.b1 - x.b0, y.b1 - y.b0) && y.a0 < x.a0) {
                    order[i] = y
                    order[i + 1] = x
                    swapped = true
                }
            }
        }
        return order.map { it.g }
            .map { g -> TextLayoutBuilder.reflow(g.map { ls[it] }) }
    }
}
