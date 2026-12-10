package com.didyme.touche.predict

import java.util.PriorityQueue
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Centres des touches de lettres. Distances mesurées en largeurs de touche à l'horizontale et en
 * hauteurs de rangée à la verticale : une touche est plus haute que large, et la touche du dessus
 * est aussi voisine que celle d'à côté.
 */
class Proximity(val chars: CharArray, val xs: FloatArray, val ys: FloatArray, val keyWidth: Float, val rowHeight: Float = keyWidth) {
    private val idx = IntArray(128) { -1 }

    init {
        chars.forEachIndexed { i, c -> if (c.code < 128) idx[c.code] = i }
    }

    fun index(c: Char) = if (c.code < 128) idx[c.code] else -1

    /** Centre de la touche apostrophe (NaN : pas de touche) : le geste peut y passer (« d'appoint »). */
    var aposX = Float.NaN
    var aposY = Float.NaN
}

/** Le mot en cours de frappe : ses caractères et, pour chacun, l'endroit touché (NaN si inconnu). */
class Typed(capacity: Int = 64) {
    private val sb = StringBuilder()
    private var xs = FloatArray(capacity)
    private var ys = FloatArray(capacity)

    val length get() = sb.length
    fun isEmpty() = sb.isEmpty()
    fun isNotEmpty() = sb.isNotEmpty()
    fun x(i: Int) = xs[i]
    fun y(i: Int) = ys[i]
    operator fun get(i: Int) = sb[i]

    fun add(text: CharSequence, x: Float = Float.NaN, y: Float = Float.NaN) {
        for (c in text) {
            if (sb.length == xs.size) { xs = xs.copyOf(xs.size * 2); ys = ys.copyOf(ys.size * 2) }
            xs[sb.length] = x
            ys[sb.length] = y
            sb.append(c)
        }
    }

    fun removeLast() { if (sb.isNotEmpty()) sb.setLength(sb.length - 1) }
    fun clear() = sb.setLength(0)
    fun set(word: CharSequence) { clear(); add(word) }

    fun copy(): Typed {
        val t = Typed(max(8, xs.size))
        t.sb.append(sb)
        xs.copyInto(t.xs); ys.copyInto(t.ys)
        return t
    }

    override fun toString() = sb.toString()
}

/** Ce qui précède le mot : le mot d'avant, et si l'on est en début de phrase. */
data class Context(val prev: String?, val sentenceStart: Boolean)

class Candidate(
    val text: String,
    /** Score total, en nats : plus petit = plus probable. */
    val total: Float,
    /** Part due à la frappe (touches voisines, lettres en trop ou manquantes). */
    val match: Float,
    /** Le mot prolonge ce qui est tapé (complétion), au lieu de le corriger. */
    val completion: Boolean,
    val offensive: Boolean,
)

class SuggestResult(
    val typed: String,
    /** Candidats triés, casse appliquée. */
    val candidates: List<Candidate>,
    /** Ce qui est tapé est déjà un mot connu. */
    val typedIsWord: Boolean,
    /** Mot qui remplacera la frappe à l'espace, ou null. */
    val autoCorrect: String?,
)

/**
 * La prédiction : à partir des dictionnaires (un par langue) et des mots appris, propose des
 * corrections et des complétions pour le mot en cours, et des mots suivants entre deux mots.
 *
 * Score d'un mot = coût de frappe + coût de langue (−ln p du mot sachant le précédent)
 * + coût de la langue du dictionnaire (on écrit plus souvent dans l'une que dans l'autre).
 */
class Suggest(internal val dicts: List<Dictionary>, val user: UserWords = UserWords()) {

    @Volatile var proximity: Proximity? = null

    /** La saisie gestuelle, sur les mêmes dictionnaires (fil des suggestions seulement). */
    val gestures by lazy { GestureDecoder(this) }

    /** Le dictionnaire d'une langue (« fr »), pour savoir si un texte est déjà dans cette langue. */
    fun dictionary(lang: String): Dictionary? = dicts.firstOrNull { it.lang == lang }

    /** Habitude de langue : nombre (lissé) de mots récents propres à chaque dictionnaire. */
    private val langWeight = FloatArray(dicts.size) { if (it == 0) 3f else 1f }

    fun langCost(i: Int): Float = -ln(langWeight[i] / langWeight.sum())

    /**
     * La même, avec ce que dit le mot d'avant : « un » est très courant en français et rare en
     * anglais, où ses suites viennent de bribes d'espagnol ou de sigles (« un Ted »). Chaque
     * dictionnaire paie l'écart de fréquence de ce mot avec celui où il est le plus courant.
     */
    fun langCosts(ctx: Context): FloatArray {
        val base = FloatArray(dicts.size) { langCost(it) }
        val prev = ctx.prev
        if (prev == null || ctx.sentenceStart || dicts.size < 2) return base
        val costs = FloatArray(dicts.size) { val i = dicts[it].find(prev); if (i < 0) CONTEXT_ABSENT else dicts[it].cost(i) }
        val best = costs.min()
        for (i in base.indices) base[i] += min(CONTEXT_MAX, CONTEXT_WEIGHT * (costs[i] - best))
        return base
    }

    // --- Mot en cours --------------------------------------------------------------------------

