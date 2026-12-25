package com.didyme.touche.predict

import kotlin.math.ln

/**
 * Reconnaît la langue d'un texte entier parmi 13, pour l'Aide IA : Gemma répond volontiers en français à une consigne
 * en français, il faut lui nommer la langue du texte. Repris de Glyphe : classifieur bayésien naïf sur les n-grammes de
 * lettres (1 à 3), 3000 par langue, comptés sur les phrases d'entraînement de FLEURS (`assets/langid.txt`).
 */
class TextLanguage(profiles: String) {
    private class Profile(val counts: HashMap<String, Int>, val total: Double)

    private val profiles: Map<String, Profile> = buildMap {
        var lang: String? = null
        var counts = HashMap<String, Int>()
        var total = 0.0
        fun close() { lang?.let { put(it, Profile(counts, total)) } }
        for (line in profiles.lineSequence()) {
            if (line.isEmpty()) continue
            val tab = line.lastIndexOf('\t')
            if (line[0] == '@') { close(); lang = line.substring(1, tab); counts = HashMap(); total = line.substring(tab + 1).toDouble() }
            else counts[line.substring(0, tab)] = line.substring(tab + 1).toInt()
        }
        close()
    }

    val langs: Set<String> get() = profiles.keys

    /**
     * La langue de [text]. Un texte assez long se reconnaît à ses lettres ; un mot ou deux, à ses
     * mots outils d'abord. `null` : rien à reconnaître (pas de lettres).
     */
    fun guess(text: String): String? {
        // Une longue sélection n'a pas besoin d'être lue en entier.
        val t = text.take(4000)
        if (isChinese(t)) return "zh"
        val scores = scores(t)
        val best = scores.maxByOrNull { it.value } ?: return null
        val second = scores.filterKeys { it != best.key }.values.maxOrNull() ?: return best.key
        val clear = t.count { it.isLetter() } >= MIN_LETTERS && best.value - second >= CLEAR
        return if (clear) best.key else byWords(t) ?: best.key
    }

    /** Log-vraisemblance par n-gramme de chaque langue ; vide sans lettres. */
    private fun scores(text: String): Map<String, Double> {
        val gs = grams(text)
        if (gs.isEmpty()) return emptyMap()
        return profiles.mapValues { (_, p) -> gs.sumOf { ln(((p.counts[it] ?: 0) + 0.5) / p.total) } / gs.size }
    }

    companion object {
        private const val MIN_LETTERS = 8
        /** Écart entre les deux premières langues en dessous duquel les mots outils ont leur mot à dire. */
        private const val CLEAR = 0.1

        /** Les n-grammes d'un texte. */
        fun grams(text: String): List<String> {
            val sb = StringBuilder(" ")
            for (c in text.lowercase()) {
                if (c.isLetter() || c == '\'') sb.append(c) else if (sb.last() != ' ') sb.append(' ')
            }
            if (sb.last() != ' ') sb.append(' ')
            if (sb.length <= 1) return emptyList()
            val t = sb.toString()
            val out = ArrayList<String>(t.length * 3)
            for (n in 1..3) for (i in 0..t.length - n) t.substring(i, i + n).let { if (it.isNotBlank()) out += it }
            return out
        }

        /** Assez de sinogrammes, et pas de kana (japonais). */
        private fun isChinese(text: String): Boolean {
            if (text.any { it in '\u3040'..'\u30ff' }) return false
            return text.count { it in '\u4e00'..'\u9fff' } * 2 > text.count { it.isLetter() }
        }

        private val STOP: Map<String, Set<String>> = mapOf(
            "fr" to "le la les un une des du de et est sont pas pour dans sur avec ce cette qui que ne au aux il elle nous vous ils en mais ou où plus par se son sa ses leur je tu y été être avoir fait très tout".words(),
            "en" to "the a an and is are was were be been of to in on for with that this it not you he she we they at by from or but have has had will would can there their which what all if do does your our".words(),
            "es" to "el la los las un una unos y es son no para en con por que del al se lo su sus como más pero está están muy ya también hay este esta usted ser fue sin sobre".words(),
            "de" to "der die das und ist sind nicht ein eine einen mit für auf den dem des zu im in von es sie wir ich auch sich bei aus nach wie oder aber noch nur wird werden kann über".words(),
            "it" to "il lo la gli le un una e è sono non per con di del della che si da in al alla dei delle questo questa come più ma anche ha hanno essere molto sul nel".words(),
            "pt" to "o a os as um uma e é são não para com de do da dos das que em no na por se mais mas como ao seu sua também foi muito pelo pela isso este esta".words(),
            "nl" to "de het een en is zijn niet van voor met op in te dat die er dit ook aan als bij maar om naar of uit wat wordt worden kan je we hij zij ze ik".words(),
            "pl" to "i w na z do nie jest to się że jak ale o od po dla są czy tak co przez jego jej już tylko może być był było oraz który która które".words(),
            "cs" to "a v na je se že s z do to jsou není jak ale o od po pro by jsem jeho její už jen může být byl bylo který která které také tak aby nebo".words(),
            "sk" to "a v na je sa si že s z zo do to sú nie ako ale o od po pre pri by som jeho jej už len môže byť bol bola bolo ktorý ktorá ktoré tiež tak aby alebo".words(),
        )

        /** Lettres propres à une langue (ou presque) : un indice fort même sur deux ou trois mots. */
        private val LETTERS: Map<Char, String> = buildMap {
            "çœ".forEach { put(it, "fr") }
            "ñ¿¡".forEach { put(it, "es") }
            "ß".forEach { put(it, "de") }
            "ãõ".forEach { put(it, "pt") }
            "łąęśźżń".forEach { put(it, "pl") }
            "řěů".forEach { put(it, "cs") }
            "ľĺŕ".forEach { put(it, "sk") }
        }

        /** Un mot ou deux : ses mots outils (un mot commun à plusieurs langues compte moins) et ses lettres propres. */
        private fun byWords(text: String): String? {
            val score = HashMap<String, Float>()
            for (t in text.lowercase().split(Regex("[^\\p{L}]+"))) {
                val hits = STOP.filterValues { t in it }.keys
                for (l in hits) score[l] = (score[l] ?: 0f) + 1f / hits.size
            }
            for (c in text.lowercase()) LETTERS[c]?.let { score[it] = (score[it] ?: 0f) + 1.5f }
            return score.maxByOrNull { it.value }?.takeIf { it.value >= 1f }?.key
        }

        private fun String.words() = split(' ').filter { it.isNotEmpty() }.toSet()
    }
}
