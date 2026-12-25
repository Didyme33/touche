package com.didyme.touche.moteurs

/**
 * La ponctuation dictée : « bonjour virgule » devient « bonjour, ». Les moteurs écrivent ces mots tels
 * qu'ils les entendent, avec souvent leur propre ponctuation autour (« Paul Virgule, je », « demain point. »).
 * Le mot reste un mot quand la phrase en parle : « il manque une virgule », « faire le point ». Dans le
 * doute, on ne touche à rien. Français seulement.
 */
object Spoken {
    /** Après l'un de ces mots, « virgule » et « point » sont des noms. */
    private val nouns = ("un une le la les ce cet cette ces de du des au aux à en par sur sous sans avec chaque aucun aucune quel quelle quels quelles " +
        "mon ma mes ton ta tes son sa ses notre nos votre vos leur leurs et ou mot moindre rond west check mme").split(' ').toSet()
    /** Ceux-là seulement s'ils suivent un tel mot ou ouvrent la phrase : « un bon point », mais « c'est bon virgule ». */
    private val adjectives = ("tel telle certain certaine autre même seul seule petit petite gros grosse grand grande bon bonne mauvais premier première second seconde " +
        "dernier dernière nouveau nouvelle simple double triple demi excellent fameux tout haut a").split(' ').toSet()
    private val negations = setOf("pas", "plus", "jamais", "rien", "que", "personne", "aucun", "aucune")
    private val ordinal = Regex("\\p{L}+ième|\\d+(er|re|e|ème)")
    private val numbers = ("zéro un une deux trois quatre cinq six sept huit neuf dix onze douze treize quatorze quinze seize vingt trente quarante cinquante soixante cent cents mille").split(' ').toSet()
    /** Petits mots qui ne prennent pas de majuscule après une virgule ; les autres peuvent être des noms propres. */
    private val small = ("je tu il elle on nous vous ils elles le la les un une des du de et ou mais donc or car puis ensuite alors ce cette ces cet mon ma mes ton ta tes son sa ses " +
        "notre nos votre vos leur leurs si que qui quand comme pour avec sans dans sur en à a au aux y ne pas plus merci oui non bon moi toi lui est par chez").split(' ').toSet()
    private val starts = "je tu il elle on nous vous ils elles c'est ça mais donc alors ensuite puis merci".split(' ').toSet()
    private val opens = Regex("ouvr(e|ez|ir|é|ait|ant)")
    private val closes = Regex("ferm(e|ez|er|é|ée|és|ées|ait)")
    private const val ENDS = ".,;:?!…"

    private class Word(val text: String) {
        val core = text.lowercase().replace('’', '\'').trim { !it.isLetterOrDigit() }
        val tail = text.takeLastWhile { it in ENDS }
        val capital = text.firstOrNull { it.isLetterOrDigit() }?.isUpperCase() == true
        val number get() = core in numbers || core.firstOrNull()?.isDigit() == true
    }

    /** Un signe dicté : [size] mots remplacés par [sign]. */
    private class Mark(val sign: String, val size: Int, val tail: String = "")

    /** [live] : texte provisoire ; un signe tout au début attend la relecture, qui le collera à la phrase d'avant. */
    fun punctuate(raw: String, lang: String, live: Boolean = false): String {
        val text = raw.replace("<unk>", "").trim()
        if (lang != "fr") return text
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.map(::Word)
        val pairs = pairs(words)
        val out = StringBuilder()
        var found = false
        var i = 0
        /** Le dernier signe écrit, tant qu'aucun mot ne l'a suivi. */
        var last: String? = null
        while (i < words.size) {
            val m = (pairs[i] ?: mark(words, i, last != null)).takeUnless { live && i == 0 }
            if (m == null) {
                val w = words[i++].text
                if (out.isNotEmpty() && out.last() != '\n' && out.last() != '(') out.append(' ')
                out.append(when (last) {
                    ".", "?", "!", "\n" -> w.replaceFirstChar { it.uppercase() }
                    ",", ";", ":", "(" -> afterComma(w)
                    else -> w
                })
                last = null
                continue
            }
            found = true
            // La ponctuation que le moteur avait mise juste avant laisse la place à celle qui est dictée.
            if (m.sign !in "(«") while (out.isNotEmpty() && (out.last() == ' ' || last == null && m.sign != "\n" && out.last() in ",.;:" && !out.endsWith("etc."))) out.setLength(out.length - 1)
            when (m.sign) {
                "?", "!" -> { if (last != "?" && last != "!") out.append(' '); out.append(m.sign) }
                ";", ":", "»" -> out.append(' ').append(m.sign)
                "(", "«" -> { if (out.isNotEmpty() && out.last() != '\n') out.append(' '); out.append(m.sign) }
                else -> out.append(m.sign)
            }
            out.append(m.tail)
            last = if (m.sign == ")" || m.sign == "»") null else m.sign
            i += m.size
        }
        return if (found) out.toString() else text
    }