    /**
     * Un candidat brut : un mot d'un dictionnaire, pas encore décodé. On n'en décode que les
     * meilleurs, ce qui évite des centaines de chaînes par lettre tapée.
     */
    private class Raw(val dict: Int, val word: Int, val prefix: String, val total: Float, val match: Float, val completion: Boolean)

    /** Les [k] meilleurs scores vus, pour abandonner les branches sans espoir. */
    private class Threshold(k: Int) {
        private val top = FloatArray(k) { Float.POSITIVE_INFINITY }
        val value get() = top[top.size - 1]
        fun offer(v: Float) {
            if (v >= top[top.size - 1]) return
            var i = top.size - 1
            while (i > 0 && top[i - 1] > v) { top[i] = top[i - 1]; i-- }
            top[i] = v
        }
    }

    fun forWord(typed: Typed, ctx: Context, max: Int = 8): SuggestResult {
        val literal = typed.toString()
        if (literal.isEmpty()) return SuggestResult("", emptyList(), false, null)
        val keyed = keyTyped(typed)
        val raws = ArrayList<Raw>(256)
        val threshold = Threshold(KEEP)
        val lc = langCosts(ctx)

        dicts.forEachIndexed { di, d ->
            val prev = prevIndex(d, ctx)
            search(di, d, keyed, prev, lc[di], "", raws, threshold)
            // « l'ornithorynque » : on cherche aussi le mot après l'élision.
            if (d.lang == "fr") {
                val ap = literal.indexOf('\'')
                if (ap in 1..6 && ap < literal.length - 1 && literal.substring(0, ap).lowercase() in ELISIONS) {
                    val rest = Typed().also { r -> for (i in ap + 1 until typed.length) r.add(typed[i].toString(), typed.x(i), typed.y(i)) }
                    search(di, d, keyTyped(rest), -1, lc[di], literal.substring(0, ap + 1), raws, threshold)
                }
            }
        }

        val best = HashMap<String, Candidate>()
        fun offer(c: Candidate) {
            if (user.isBlocked(c.text)) return
            val k = c.text.lowercase()
            val old = best[k] ?: run { best[k] = c; return }
            // Un même mot trouvé comme complétion et comme correction (« bie » → « bien ») :
            // le meilleur score, et il reste une correction possible.
            val keep = if (c.total < old.total) c else old
            val fix = if (!c.completion) c else if (!old.completion) old else null
            best[k] = if (fix != null && keep.completion) Candidate(keep.text, keep.total, fix.match, false, keep.offensive) else keep
        }
        raws.sortBy { it.total }
        for (r in raws) {
            if (best.size >= DECODE) break
            val d = dicts[r.dict]
            val bare = d.word(r.word)
            // Pas d'élision devant une consonne (« l'faire »).
            if (r.prefix.isNotEmpty() && (bare.isEmpty() || bare[0].lowercaseChar() !in ELIDABLE)) continue
            val text = r.prefix + bare
            // Les mots que vous employez souvent montent un peu.
            val boost = user.boost(text)
            offer(Candidate(text, r.total - boost, r.match, r.completion, d.isOffensive(r.word)))
        }
        searchUser(keyed, ::offer)

        val sorted = best.values.sortedBy { it.total }
        // Une entrée en capitales ne fait pas un mot d'une frappe en minuscules de 2 lettres ou avec
        // apostrophe : « sr » n'est pas « Sr », ni « d'uk » « d'Uk ». « bob » reste « Bob ».
        val typedIsWord = sorted.any {
            it.match == 0f && !it.completion && it.text.equals(literal, ignoreCase = true) &&
                !(capitalOnly(it.text, literal) && (literal.length <= 2 || it.total > PROPER_WORD_MAX || literal.any { ch -> ch == '\'' || ch == '’' }))
        } ||
            user.isKnown(literal)
        // La correction se décide sur tous les candidats : le 2ᵉ mot peut être au-delà de [max].
        val cased = sorted.map {
            Candidate(applyCase(it.text, literal), it.total, it.match, it.completion, it.offensive)
        }
        var ac = autoCorrectOf(literal, cased, typedIsWord, ctx) ?: if (typedIsWord) null else splitAtSpace(typed, literal)
        var list = cased
        // Une faute que vous corrigez vous-même : son mot en tête de la barre ; corrigée deux fois
        // à la main, Touche la corrige seul. Une seule fois : pas d'autre correction par-dessus.
        val fix = if (typedIsWord) null else user.fixOf(literal)
        if (fix != null && !user.isBlocked(fix.first)) {
            val text = applyCase(fix.first, literal)
            val head = cased.firstOrNull()?.total ?: 0f
            list = listOf(Candidate(text, head - 0.01f, 0f, false, false)) + cased.filter { !it.text.equals(text, ignoreCase = true) }
            ac = if (fix.second >= FIX_AUTO) text else ac?.takeIf { it.equals(text, ignoreCase = true) }
        }
        if (ac != null && isRefused(literal, ac, typedIsWord)) ac = null
        return SuggestResult(literal, list.take(max), typedIsWord, ac)
    }

    // --- Ce que vos corrections apprennent ------------------------------------------------------

    /** Corrections défaites dans ce champ (« tapé\tcorrigé ») : plus faites d'office jusqu'au suivant. */
    private val refusedNow = HashSet<String>()

