package com.didyme.touche.scan

import kotlin.math.max
import kotlin.math.min

/** Un mot reconnu. [index] est sa place dans l'ordre de lecture de toute l'image. */
data class Word(val index: Int, val text: String, val quad: Quad, val line: Int, val block: Int)

/** Une ligne : les mots [firstWord]..[lastWord], contigus dans l'ordre de lecture. */
data class Line(val index: Int, val block: Int, val firstWord: Int, val lastWord: Int, val quad: Quad)

/** Une plage de mots, bornes incluses, toujours `start <= end`. */
data class Selection(val start: Int, val end: Int) {
    init {
        require(start <= end) { "sélection à l'envers : $start > $end" }
    }

    val count get() = end - start + 1

    operator fun contains(word: Int) = word in start..end

    companion object {
        /** Entre deux mots dans n'importe quel ordre : c'est ce que produit une poignée qui en croise une autre. */
        fun between(a: Int, b: Int) = Selection(min(a, b), max(a, b))
    }
}

/**
 * Le texte d'une image, mis à plat dans l'ordre de lecture : blocs → lignes → mots.
 *
 * Toute la sélection au doigt se ramène à des indices dans [words] : une sélection est
 * une plage `start..end`, qu'elle traverse des lignes ou des blocs. C'est ce qui permet
 * à une poignée de glisser d'un paragraphe à l'autre comme sur une page web.
 */
class TextLayout(
    val imageWidth: Int,
    val imageHeight: Int,
    val words: List<Word>,
    val lines: List<Line>,
    /** Code de langue par bloc quand ML Kit en reconnaît une (`fr`, `en`…), sinon `null`. */
    val blockLanguages: List<String?> = emptyList(),
) {
    val isEmpty get() = words.isEmpty()
    val all get() = if (isEmpty) null else Selection(0, words.lastIndex)
    val blockCount get() = if (isEmpty) 0 else words.last().block + 1

    /**
     * Le mot sous le doigt, ou le plus proche à moins de [slop] pixels d'image.
     * Sert à l'appui long et au double tap : hors de toute zone de texte, rien.
     */
    fun wordAt(p: Pt, slop: Float): Word? {
        var best: Word? = null
        var bestD = Float.MAX_VALUE
        for (w in words) {
            val d = w.quad.distanceTo(p)
            if (d < bestD) {
                bestD = d
                best = w
            }
        }
        return best?.takeIf { bestD <= slop }
    }

    /**
     * Le mot visé par une poignée qu'on fait glisser : jamais `null` dès qu'il y a du texte.
     *
     * D'abord la ligne la plus proche au sens de [Quad.readingDistanceTo], puis le mot le
     * plus proche **dans cette ligne**.
     * Chercher directement le mot le plus proche ferait sauter la poignée vers la ligne
     * voisine quand le doigt passe dans un interligne à côté d'un mot court.
     */
    fun nearestWord(p: Pt): Word? {
        val line = lines.minByOrNull { it.quad.readingDistanceTo(p) } ?: return null
        return (line.firstWord..line.lastWord).map { words[it] }.minBy { it.quad.distanceTo(p) }
    }

    fun lineSelection(word: Int): Selection = lines[words[word].line].let { Selection(it.firstWord, it.lastWord) }

    fun blockSelection(word: Int): Selection {
        val b = words[word].block
        val first = words.indexOfFirst { it.block == b }
        val last = words.indexOfLast { it.block == b }
        return Selection(first, last)
    }

    /**
     * Les zones à surligner : une par ligne touchée, du bord gauche du premier mot
     * sélectionné au bord droit du dernier. Un seul aplat par ligne plutôt qu'un par
     * mot, pour que les espaces entre mots soient surlignés eux aussi.
     */
    fun highlight(sel: Selection): List<Quad> {
        val out = ArrayList<Quad>()
        for (l in lines) {
            if (l.lastWord < sel.start || l.firstWord > sel.end) continue
            val a = max(l.firstWord, sel.start)
            val b = min(l.lastWord, sel.end)
            out += Quad.span(words[a].quad, words[b].quad)
        }
        return out
    }

    /**
     * Le texte de la sélection, prêt à coller.
     *
     * - mots d'une même ligne : une espace ;
     * - changement de ligne dans un bloc : un retour à la ligne, ou une espace si
     *   [joinLines] — la page imprimée coupe les phrases, pas le lecteur. Un mot coupé
     *   en fin de ligne (« dor- / mant ») est alors recollé ;
     * - changement de bloc : une ligne vide si [joinLines], sinon un retour à la ligne.
     */
    fun text(sel: Selection, joinLines: Boolean): String {
        val sb = StringBuilder()
        for (i in sel.start..sel.end) {
            val w = words[i]
            if (i > sel.start) {
                val prev = words[i - 1]
                when {
                    prev.line == w.line -> sb.append(' ')
                    prev.block == w.block && joinLines ->
                        if (isHyphenBreak(prev.text, w.text)) sb.setLength(sb.length - 1) else sb.append(' ')
                    prev.block == w.block -> sb.append('\n')
                    joinLines -> sb.append("\n\n")
                    else -> sb.append('\n')
                }
            }
            sb.append(w.text)
        }
        return sb.toString()
    }

    fun text(joinLines: Boolean): String = all?.let { text(it, joinLines) } ?: ""

    companion object {
        private val HYPHENS = charArrayOf('-', '‐', '¬')

        /**
         * Un tiret en fin de ligne suivi d'une minuscule : c'est une césure, pas un mot
         * composé. On se trompe sur « demi- / heure » coupé pile au trait d'union, mais
         * dans un texte justifié les césures syllabiques sont de loin les plus fréquentes.
         */
        internal fun isHyphenBreak(prev: String, next: String): Boolean =
            prev.length > 1 && prev.last() in HYPHENS && prev[prev.length - 2].isLetter() &&
                next.firstOrNull()?.isLowerCase() == true

        val EMPTY = TextLayout(0, 0, emptyList(), emptyList())
    }
}

