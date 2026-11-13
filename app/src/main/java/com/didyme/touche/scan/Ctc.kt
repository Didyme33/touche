package com.didyme.touche.scan


/**
 * Décodage CTC glouton : à chaque pas de temps la classe la plus probable, on fusionne
 * les répétitions, on retire le « blanc » (classe 0).
 *
 * On garde aussi **le pas de temps de chaque caractère** : le modèle lit la ligne de
 * gauche à droite, un pas = une tranche verticale fixe de l'entrée. C'est ce qui permet
 * de retrouver où est chaque mot sur l'image — PaddleOCR ne rend que des lignes, et la
 * sélection au doigt a besoin de mots.
 */
class Ctc(private val charset: List<String>) {

    data class Decoded(val text: String, val steps: IntArray, val confidence: Float)

    /** @param logits T×C, ligne par ligne */
    fun decode(logits: FloatArray, t: Int, c: Int): Decoded {
        require(c == charset.size) { "le modèle rend $c classes, le dictionnaire en décrit ${charset.size}" }
        val sb = StringBuilder()
        val steps = ArrayList<Int>()
        var prev = 0
        var confSum = 0f
        for (i in 0 until t) {
            var best = 0
            var bestV = logits[i * c]
            for (j in 1 until c) {
                val v = logits[i * c + j]
                if (v > bestV) { bestV = v; best = j }
            }
            if (best != 0 && best != prev) {
                sb.append(charset[best])
                steps += i
                confSum += bestV
            }
            prev = best
        }
        return Decoded(sb.toString(), steps.toIntArray(), if (steps.isEmpty()) 0f else confSum / steps.size)
    }

    companion object {
        /**
         * Le dictionnaire de PaddleOCR : un caractère par ligne. Le modèle ajoute le blanc
         * en tête et l'espace en fin.
         */
        fun charsetOf(dictText: String): List<String> {
            val lines = dictText.split('\n').let { if (it.lastOrNull() == "") it.dropLast(1) else it }
            return listOf("") + lines + listOf(" ")
        }

        /**
         * Découpe une ligne reconnue en mots, chacun avec son cadre.
         *
         * @param line le quadrilatère de la ligne dans l'image
         * @param stepPx largeur d'un pas de temps dans l'entrée du modèle (640 / T)
         * @param cropW largeur utile de la ligne dans l'entrée (le reste est du remplissage)
         */
        fun words(d: Decoded, line: Quad, stepPx: Float, cropW: Int): List<Pair<String, Quad>> {
            val out = ArrayList<Pair<String, Quad>>()
            var i = 0
            val text = d.text
            while (i < text.length) {
                if (text[i] == ' ') { i++; continue }
                var j = i
                while (j < text.length && text[j] != ' ') j++
                // Un caractère « s'allume » au pas où le modèle le voit le mieux, à peu près
                // en son milieu : le mot s'étend d'un demi-pas avant le premier à un pas et
                // demi après le dernier.
                val x0 = ((d.steps[i] - 0.5f) * stepPx).coerceIn(0f, cropW.toFloat())
                val x1 = ((d.steps[j - 1] + 1.5f) * stepPx).coerceIn(0f, cropW.toFloat())
                out += text.substring(i, j) to sub(line, x0 / cropW, x1 / cropW)
                i = j
            }
            return out
        }

        /** La portion de [q] entre les fractions [f0] et [f1] de sa longueur. */
        fun sub(q: Quad, f0: Float, f1: Float): Quad {
            fun lerp(a: Pt, b: Pt, f: Float) = Pt(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
            return Quad(lerp(q.tl, q.tr, f0), lerp(q.tl, q.tr, f1), lerp(q.bl, q.br, f1), lerp(q.bl, q.br, f0))
        }
    }
}