    /** Un autre champ : les refus de la saisie précédente ne comptent plus que s'ils sont répétés. */
    fun newField() = synchronized(refusedNow) { refusedNow.clear() }

    /**
     * La correction [typed] → [fixed] ne se fait pas d'elle-même : défaite dans ce champ, ou défaite
     * deux fois (trois si la frappe est un mot : « a » → « à » dépend de la phrase).
     */
    fun isRefused(typed: String, fixed: String, typedIsWord: Boolean): Boolean {
        val k = typed.lowercase() + '\t' + fixed.lowercase()
        if (synchronized(refusedNow) { k in refusedNow }) return true
        return user.refusals(typed, fixed) >= if (typedIsWord) REFUSE_MAX_WORD else REFUSE_MAX
    }

    /** ⌫ juste après la correction [typed] → [fixed]. [learn] : le champ permet d'apprendre. */
    fun refused(typed: String, fixed: String, learn: Boolean) {
        synchronized(refusedNow) { refusedNow += typed.lowercase() + '\t' + fixed.lowercase() }
        if (learn) user.refuse(typed, fixed)
    }

    /** [word] choisi dans la barre à la place de la frappe [typed]. */
    fun picked(typed: String, word: String) {
        if (!typed.equals(word, ignoreCase = true)) user.accept(typed, word)
    }

    /**
     * Un mot validé ([literal], devenu [auto] par la correction) a été effacé puis remplacé à la
     * main par [final]. Si c'était une faute de frappe, Touche retient le mot voulu ; si c'était
     * une correction, elle compte comme refusée. Le mot effacé ne compte plus comme un emploi.
     */
    fun fixedByHand(literal: String, auto: String, final: String) {
        if (' ' in literal || ' ' in final || ' ' in auto || literal.length < 2) return
        if (final.equals(auto, ignoreCase = true)) return
        user.retract(auto)
        if (!auto.equals(literal, ignoreCase = true)) user.refuse(literal, auto)
        // Retapé tel qu'avant la correction : c'est un refus, rien de plus.
        if (final.equals(literal, ignoreCase = true)) return
        // Un vrai mot remplacé par un autre : on a changé d'avis, ce n'est pas une faute.
        if (isKnownWord(literal) || isKnownWord(literal.lowercase())) return
        val lower = final.lowercase()
        val word = when {
            isKnownWord(lower) -> lower
            isKnownWord(final) -> final
            else -> return
        }
        val a = Dictionary.keyOf(literal.lowercase())
        val b = Dictionary.keyOf(lower)
        if (editDistance(a, b) > if (a.length <= 4) 1 else 2) return
        user.fixed(literal, word)
    }

    /**
     * « quebpense » → « que pense » : une lettre de la rangée du bas touchée par son bord inférieur
     * (le doigt visait l'espace juste dessous), entre deux mots connus.
     */
    private fun splitAtSpace(t: Typed, literal: String): String? {
        val p = proximity ?: return null
        if (literal.length < 4 || !literal.all { it.isLetter() }) return null
        val bottom = p.ys.max()
        for (i in 1 until literal.length - 1) {
            val k = p.index(literal[i].lowercaseChar())
            if (k < 0 || p.ys[k] < bottom - 1f || t.y(i).isNaN() || (t.y(i) - p.ys[k]) / p.rowHeight < SPLIT_DY) continue
            val left = literal.substring(0, i)
            val right = literal.substring(i + 1)
            if (isPlainWord(left) && isPlainWord(right)) return "$left $right"
        }
        return null
    }

    /** Un mot écrit ainsi dans un dictionnaire, ou appris (« nne » n'est pas « NNE »). */
    private fun isPlainWord(w: String) = user.isKnown(w) ||
        dicts.any { d -> d.find(w).let { it >= 0 && !capitalOnly(d.word(it), w) } }

    /**
     * « a vec » → « avec » : le mot d'avant et la frappe, recollés, font un mot courant alors que la
     * frappe seule n'en est pas un. C'est une espace tapée en trop au milieu du mot.
     */
    fun joined(prev: String, literal: String, missed: Char? = null): String? {
        if (prev.isEmpty() || literal.isEmpty() || !(prev + literal).all { it.isLetter() } || isPlainWord(literal)) return null
        val key = Dictionary.keyOf(prev + literal)
        // La lettre de la jonction tapée des deux côtés (« pharmacien nne ») : triplée, elle compte double.
        // Une seule lettre après l'espace (« Vas t ») : seulement avec la lettre que l'espace a prise.
        val plainKeys = if (literal.length < 2) emptyList() else listOf(key, key.replace(Regex("(.)\\1\\1"), "$1$1"))
        // L'espace touchée par son bord haut, contre une lettre (« da␣s », « correspo␣dants ») :
        // c'était cette lettre.
        val keys = (listOfNotNull(missed?.let { Dictionary.keyOf(prev + it + literal) }) + plainKeys).distinct()
        var best: String? = null
        var bestCost = JOIN_MAX
        for (k in keys) dicts.forEachIndexed { di, d ->
            val node = d.nodeOf(k)
            if (node < 0) return@forEachIndexed
            val s = d.listStart(node)
            for (q in s until s + d.listCount(node)) {
                val w = d.listWord(q)
                val c = d.cost(w) + langCost(di)
                if (c < bestCost && !d.isOffensive(w)) { bestCost = c; best = d.word(w) }
            }
        }
        return best?.let { applyCase(it, prev + (missed ?: "") + literal) }
    }