/**
 * Construit un [TextLayout] à partir de blocs → lignes → mots (texte + cadre).
 * Indépendant de ML Kit, pour que les tests puissent décrire une page à la main.
 */
class TextLayoutBuilder(private val width: Int, private val height: Int) {
    private val words = ArrayList<Word>()
    private val lines = ArrayList<Line>()
    private val languages = ArrayList<String?>()
    private var block = -1

    fun block(language: String? = null) = apply {
        block++
        languages += language
    }

    fun line(vararg ws: Pair<String, Quad>) = apply {
        if (ws.isEmpty()) return@apply
        if (block < 0) block()
        val first = words.size
        for ((t, q) in ws) words += Word(words.size, t, q, lines.size, block)
        lines += Line(lines.size, block, first, words.lastIndex, Quad.span(words[first].quad, words.last().quad))
    }

    /**
     * Ajoute un bloc dont les lignes viennent d'un moteur dans un ordre douteux.
     *
     * ML Kit découpe parfois une ligne justifiée très espacée en plusieurs « lignes »
     * rendues dans le désordre (« qu'il sommeil chercher le de était temps »). On
     * reconstruit donc l'ordre de lecture à partir de la géométrie seule : les
     * fragments posés sur la même ligne visuelle sont fusionnés, puis les mots triés
     * le long du sens du texte — calculé sur le bloc, donc juste sur une page penchée.
     */
    fun reflowedBlock(fragments: List<List<Pair<String, Quad>>>, language: String? = null) = apply {
        val all = fragments.flatten()
        if (all.isEmpty()) return@apply
        block(language)
        for (line in reflow(fragments)) line(*line.toTypedArray())
    }

    fun build() = TextLayout(width, height, words.toList(), lines.toList(), languages.toList())

    companion object {
        /** Les lignes visuelles d'un bloc, de haut en bas, chacune de gauche à droite. */
        fun reflow(fragments: List<List<Pair<String, Quad>>>): List<List<Pair<String, Quad>>> {
            val words = fragments.flatten()
            if (words.isEmpty()) return emptyList()
            // Sens du texte : somme des bords supérieurs, pondérée par leur longueur.
            var dx = 0f
            var dy = 0f
            for ((_, q) in words) {
                dx += q.tr.x - q.tl.x
                dy += q.tr.y - q.tl.y
            }
            val len = kotlin.math.hypot(dx, dy)
            val ux = if (len == 0f) 1f else dx / len
            val uy = if (len == 0f) 0f else dy / len
            fun along(p: Pt) = p.x * ux + p.y * uy
            fun across(p: Pt) = -p.x * uy + p.y * ux

            val heights = words.map { it.second.height }.sorted()
            val tolerance = heights[heights.size / 2] * 0.5f

            val rows = ArrayList<MutableList<Pair<String, Quad>>>()
            val rowAcross = ArrayList<Float>()
            for (w in words.sortedBy { across(it.second.center) }) {
                val a = across(w.second.center)
                val last = rows.lastIndex
                if (last >= 0 && a - rowAcross[last] <= tolerance) {
                    rows[last] += w
                    rowAcross[last] = rows[last].map { across(it.second.center) }.average().toFloat()
                } else {
                    rows += mutableListOf(w)
                    rowAcross += a
                }
            }
            return rows.map { r -> r.sortedBy { along(it.second.center) } }
        }
    }
}