    /** « ouvrez la parenthèse … fermez la parenthèse » : seulement si les deux y sont, dans l'ordre. */
    private fun pairs(w: List<Word>): Map<Int, Mark> {
        val marks = HashMap<Int, Mark>()
        fun at(i: Int, verb: Regex, noun: Regex): Int {
            if (!verb.matches(w[i].core) || i > 0 && w[i - 1].core in setOf("de", "d'", "pas", "à", "faut", "pour", "je", "tu", "il", "elle", "on")) return 0
            val j = if (w.getOrNull(i + 1)?.core == "et") i + 2 else i + 1
            return if (w.getOrNull(j)?.core in setOf("la", "les", "une", "des") && w.getOrNull(j + 1)?.let { noun.matches(it.core) } == true) j + 2 - i else 0
        }
        for ((noun, signs) in listOf(Regex("parenthèses?") to "()", Regex("guillemets?") to "«»")) {
            var open = -1
            for (i in w.indices) {
                if (open < 0) { if (at(i, opens, noun) > 0) open = i }
                else {
                    val n = at(i, closes, noun)
                    if (n > 0) {
                        marks[open] = Mark(signs.take(1), at(open, opens, noun))
                        marks[i] = Mark(signs.drop(1), n, w[i + n - 1].tail)
                        open = -1
                    }
                }
            }
        }
        return marks
    }

    private fun mark(w: List<Word>, i: Int, afterMark: Boolean): Mark? {
        fun core(k: Int) = w.getOrNull(i + k)?.core
        val prev = w.getOrNull(i - 1)
        /** Le mot d'avant appelle un nom (« une virgule ») ; pas s'il finit une phrase. */
        val c0 = core(0)
        val noun = !afterMark && prev != null && prev.tail.isEmpty() && (prev.core.substringAfter('\'') in nouns ||
            prev.core in adjectives && (i == 1 || w[i - 2].tail.isNotEmpty() || w[i - 2].core.substringAfter('\'') in nouns + adjectives + "plus") || c0 == "point" && prev.core == "1" || prev.number && c0 != "virgule" && c0 != "point" || ordinal.matches(prev.core))
        val c = c0
        if (c == "à" && core(1) == "la" && core(2) == "ligne") {
            val next = w.getOrNull(i + 3)
            val said = i == 0 && (next == null || w[2].tail.isNotEmpty()) || afterMark || prev != null && prev.tail.isNotEmpty()
            return if (said && next?.core !in setOf("suivante", "de", "du", "des", "directe") && next?.number != true) Mark("\n", 3) else null
        }
        if (c == "deux-points" || c == "deux" && core(1) == "points" && (line(w, i + 2) || opens.matches(core(2) ?: "")))
            return if (noun) null else Mark(":", if (c == "deux") 2 else 1)
        if (noun) return null
        if (c == "point-virgule") return Mark(";", 1)
        if (c == "virgule" || c == "virgules") {
            // « trois virgule cinq » est un nombre.
            return if (prev?.number == true && w.getOrNull(i + 1)?.number == true && !afterMark) null else Mark(",", 1)
        }
        if (c != "point" && c != "points") return null
        when (core(1)) {
            "virgule", "virgules" -> return Mark(";", 2)
            "d'interrogation" -> return Mark("?", 2)
            "d'exclamation" -> return Mark("!", 2)
            "de" -> return if (core(2) == "suspension" || core(2) == "suspensions") Mark("…", 3) else null
        }
        if (c == "points") return null
        // « point » seul est un mot courant : il faut une fin de phrase.
        val next = w.getOrNull(i + 1)
        if (next?.core == "barre" || '?' in w[i].tail || negated(w, i)) return null
        val end = next == null || w[i].tail.isNotEmpty() || next.capital && !w[i].capital || next.core in starts || next.core.startsWith("j'") || line(w, i + 1)
        // En tête (« Point. Tu viens ? », dit après une pause), la majuscule d'après ne suffit pas : « Point Alpha ».
        return if (end && (i > 0 || next == null || w[i].tail.isNotEmpty() || next.core in starts)) Mark(".", 1) else null
    }

    /** « Je ne mens point » : la vieille négation, si rien d'autre ne nie déjà. */
    private fun negated(w: List<Word>, i: Int): Boolean {
        val part = w.subList(0, i).takeLastWhile { it.tail.isEmpty() }.map { it.core }
        return part.any { it == "ne" || it.startsWith("n'") } && part.none { it.substringAfter('\'') in negations }
    }

    private fun line(w: List<Word>, i: Int) = w.getOrNull(i)?.core == "à" && w.getOrNull(i + 1)?.core == "la" && w.getOrNull(i + 2)?.core == "ligne"

    private fun afterComma(word: String): String {
        val c = word.lowercase().replace('’', '\'').trim { !it.isLetterOrDigit() }
        return if (c in small || c.length > 2 && c[1] == '\'' || c.startsWith("qu'")) word.replaceFirstChar { it.lowercase() } else word
    }

    /**
     * Pose [text] après [before], ce que le champ contient déjà : combien de caractères effacer, puis quoi écrire.
     * Une virgule dite après une pause se colle au dernier mot, à la place du point que la dictée venait
     * d'y mettre ([ownDot]), mais pas dans le texte provisoire ([live]) ; après une virgule, la phrase suivante ne reprend pas de majuscule.
     */
    fun join(before: String, text: String, ownDot: Boolean, lang: String, live: Boolean = false): Pair<Int, String> {
        if (text.isEmpty()) return 0 to ""
        val t = text.trimStart(' ').ifEmpty { return 0 to "" }
        if (lang == "fr" && !live && t[0] in ENDS) {
            val kept = before.trimEnd(' ').let { if (ownDot && it.endsWith('.')) it.dropLast(1) else it }
            return before.length - kept.length to if (t[0] in ".,…" || kept.isEmpty()) t else " $t"
        }
        val lead = if (before.isEmpty() || before.last().isWhitespace() || t[0] == '\n') "" else " "
        return 0 to lead + if (lang == "fr" && before.trimEnd().lastOrNull() in listOf(',', ';')) t.split(' ', limit = 2).let { (listOf(afterComma(it[0])) + it.drop(1)).joinToString(" ") } else t
    }
}