    /**
     * La lettre que visait une espace touchée par son bord haut, juste sous une lettre de la
     * rangée du bas (« n », « b »…), ou null.
     */
    fun letterAboveSpace(x: Float, y: Float): Char? {
        val p = proximity ?: return null
        if (x.isNaN() || y.isNaN()) return null
        val bottom = p.ys.max()
        var best = -1; var bd = Float.MAX_VALUE
        for (i in p.chars.indices) {
            if (p.ys[i] < bottom - 1f) continue
            val d = Math.abs(x - p.xs[i]) / p.keyWidth
            if (d < bd) { bd = d; best = i }
        }
        if (best < 0 || bd > 0.5f) return null
        val dy = (y - p.ys[best]) / p.rowHeight
        return if (dy <= SPACE_EDGE_DY) p.chars[best] else null
    }

    /** Nombre de lettres différentes, accents et casse à part (mots de même longueur). */
    private fun changed(a: String, b: String) = a.indices.count { Dictionary.keyOf(a[it].toString()) != Dictionary.keyOf(b[it].toString()) }

    private fun capitalOnly(word: String, literal: String) = word.indices.any { word[it].isUpperCase() && literal[it].isLowerCase() }

    private fun autoCorrectOf(literal: String, all: List<Candidate>, typedIsWord: Boolean, ctx: Context): String? {
        if (literal.length < 2) return null
        // Une majuscule au milieu d'un mot (« ZapStore », « iPhone ») : écrit exprès, on n'y touche pas.
        // « BOnjour » (⇧ tenu une lettre de trop) reste une faute à corriger.
        if (literal.any { it.isLowerCase() } &&
            (literal.drop(2).any { it.isUpperCase() } || literal[0].isLowerCase() && literal[1].isUpperCase())) return null
        // Allongé exprès (« Yesss », « nooon ») ; sigle en capitales (« MTE », « PBX »).
        if (REPEATED.containsMatchIn(literal)) return null
        val letters = literal.filter { it.isLetter() }
        if (letters.length in 2..4 && letters.all { it.isUpperCase() }) return null
        // Un trait d'union en fin de frappe : le mot continue (« pourrait-il »).
        if (literal.endsWith('-')) return null
        // Une apostrophe tapée reste : « table' » (un guillemet), « m'e » (mot pas fini) ;
        // « l'aore » devient « l'aire », pas « maire ».
        val c = if (literal.any { it == '\'' || it == '’' }) all.filter { x -> x.text.any { it == '\'' || it == '’' } } else all
        val firstWord = c.firstOrNull { !it.completion && !it.offensive } ?: return null
        if (firstWord.text == literal) return null
        // Un accent tapé reste : « és » ne devient pas « es ».
        val fl = firstWord.text.lowercase()
        if (literal.lowercase().any { it >= 'À' && it.isLetter() && it !in fl }) return null
        // Une abréviation en minuscules n'est pas mise en capitales (« btw » ≠ « BTW »).
        if (firstWord.text.indices.count { it < literal.length && firstWord.text[it].isUpperCase() && literal[it].isLowerCase() } >= 2) return null
        // Pas un mot court dont toutes les lettres changent (« ud » → « je », « sid » → « que »).
        if (literal.length <= 3 && firstWord.text.length == literal.length && changed(literal, firstWord.text) == literal.length) return null
        if (typedIsWord) {
            val self = all.firstOrNull { it.text.equals(literal, ignoreCase = true) && !it.completion } ?: return null
            // Même mot aux accents ou à l'apostrophe près (« jai » / « j'ai », « ete » / « été ») :
            // le plus courant l'emporte s'il l'est nettement, ce qui suit aussi le contexte (« a » / « à »).
            val key = Dictionary.keyOf(literal)
            // Pas de trait d'union ajouté à un mot que la même langue connaît sans (« offline »,
            // « email », « weekend ») : les deux s'écrivent, l'autre reste dans la barre. Mais
            // « rendezvous », anglais seulement, devient « rendez-vous ».
            val hyphens = literal.count { it == '-' }
            fun hyphenated(x: Candidate) = Dictionary.keyOf(x.text) == key && x.text.count { it == '-' } != hyphens &&
                dicts.any { d -> d.find(literal) >= 0 && d.find(x.text) >= 0 }
            val same = c.firstOrNull {
                !it.completion && !it.offensive && it.match == 0f && it.text != literal && Dictionary.keyOf(it.text) == key && !hyphenated(it)
            }
            // Sur un téléphone, c'est l'accent qu'on omet : sans accent tapé, la marge est plus faible.
            val plain = literal.lowercase() == key
            if (same != null && same.total + (if (plain) SAME_KEY_MARGIN_PLAIN else SAME_KEY_MARGIN) < self.total) return same.text
            // Sinon on ne change un mot connu que pour une faute de frappe voisine, nettement plus probable.
            return if (firstWord.match <= 2.5f && firstWord.total + STRONG_MARGIN < self.total && !hyphenated(firstWord)) firstWord.text else null
        }
        if (firstWord.match > AC_MATCH_MAX) return null
        // Trois lettres au plus, ou une majuscule en milieu de phrase (« Pix », un nom) : seulement
        // une touche voisine, un accent, une lettre doublée (« tdj » n'est pas « tu »).
        if ((literal.length <= SHORT_LEN || !ctx.sentenceStart && literal[0].isUpperCase()) && firstWord.match > SHORT_MATCH_MAX) return null
        // En capitales (« PERCO ») : une seule lettre changée, pas « MERCI » (« BONJOJR » → « BONJOUR »).
        if (letters.length > 4 && letters.all { it.isUpperCase() } &&
            (if (firstWord.text.length == literal.length) changed(literal, firstWord.text) > 1 else firstWord.match > CAPS_MATCH_MAX)) return null
        // Mot très rare (« Galton », « Quebec's ») : la frappe est plus probablement un mot que le
        // dictionnaire ne connaît pas.
        if (firstWord.total > AC_TOTAL_MAX) return null
        // Un nom propre pour un mot tapé en minuscules (« galgon » → « Galton ») : seulement s'il est courant.
        if (capitalOnly(firstWord.text, literal.padEnd(firstWord.text.length)) && firstWord.total > PROPER_TOTAL_MAX) return null
        val second = c.firstOrNull { it !== firstWord && !it.completion }
        // Deux accents possibles (« Achete » : « Acheté » ou « Achète ») : il faut un net écart.
        val firstKey = Dictionary.keyOf(firstWord.text)
        if (second != null && Dictionary.keyOf(second.text) == firstKey && firstWord.total + SAME_KEY_AMBIGUOUS > second.total) {
            // Frappe sans accent : la forme sans accent, si elle existe (« Toucje » → « Touche »,
            // « Resule » → « Resume ») ; les formes accentuées restent dans la barre.
            if (literal.lowercase() != Dictionary.keyOf(literal)) return null
            val plain = c.firstOrNull { !it.completion && !it.offensive && Dictionary.keyOf(it.text) == firstKey && it.text.lowercase() == firstKey } ?: return null
            if (plain.total > firstWord.total + PLAIN_FALLBACK_MAX || plain.match > SHORT_MATCH_MAX + 1f) return null
            val other = c.firstOrNull { !it.completion && Dictionary.keyOf(it.text) != firstKey }
            return if (other == null || firstWord.total + AC_MARGIN <= other.total) plain.text else null
        }
        if (second != null && firstWord.total + AC_MARGIN > second.total) return null
        // Un autre mot nettement mieux tapé, battu par la langue seule (« tzwte » : « reste » ou
        // « texte » ?) : on laisse choisir dans la barre.
        if (c.any { it !== firstWord && !it.completion && it.match + BETTER_TYPED <= firstWord.match && it.total < firstWord.total + BETTER_TYPED_RANGE }) return null
        return firstWord.text
    }

    // --- Mots suivants -------------------------------------------------------------------------

    fun predict(ctx: Context, max: Int = 3): List<Candidate> {
        val best = HashMap<String, Candidate>()
        val costs = langCosts(ctx)
        dicts.forEachIndexed { di, d ->
            val prev = prevIndex(d, ctx)
            if (prev < 0) return@forEachIndexed
            val lc = costs[di]
            d.nextOf(prev) { w, cost ->
                if (d.isOffensive(w)) return@nextOf
                val t = d.word(w)
                if (user.isBlocked(t)) return@nextOf
                val total = cost + lc - user.boost(t)
                val k = t.lowercase()
                if ((best[k]?.total ?: Float.MAX_VALUE) > total) best[k] = Candidate(t, total, 0f, false, false)
            }
        }
        ctx.prev?.let { p ->
            user.nextOf(p) { w, count ->
                val total = USER_NEXT - ln(count.toFloat())
                val k = w.lowercase()
                if ((best[k]?.total ?: Float.MAX_VALUE) > total) best[k] = Candidate(w, total, 0f, false, false)
            }
        }
        return best.values.sortedBy { it.total }.take(max).map {
            if (ctx.sentenceStart) Candidate(capitalize(it.text), it.total, 0f, false, false) else it
        }
    }

    /** Un mot vient d'être validé : habitude de langue et apprentissage (sur le fil des suggestions). */
    fun committed(word: String, prev: String?, learn: Boolean) {
        val inDicts = dicts.map { it.find(word) >= 0 }
        if (inDicts.count { it } == 1) {
            for (i in langWeight.indices) langWeight[i] *= 0.95f
            langWeight[inDicts.indexOf(true)] += 1f
            for (i in langWeight.indices) langWeight[i] = max(langWeight[i], 0.2f)
        }
        if (learn) user.learn(word, prev, known = inDicts.any { it })
    }

    /**
     * Apprend où tombe votre doigt : pour chaque lettre du mot validé, l'écart entre le toucher et
     * le centre de la touche visée. Le modèle des touches voisines se recentre sur vos habitudes.
     */
    fun learnTouch(typed: Typed, final: String) {
        val p = proximity ?: return
        if (final.length != typed.length) return
        for (i in final.indices) {
            val c = final[i].lowercaseChar()
            val j = p.index(c)
            if (j < 0 || typed.x(i).isNaN()) continue
            val dx = (typed.x(i) - p.xs[j]) / p.keyWidth
            val dy = (typed.y(i) - p.ys[j]) / p.rowHeight
            if (dx * dx + dy * dy > 1.5f * 1.5f) continue
            user.touched(c, dx, dy)
        }
    }

    fun isKnownWord(word: String) = dicts.any { it.find(word) >= 0 } || user.isKnown(word)

    // --- Recherche dans l'arbre ----------------------------------------------------------------

    /** La frappe ramenée aux clés du dictionnaire, avec le coût de chaque lettre à chaque position. */
    private class Keyed(val keys: CharArray, val sub: Array<FloatArray?>, val prox: Proximity?)

    private fun keyTyped(t: Typed): Keyed {
        val keys = ArrayList<Char>()
        val subs = ArrayList<FloatArray?>()
        val p = proximity
        for (i in 0 until t.length) {
            val k = Dictionary.keyOf(t[i].toString())
            for (c in k) {
                keys += c
                subs += if (p != null && !t.x(i).isNaN() && p.index(c) >= 0) spatial(p, t.x(i), t.y(i), c) else null
            }
        }
        return Keyed(keys.toCharArray(), subs.toTypedArray(), p)
    }

    /** Coût de chaque lettre du clavier pour un toucher en (x, y) visant [typed]. */
    private fun spatial(p: Proximity, x: Float, y: Float, typed: Char): FloatArray {
        val w = p.keyWidth
        val h = p.rowHeight
        val ti = p.index(typed)
        val d0 = sq((x - cx(p, ti)) / w) + sq((y - cy(p, ti)) / h)
        return FloatArray(p.chars.size) { j ->
            val d = sq((x - cx(p, j)) / w) + sq((y - cy(p, j)) / h)
            if (d > NEAR * NEAR) Float.POSITIVE_INFINITY else SPATIAL * max(0f, d - d0)
        }
    }

    private fun sq(v: Float) = v * v

    /** Centre de la touche j, déplacé vers là où vous la touchez d'habitude. */
    internal fun cx(p: Proximity, j: Int) = p.xs[j] + user.offsetX(p.chars[j]) * p.keyWidth
    internal fun cy(p: Proximity, j: Int) = p.ys[j] + user.offsetY(p.chars[j]) * p.rowHeight

    private fun subCost(k: Keyed, i: Int, c: Char): Float {
        if (k.keys[i] == c) return 0f
        val s = k.sub[i]
        if (s != null) {
            val j = k.prox!!.index(c)
            if (j >= 0) return s[j]
        }
        return Float.POSITIVE_INFINITY
    }

    private fun search(
        di: Int, d: Dictionary, k: Keyed, prev: Int, langCost: Float, prefix: String,
        out: ArrayList<Raw>, threshold: Threshold,
    ) {
        val n = k.keys.size
        var maxEdits = 0
        val roots = ArrayList<LongArray>()   // (nœud, coût×1000) pour les complétions
        var pass2 = false

        fun emit(node: Int, match: Float, completion: Boolean) {
            val s = d.listStart(node)
            for (q in s until s + d.listCount(node)) {
                val w = d.listWord(q)
                val total = match + lm(d, prev, w) + langCost + if (completion) COMPLETION else 0f
                if (total > threshold.value + SLACK) continue
                threshold.offer(total)
                out += Raw(di, w, prefix, total, match, completion)
            }
        }

        fun go(node: Int, i: Int, cost: Float, edits: Int, last: Char) {
            if (cost > MATCH_LIMIT) return
            // Même avec le meilleur mot dessous (et l'aide du mot précédent), pas de quoi entrer dans le classement.
            if (cost + langCost + max(0f, d.best(node) - LM_SLACK) > threshold.value + SLACK) return
            if (i == n && !(pass2 && edits == 0)) {   // sans faute : déjà vu à la 1ʳᵉ passe
                emit(node, cost, false)
                if (!pass2 && cost <= COMPLETION_MATCH_MAX) roots += longArrayOf(node.toLong(), (cost * 1000).toLong())
            }
            val cs = d.childStart(node)
            val cc = d.childCount(node)
            for (ci in cs until cs + cc) {
                val ch = d.letter(ci)
                if (i < n) {
                    val sc = subCost(k, i, ch)
                    if (sc.isFinite()) go(ci, i + 1, cost + sc, edits, ch)
                    else if (edits < maxEdits) go(ci, i + 1, cost + SUB_FAR, edits + 1, ch)
                }
                // Lettre doublée oubliée (« fonctione » → « fonctionne ») : faute courante, peu coûteuse.
                if (ch == last && i > 0) go(ci, i, cost + DOUBLE, edits, ch)
                // Lettre oubliée dans la frappe : la faute la plus courante quand on tape vite ;
                // la dernière lettre l'est plus encore (« bie » → « bien »), la première rarement.
                else if (edits < maxEdits) when {
                    i == n -> go(ci, i, cost + END_MISSING, edits + 1, ch)
                    i > 0 -> go(ci, i, cost + DELETE, edits + 1, ch)
                    n >= 3 -> go(ci, i, cost + DELETE + FIRST_MISSING, edits + 1, ch)
                }
            }
            if (i < n) {
                // Lettre doublée en trop (« fonctionnne »).
                if (i > 0 && k.keys[i] == k.keys[i - 1] && k.keys[i] == last) go(node, i + 1, cost + DOUBLE, edits, last)
            }
            if (i < n && edits < maxEdits) {
                // Lettre en trop dans la frappe.
                if (i > 0 || n > 3) go(node, i + 1, cost + INSERT + if (i == 0) FIRST_EXTRA else 0f, edits + 1, last)
                // Deux lettres inversées.
                if (i + 1 < n) {
                    val a = d.child(node, k.keys[i + 1])
                    if (a >= 0) {
                        val b2 = d.child(a, k.keys[i])
                        if (b2 >= 0 && k.keys[i] != k.keys[i + 1]) go(b2, i + 2, cost + TRANSPOSE, edits + 1, k.keys[i])
                    }
                }
            }
        }
        fun completions() {
            // Complétions : les mots les plus probables sous les nœuds atteints, du meilleur au moins bon.
            if (n == 0) return
            val pq = PriorityQueue<FloatArray>(compareBy { it[0] })
            for (r in roots) {
                val node = r[0].toInt()
                val match = r[1] / 1000f
                val cs = d.childStart(node)
                for (ci in cs until cs + d.childCount(node)) pq += floatArrayOf(match + d.best(ci), ci.toFloat(), match)
            }
            var found = 0
            var pops = 0
            while (pq.isNotEmpty() && found < MAX_COMPLETIONS && pops < 1500) {
                val (bound, nf, match) = pq.poll()
                pops++
                if (bound + langCost + COMPLETION - LM_SLACK > threshold.value + SLACK) break
                val node = nf.toInt()
                if (d.listCount(node) > 0) { emit(node, match, true); found++ }
                val cs = d.childStart(node)
                for (ci in cs until cs + d.childCount(node)) pq += floatArrayOf(match + d.best(ci), ci.toFloat(), match)
            }
        }

        // 1ʳᵉ passe sans faute (touches voisines seulement), puis les complétions : elles trouvent
        // vite les bons mots, ce qui fixe le seuil ; la 2ᵉ passe, avec lettres oubliées, en trop ou
        // inversées, élague alors fort.
        go(0, 0, 0f, 0, '\u0000')
        completions()
        maxEdits = when { n <= 2 -> 0; n <= 8 -> 1; else -> 2 }
        if (maxEdits > 0) { pass2 = true; go(0, 0, 0f, 0, '\u0000') }
    }

    private operator fun FloatArray.component1() = this[0]
    private operator fun FloatArray.component2() = this[1]
    private operator fun FloatArray.component3() = this[2]

    /** −ln p(mot | précédent), lissé avec la fréquence du mot seul. */
    internal fun lm(d: Dictionary, prev: Int, w: Int): Float {
        val pu = exp(-d.cost(w))
        if (prev < 0) return d.cost(w)
        val nc = d.nextCost(prev, w)
        val pb = if (nc.isNaN()) 0f else exp(-nc)
        return -ln(BIGRAM * pb + (1 - BIGRAM) * pu)
    }

    internal fun prevIndex(d: Dictionary, ctx: Context): Int = when {
        ctx.sentenceStart -> d.sentenceStart
        ctx.prev == null -> -1
        else -> d.find(ctx.prev)
    }

    // --- Mots appris ------------------------------------------------------------------------------

    private fun searchUser(k: Keyed, offer: (Candidate) -> Unit) {
        user.forEachKnown { word, count ->
            val key = Dictionary.keyOf(word).toCharArray()
            val (match, completion) = editCost(k, key)
            if (match <= MATCH_LIMIT) {
                val total = match + USER_BASE - ln(count.toFloat()) + if (completion) COMPLETION else 0f
                offer(Candidate(word, total, match, completion, false))
            }
        }
    }

    /** Distance pondérée entre la frappe et une clé ; complétion si la clé prolonge la frappe. */
    private fun editCost(k: Keyed, key: CharArray): Pair<Float, Boolean> {
        val n = k.keys.size
        val m = key.size
        val dp = Array(n + 1) { FloatArray(m + 1) }
        for (j in 1..m) dp[0][j] = j * DELETE
        for (i in 1..n) {
            dp[i][0] = i * INSERT
            for (j in 1..m) {
                val sc = subCost(k, i - 1, key[j - 1]).let { if (it.isFinite()) it else SUB_FAR }
                var v = min(dp[i - 1][j - 1] + sc, min(dp[i - 1][j] + INSERT, dp[i][j - 1] + DELETE))
                if (i > 1 && j > 1 && k.keys[i - 1] == key[j - 2] && k.keys[i - 2] == key[j - 1]) v = min(v, dp[i - 2][j - 2] + TRANSPOSE)
                dp[i][j] = v
            }
        }
        var bestPrefix = Float.POSITIVE_INFINITY
        for (j in n until m) bestPrefix = min(bestPrefix, dp[n][j])
        return if (dp[n][m] <= bestPrefix) dp[n][m] to false else bestPrefix to true
    }

    companion object {
        /** Une faute corrigée à la main ce nombre de fois : Touche la corrige seul. */
        const val FIX_AUTO = 2
        /** Une correction défaite ce nombre de fois ne se fait plus d'elle-même. */
        const val REFUSE_MAX = 2
        const val REFUSE_MAX_WORD = 3

        /** Distance d'édition (substitution, insertion, suppression, inversion de deux lettres). */
        fun editDistance(a: String, b: String): Int {
            val d = Array(a.length + 1) { IntArray(b.length + 1) }
            for (i in 0..a.length) d[i][0] = i
            for (j in 0..b.length) d[0][j] = j
            for (i in 1..a.length) for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
            }
            return d[a.length][b.length]
        }

        /** Coût d'une touche voisine : 2·(d² − d₀²)/l², soit une gaussienne d'écart-type l/2. */
        const val SPATIAL = 2f
        /** Au-delà de 1,6 largeur de touche, ce n'est plus une touche voisine. */
        const val NEAR = 1.25f
        const val SUB_FAR = 6f
        const val INSERT = 4f
        const val DELETE = 3.5f
        /** En plus, pour la 1ʳᵉ lettre oubliée : rare (« je apelle » → « appelle », pas « m'appelle »). */
        const val FIRST_MISSING = 2f
        /** En plus, pour une lettre en trop au début (« Pxel » n'est pas « Del »). */
        const val FIRST_EXTRA = 2f
        const val END_MISSING = 2f
        const val TRANSPOSE = 4f
        /** Lettre doublée oubliée ou en trop. */
        const val DOUBLE = 1.5f
        const val MATCH_LIMIT = 7f
        const val COMPLETION = 1.5f
        const val COMPLETION_MATCH_MAX = 3f
        const val MAX_COMPLETIONS = 8
        /** Candidats gardés pour le classement, et décodés au plus. */
        const val KEEP = 8
        const val DECODE = 24
        /** Marge au-delà du 12ᵉ meilleur score avant d'abandonner une branche. */
        const val SLACK = 2f
        /** Gain maximal attendu du mot précédent sur la fréquence seule, pour élaguer. */
        const val LM_SLACK = 3.5f
        const val BIGRAM = 0.7f
        /** Langue du mot d'avant : part de l'écart de fréquence comptée, plafond, mot inconnu. */
        const val CONTEXT_WEIGHT = 0.5f
        const val CONTEXT_MAX = 3f
        const val CONTEXT_ABSENT = 16f
        const val AC_MATCH_MAX = 7f
        const val AC_MARGIN = 0.7f
        /** Correction des mots courts et des noms : écart de frappe maximal. */
        const val SHORT_MATCH_MAX = 2.5f
        const val SHORT_LEN = 3
        /** Frappe en capitales de plus de 4 lettres : faute admise au plus. */
        const val CAPS_MATCH_MAX = 1.5f
        /** Forme sans accent préférée à une forme accentuée ambiguë jusqu'à cet écart. */
        const val PLAIN_FALLBACK_MAX = 1.5f
        /** Un rival mieux tapé d'au moins cela, et pas plus loin que cela en score, bloque la correction. */
        const val BETTER_TYPED = 2f
        const val BETTER_TYPED_RANGE = 4f
        /** Au-delà de ce score, le mot proposé est trop rare pour remplacer la frappe. */
        const val AC_TOTAL_MAX = 18f
        /** Un nom propre à la place d'un mot tapé en minuscules : seulement s'il est courant. */
        const val PROPER_TOTAL_MAX = 16f
        /** Mot recollé (« a vec » → « avec ») : fréquence minimale (coût maximal). */
        const val JOIN_MAX = 16f
        /** Espace touchée à moins de cette distance (en rangées) sous le centre d'une lettre : son bord haut. */
        const val SPACE_EDGE_DY = 0.65f
        /** Lettre du bas touchée à ce point sous son centre (en rangées) : peut-être l'espace. */
        const val SPLIT_DY = 0.3f
        /** Un nom propre tapé en minuscules (« bob ») compte comme un mot s'il est assez courant. */
        const val PROPER_WORD_MAX = 12f
        const val STRONG_MARGIN = 5f
        const val SAME_KEY_MARGIN = 2.5f
        const val SAME_KEY_MARGIN_PLAIN = 1.5f
        const val SAME_KEY_AMBIGUOUS = 1.5f
        const val USER_BASE = 9f
        const val USER_NEXT = 3f

        /** Ce qui peut suivre une élision (« l'aire », « l'hôtel »). */
        const val ELIDABLE = "aeiouyhàâäéèêëîïôöûùüœæ"
        /** Lettre triplée en fin de mot (« Yesss », « ouiii ») ou quadruplée : allongé exprès. */
        private val REPEATED = Regex("(\\p{L})\\1\\1$|(\\p{L})\\2\\2\\2")
        val ELISIONS = setOf("l", "d", "j", "m", "t", "s", "n", "c", "qu", "jusqu", "lorsqu", "puisqu", "quoiqu")

        fun capitalize(w: String) = w.replaceFirstChar { it.titlecase() }

        /** La casse de la frappe s'applique au mot proposé (« Bonjiur » → « Bonjour »). */
        fun applyCase(word: String, typed: String): String {
            val letters = typed.filter { it.isLetter() }
            return when {
                letters.length > 1 && letters.all { it.isUpperCase() } -> word.uppercase()
                typed.firstOrNull()?.isUpperCase() == true -> capitalize(word)
                else -> word
            }
        }
    }
}
