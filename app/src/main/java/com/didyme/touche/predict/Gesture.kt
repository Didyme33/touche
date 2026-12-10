package com.didyme.touche.predict

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Le tracé du doigt, en pixels du clavier, tel qu'il arrive. */
class GesturePath(capacity: Int = 256) {
    var xs = FloatArray(capacity); private set
    var ys = FloatArray(capacity); private set
    var size = 0; private set

    fun add(x: Float, y: Float) {
        if (size == xs.size) { xs = xs.copyOf(size * 2); ys = ys.copyOf(size * 2) }
        xs[size] = x; ys[size] = y; size++
    }

    fun clear() { size = 0 }

    fun copy() = GesturePath(max(16, size)).also { c -> for (i in 0 until size) c.add(xs[i], ys[i]) }

    /** Le tracé en texte (« x,y x,y… », pixels entiers), un point tous les [step] pixels : pour le banc. */
    fun encode(step: Float): String {
        if (size == 0) return ""
        val sb = StringBuilder()
        fun put(x: Float, y: Float) { if (sb.isNotEmpty()) sb.append(' '); sb.append(x.toInt()).append(',').append(y.toInt()) }
        put(xs[0], ys[0])
        var lx = xs[0]; var ly = ys[0]
        for (i in 1 until size) {
            if (sqrt((xs[i] - lx) * (xs[i] - lx) + (ys[i] - ly) * (ys[i] - ly)) >= step || i == size - 1) {
                put(xs[i], ys[i]); lx = xs[i]; ly = ys[i]
            }
        }
        return sb.toString()
    }

    companion object {
        /** L'inverse de [encode]. */
        fun decode(s: String) = GesturePath().also { p ->
            for (pt in s.trim().split(' ')) { val (x, y) = pt.split(','); p.add(x.toFloat(), y.toFloat()) }
        }
    }
}

/**
 * La saisie gestuelle : retrouve le mot dont le tracé idéal (une ligne droite d'une lettre à la
 * suivante) ressemble le plus au tracé du doigt, en tenant compte du mot d'avant.
 *
 * Le tracé est rééchantillonné à pas fixe, en unités de touche (largeur de touche à
 * l'horizontale, hauteur de rangée à la verticale). On parcourt l'arbre du dictionnaire ; pour
 * chaque préfixe, un tableau donne le meilleur coût pour que sa dernière lettre tombe sur chaque
 * point du tracé. Ajouter une lettre coûte :
 * - sa distance au point où elle tombe (une lettre loin du tracé est exclue) ;
 * - l'écart des points intermédiaires au segment qui relie les deux lettres : un virage du doigt
 *   que le mot n'explique pas coûte cher, une touche survolée en ligne droite ne coûte rien.
 * C'est un alignement dynamique (façon DTW) : O(points) par lettre, et les lettres loin du tracé
 * coupent la branche tout de suite.
 */
class GestureDecoder(private val s: Suggest) {

    private class Raw(val dict: Int, val word: Int, val total: Float, val shape: Float)

    /** Le préparé d'un tracé : points rééchantillonnés et coût de chaque lettre en chaque point. */
    private class Prepared(val n: Int, val length: Float, val px: FloatArray, val py: FloatArray, val kx: FloatArray, val ky: FloatArray, val loc: Array<FloatArray>, val prox: Proximity, val apos: Int)

    /** Les [max] mots les plus probables ; [capitalize] : majuscule en début de phrase. */
    /** Mis à vrai au lever du doigt : l'aperçu en cours s'arrête aussitôt, le calcul final passe. */
    @Volatile var stopPreview = false

    fun decode(path: GesturePath, ctx: Context, max: Int = 5, capitalize: Boolean = true, preview: Boolean = false): List<Candidate> {
        if (!preview) stopPreview = false
        val p = s.proximity ?: return emptyList()
        if (path.size < 2) return emptyList()
        val g = prepare(path, p) ?: return emptyList()
        val raws = ArrayList<Raw>(64)
        val threshold = Threshold(KEEP)
        val lc = s.langCosts(ctx)
        s.dicts.forEachIndexed { di, d -> search(di, d, g, s.prevIndex(d, ctx), lc[di], raws, threshold, preview) }
        if (preview && stopPreview) return emptyList()

        val best = HashMap<String, Candidate>()
        raws.sortBy { it.total }
        for (r in raws) {
            if (best.size >= DECODE) break
            val d = s.dicts[r.dict]
            val text = d.word(r.word)
            if (s.user.isBlocked(text)) continue
            val total = r.total - s.user.boost(text)
            val k = text.lowercase()
            if ((best[k]?.total ?: Float.MAX_VALUE) > total) best[k] = Candidate(text, total, r.shape, false, d.isOffensive(r.word))
        }
        // Vos mots appris (noms, mots absents du dictionnaire) : peu nombreux, alignés un par un.
        s.user.forEachKnown { word, count ->
            val shape = align(g, Dictionary.keyOf(word))
            if (shape.isFinite()) {
                val total = shape + LM_WEIGHT * (Suggest.USER_BASE - kotlin.math.ln(count.toFloat()))
                val k = word.lowercase()
                if ((best[k]?.total ?: Float.MAX_VALUE) > total) best[k] = Candidate(word, total, shape, false, false)
            }
        }
        if (s.user.shapeCount > 0) applyShapes(path, g, ctx, lc, best)
        return best.values.sortedBy { it.total }.take(max).map {
            if (capitalize && ctx.sentenceStart) Candidate(Suggest.capitalize(it.text), it.total, it.match, false, it.offensive) else it
        }
    }

    // --- Vos tracés --------------------------------------------------------------------------------

    /**
     * Le tracé ramené à [UserWords.SHAPE_POINTS] points à intervalles égaux, en unités de touche
     * (x, y alternés) : la forme gardée pour un mot, et comparée aux tracés suivants.
     */
    fun shape(path: GesturePath): FloatArray? {
        val p = s.proximity ?: return null
        if (path.size < 2) return null
        val n = UserWords.SHAPE_POINTS
        var len = 0f
        for (i in 1 until path.size) len += dist(path, i - 1, i, p)
        val out = FloatArray(2 * n)
        if (len < 1e-3f) {
            for (k in 0 until n) { out[2 * k] = path.xs[0] / p.keyWidth; out[2 * k + 1] = path.ys[0] / p.rowHeight }
            return out
        }
        var i = 1
        var done = 0f
        for (k in 0 until n) {
            val target = len * k / (n - 1)
            while (i < path.size - 1 && done + dist(path, i - 1, i, p) < target) { done += dist(path, i - 1, i, p); i++ }
            val seg = dist(path, i - 1, i, p)
            val f = if (seg > 0f) ((target - done) / seg).coerceIn(0f, 1f) else 0f
            out[2 * k] = (path.xs[i - 1] + (path.xs[i] - path.xs[i - 1]) * f) / p.keyWidth
            out[2 * k + 1] = (path.ys[i - 1] + (path.ys[i] - path.ys[i - 1]) * f) / p.rowHeight
        }
        return out
    }

    /** Le mot tel qu'il est gardé : en minuscules s'il s'écrit ainsi (« Autre » en début de phrase). */
    private fun stored(word: String) = word.lowercase().takeIf { s.isKnownWord(it) } ?: word

    /** [word] tracé ainsi, et gardé : sa forme est retenue. */
    fun learnShape(word: String, shape: FloatArray) {
        if (' ' in word || word.length < 2) return
        s.user.addShape(stored(word), shape)
    }

    /** [word] tracé ainsi a été effacé ou remplacé : les formes gardées qui y ressemblent s'en vont. */
    fun forgetShape(word: String, shape: FloatArray) = s.user.removeShapesNear(stored(word), shape, SHAPE_FORGET)

    /**
     * Un tracé effacé, puis [word] écrit à la place (tapé ou retracé) : si le tracé peut être
     * celui de ce mot (toutes ses lettres près du tracé), sa forme est gardée pour ce mot.
     */
    fun learnErased(word: String, shape: FloatArray): Boolean {
        val p = s.proximity ?: return false
        if (' ' in word || word.length < 2 || !s.isKnownWord(word) && !s.isKnownWord(word.lowercase())) return false
        val path = GesturePath(UserWords.SHAPE_POINTS)
        for (k in 0 until UserWords.SHAPE_POINTS) path.add(shape[2 * k] * p.keyWidth, shape[2 * k + 1] * p.rowHeight)
        val g = prepare(path, p) ?: return false
        val key = Dictionary.keyOf(word)
        val cost = align(g, key)
        // Un virage coupé (« toujours » : o → j sans repasser par le u) n'a pas d'alignement :
        // il suffit alors que le mot commence et finisse là où le tracé commence et finit.
        if (!(cost <= ERASED_MAX) && !endsMatch(shape, key)) return false
        s.user.addShape(stored(word), shape)
        return true
    }

    /**
     * Les mots dont vous avez déjà tracé une forme proche gagnent jusqu'à [SHAPE_GAIN] : votre
     * façon de tracer ce mot (« autre » : bien au-delà du u avant de revenir) compte pour lui,
     * sans passer devant un mot nettement mieux tracé.
     */
    private fun applyShapes(path: GesturePath, g: Prepared, ctx: Context, lc: FloatArray, best: HashMap<String, Candidate>) {
        val cur = shape(path) ?: return
        val near = HashMap<String, Float>()
        s.user.forEachShape { w, sh ->
            val d = matchDistance(cur, sh)
            if (d < SHAPE_MATCH && d < (near[w] ?: INF)) near[w] = d
        }
        for ((w, d) in near) {
            if (s.user.isBlocked(w)) continue
            val gain = SHAPE_GAIN * (1f - d / SHAPE_MATCH)
            val k = w.lowercase()
            val c = best[k]
            if (c != null) { best[k] = Candidate(c.text, c.total - gain, c.match, false, c.offensive); continue }
            val key = Dictionary.keyOf(w)
            // Pas d'alignement (virage coupé) : aussi bien tracé que le meilleur mot, moins un peu.
            val fallback = if (endsMatch(cur, key)) (best.values.minOfOrNull { it.match } ?: 0f) + SHAPE_FALLBACK else INF
            val shapeCost = minOf(align(g, key), fallback)
            if (!shapeCost.isFinite()) continue
            var lm = INF
            var off = false
            s.dicts.forEachIndexed { di, dict ->
                val i = dict.find(w)
                if (i >= 0) {
                    val v = LM_WEIGHT * s.lm(dict, s.prevIndex(dict, ctx), i) + lc[di] + if (dict.isOffensive(i)) OFFENSIVE else 0f
                    if (v < lm) { lm = v; off = dict.isOffensive(i) }
                }
            }
            if (!lm.isFinite()) lm = LM_WEIGHT * (Suggest.USER_BASE - kotlin.math.ln(maxOf(1, s.user.count(w)).toFloat()))
            best[k] = Candidate(w, shapeCost + lm - s.user.boost(w) - gain, shapeCost, false, off)
        }
    }

    /** Le mot de clé [key] commence et finit-il là où la forme [shape] commence et finit ? */
    private fun endsMatch(shape: FloatArray, key: String): Boolean {
        val p = s.proximity ?: return false
        val a = p.index(key.first()); val b = p.index(key.last())
        if (a < 0 || b < 0) return false
        val last = 2 * (UserWords.SHAPE_POINTS - 1)
        fun near(j: Int, x: Float, y: Float): Boolean {
            val dx = p.xs[j] / p.keyWidth - x; val dy = p.ys[j] / p.rowHeight - y
            return dx * dx + dy * dy <= ENDS_NEAR * ENDS_NEAR
        }
        return near(a, shape[0], shape[1]) && near(b, shape[last], shape[last + 1])
    }

    /**
     * Écart d'un tracé à une forme gardée : l'écart moyen, plus une part du plus grand. Deux mots
     * qui ne diffèrent que d'une lettre (« bien » / « rien ») ont un écart moyen faible, mais
     * un grand écart à cet endroit.
     */
    private fun matchDistance(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        var worst = 0f
        for (i in 0 until UserWords.SHAPE_POINTS) {
            val dx = a[2 * i] - b[2 * i]; val dy = a[2 * i + 1] - b[2 * i + 1]
            val d = sqrt(dx * dx + dy * dy)
            sum += d
            if (d > worst) worst = d
        }
        return sum / UserWords.SHAPE_POINTS + SHAPE_MAX_WEIGHT * worst
    }

    // --- Préparation -----------------------------------------------------------------------------

    private fun prepare(path: GesturePath, p: Proximity): Prepared? {
        // Longueur totale, en unités de touche.
        var len = 0f
        for (i in 1 until path.size) len += dist(path, i - 1, i, p)
        val step = max(STEP, len / MAX_POINTS)
        val px = ArrayList<Float>(); val py = ArrayList<Float>()
        px += path.xs[0] / p.keyWidth; py += path.ys[0] / p.rowHeight
        var carry = 0f
        for (i in 1 until path.size) {
            val ax = path.xs[i - 1] / p.keyWidth; val ay = path.ys[i - 1] / p.rowHeight
            val bx = path.xs[i] / p.keyWidth; val by = path.ys[i] / p.rowHeight
            val seg = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay))
            var t = step - carry
            while (t <= seg) {
                val f = t / seg
                px += ax + (bx - ax) * f; py += ay + (by - ay) * f
                t += step
            }
            carry = seg - (t - step)
        }
        val lx = path.xs[path.size - 1] / p.keyWidth; val ly = path.ys[path.size - 1] / p.rowHeight
        if (carry > step * 0.3f || px.size == 1) { px += lx; py += ly } else { px[px.size - 1] = lx; py[py.size - 1] = ly }
        val n = px.size
        val letters = p.chars.size
        // La touche apostrophe, s'il y en a une, vient après les lettres.
        val apos = if (p.aposX.isNaN()) -1 else letters
        val keys = if (apos < 0) letters else letters + 1
        // Les centres des touches, sans les décalages appris à la frappe : un doigt qui glisse ne passe
        // pas où il tape (rapport 0.10.1 : la rangée du haut tapée 0,2 touche plus bas, mais tracée
        // par le haut ; décalée, « gisement » perdait contre « cisaillent »).
        val kx = FloatArray(keys) { if (it == apos) p.aposX / p.keyWidth else p.xs[it] / p.keyWidth }
        val ky = FloatArray(keys) { if (it == apos) p.aposY / p.rowHeight else p.ys[it] / p.rowHeight }
        // Un vrai doigt fait demi-tour avant la touche visée (au bord du clavier, jusqu'à 1,4 touche
        // avant) et se lève un peu avant la dernière : en un virage, la lettre peut se trouver plus
        // loin, dans le prolongement du mouvement. Pour chaque point, une « avancée » (ax, ay) : nulle
        // en ligne droite, jusqu'à REACH touche dans un demi-tour, dans l'axe du virage.
        val ex = FloatArray(n); val ey = FloatArray(n)
        if (REACH > 0f && n >= 3) {
            val k = TURN_POINTS
            for (i in 0 until n) {
                val a = max(0, i - k); val b = min(n - 1, i + k)
                var inx = px[i] - px[a]; var iny = py[i] - py[a]
                var outx = px[b] - px[i]; var outy = py[b] - py[i]
                val li = sqrt(inx * inx + iny * iny); val lo = sqrt(outx * outx + outy * outy)
                if (li < 1e-3f) continue   // le départ : le doigt s'est posé sur la touche
                inx /= li; iny /= li
                if (lo < 1e-3f) { outx = 0f; outy = 0f } else { outx /= lo; outy /= lo }
                // Demi-somme de l'entrée et du contraire de la sortie : 0 en ligne droite, 1 en demi-tour
                // (ou au lever du doigt, où il n'y a pas de sortie).
                val ux = (inx - outx) / 2; val uy = (iny - outy) / 2
                val turn = sqrt(ux * ux + uy * uy)
                if (turn < TURN_MIN) continue
                ex[i] = ux / turn * REACH * turn; ey[i] = uy / turn * REACH * turn
            }
        }
        val loc = Array(keys) { j ->
            FloatArray(n) { i ->
                // Distance de la touche au segment [point, point + avancée] ; l'avancée utilisée coûte un peu.
                var t = 0f
                val l2 = ex[i] * ex[i] + ey[i] * ey[i]
                if (l2 > 0f) t = (((kx[j] - px[i]) * ex[i] + (ky[j] - py[i]) * ey[i]) / l2).coerceIn(0f, 1f)
                val d2 = sq(px[i] + t * ex[i] - kx[j]) + sq(py[i] + t * ey[i] - ky[j])
                if (d2 > RADIUS * RADIUS) INF else LOC * d2 + REACH_COST * t * sqrt(l2)
            }
        }
        return Prepared(n, len, px.toFloatArray(), py.toFloatArray(), kx, ky, loc, p, apos)
    }

    private fun dist(path: GesturePath, a: Int, b: Int, p: Proximity) =
        sqrt(sq((path.xs[b] - path.xs[a]) / p.keyWidth) + sq((path.ys[b] - path.ys[a]) / p.rowHeight))

    // --- Alignement --------------------------------------------------------------------------------

    /** Premier et dernier points finis du dernier tableau calculé par [step]. */
    private var first = 0
    private var last = 0

    /**
     * Ajoute la lettre de touche [j] au préfixe dont la dernière lettre est [j0] (-1 : aucune) :
     * [prev] (fini seulement de [from] à [until]) → [out]. Un coût au-delà de [budget] ne
     * pourrait plus entrer dans le classement : il compte comme impossible, ce qui arrête le
     * calcul peu après la fin du préfixe. Rend le plus petit coût de [out] (INF : lettre hors du tracé).
     */
    private fun step(g: Prepared, prev: FloatArray?, j0: Int, j: Int, out: FloatArray, from: Int, until: Int, budget: Float, jp: Int = -1): Float {
        val n = g.n
        val loc = g.loc[j]
        var lo = INF
        first = n; last = -1
        if (prev == null) {
            // Première lettre : sur le premier point, ou un peu après (le doigt part à côté).
            for (i in 0 until n) {
                var v = if (i > START_POINTS) INF else loc[i] + i * START_SKIP
                if (v > budget) v = INF
                out[i] = v
                if (v < INF) { if (v < lo) lo = v; if (first == n) first = i; last = i }
            }
            return lo
        }
        if (j0 == j) {
            // Lettre doublée (« belle ») ou répétée : le doigt ne bouge pas.
            for (i in from..until) if (prev[i] < lo) lo = prev[i]
            prev.copyInto(out)
            first = from; last = until
            return lo
        }
        val ax = g.kx[j0]; val ay = g.ky[j0]
        val dx = g.kx[j] - ax; val dy = g.ky[j] - ay
        val l2 = dx * dx + dy * dy
        val len = sqrt(l2)
        // Le dépassement n'est permis qu'avant j0, quand le mot y fait demi-tour (jp → j0 → j) :
        // le doigt a filé au-delà de j0 avant de revenir.
        val back = reversal(g, jp, j0, j)
        val over = if (back > 0f) OVERSHOOT * back / len else 0f
        var run = INF    // meilleur coût en arrivant au point i depuis un point antérieur
        // Jusqu'au premier point fini du préfixe, rien n'est possible.
        for (i in 0..min(from, n - 1)) out[i] = INF
        var i = from + 1
        while (i < n) {
            val k = i - 1
            if (k > until && run >= INF) break
            // Écart du point k au segment j0 → j, prolongé de OVERSHOOT touche de chaque côté : un
            // doigt dépasse souvent la touche avant de faire demi-tour (« autre » : a → au-delà du
            // u → t). Le dépassement coûte OVER_DEV·d², bien moins qu'un écart de côté.
            val t = ((g.px[k] - ax) * dx + (g.py[k] - ay) * dy) / l2
            val tc = min(1f, max(-over, t))
            val e = sqrt(sq(g.px[k] - ax - tc * dx) + sq(g.py[k] - ay - tc * dy))
            val beyond = (if (tc < 0f) -tc else 0f) * len
            val dev = (if (e > TOLERANCE) DEV * sq(e - TOLERANCE) else 0f) + OVER_DEV * beyond * beyond
            run = min(if (k <= until) prev[k] else INF, run + dev)
            if (run > budget) run = INF
            var v = if (loc[i] >= INF || run >= INF) INF else run + loc[i]
            if (v > budget) v = INF
            out[i] = v
            if (v < INF) { if (v < lo) lo = v; if (first == n) first = i; last = i }
            i++
        }
        while (i < n) out[i++] = INF
        return lo
    }

    /** Coût du mot qui s'arrête là : sa dernière lettre doit tomber sur la fin du tracé. */
    private fun end(g: Prepared, a: FloatArray, ideal: Float, slack: Float): Float {
        var best = INF
        val last = g.n - 1
        for (i in last downTo max(0, last - END_POINTS)) best = min(best, a[i] + (last - i) * END_SKIP)
        // Un aller-retour court (« terre » / « te ») se voit surtout à la longueur du tracé.
        // Un tracé plus court que l'idéal est normal (virages coupés, demi-tours avant la touche) :
        // toléré en proportion du mot ; plus long, il ne l'est pas.
        // [slack] : la longueur qu'ajoutent les dépassements aux demi-tours du mot.
        val raw = g.length - ideal
        val diff = if (raw > 0f) max(0f, raw - slack) else raw
        val gap = if (diff >= 0) diff - LENGTH_TOLERANCE else -diff - LENGTH_TOLERANCE - SHORT_FRAC * ideal
        return if (gap > 0) best + LENGTH * gap else best
    }

    /** Coût d'une lettre [s] sautée entre [j0] et [j] : la base, plus son écart au trait [j0] → [j]. */
    private fun skipCost(g: Prepared, j0: Int, s: Int, j: Int): Float {
        if (j == j0 || s == j) return INF
        val dx = g.kx[j] - g.kx[j0]; val dy = g.ky[j] - g.ky[j0]
        val l2 = dx * dx + dy * dy
        val t = (((g.kx[s] - g.kx[j0]) * dx + (g.ky[s] - g.ky[j0]) * dy) / l2).coerceIn(0f, 1f)
        val e2 = sq(g.kx[j0] + t * dx - g.kx[s]) + sq(g.ky[j0] + t * dy - g.ky[s])
        if (e2 > SKIP_RADIUS * SKIP_RADIUS) return INF
        return SKIP_BASE + SKIP_DIST * e2
    }

    /**
     * Longueur de dépassement permise en ajoutant [j] après [jp] → [j0] : un demi-tour (« autre » :
     * u → t après a → u) laisse le doigt aller jusqu'à OVERSHOOT au-delà, et revenir.
     */
    private fun turnSlack(g: Prepared, jp: Int, j0: Int, j: Int) = TURN_SLACK * OVERSHOOT * reversal(g, jp, j0, j)

    /** Le demi-tour du mot en [j0] (de jp → j0 à j0 → j) : 0 en ligne droite ou en virage doux, 1 en demi-tour. */
    private fun reversal(g: Prepared, jp: Int, j0: Int, j: Int): Float {
        if (jp < 0 || j0 < 0 || jp == j0 || j0 == j) return 0f
        val ax = g.kx[j0] - g.kx[jp]; val ay = g.ky[j0] - g.ky[jp]
        val bx = g.kx[j] - g.kx[j0]; val by = g.ky[j] - g.ky[j0]
        val cos = (ax * bx + ay * by) / sqrt((ax * ax + ay * ay) * (bx * bx + by * by))
        return if (cos < -REVERSAL_MIN) (-cos - REVERSAL_MIN) / (1f - REVERSAL_MIN) else 0f
    }

    private fun hop(g: Prepared, j0: Int, j: Int) =
        if (j0 < 0 || j0 == j) 0f else sqrt(sq(g.kx[j] - g.kx[j0]) + sq(g.ky[j] - g.ky[j0]))

    /** Pour les tests : la forme d'un mot donné sur un tracé (INF : impossible). */
    internal fun shapeOf(path: GesturePath, word: String): Float {
        val p = s.proximity ?: return INF
        val g = prepare(path, p) ?: return INF
        return align(g, Dictionary.keyOf(word))
    }

    /** Pour les tests : le coût lettre par lettre (meilleur coût du préfixe après chaque lettre). */
    internal fun trace(path: GesturePath, word: String): String {
        val p = s.proximity ?: return ""
        val g = prepare(path, p) ?: return ""
        val sb = StringBuilder()
        var prev: FloatArray? = null; var j0 = -1; var jp = -1; var from = 0; var until = g.n - 1
        var a = FloatArray(g.n); var b = FloatArray(g.n)
        for (c in Dictionary.keyOf(word)) {
            val j = g.prox.index(c)
            val lo = step(g, prev, j0, j, b, from, until, INF, jp)
            sb.append(c).append('=').append("%.1f".format(lo)).append("@").append(first).append('-').append(last).append(' ')
            if (lo >= INF) break
            from = first; until = last
            val t = a; a = b; b = t; prev = a
            if (j != j0) { jp = j0; j0 = j }
        }
        return sb.append("/").append(g.n).toString()
    }

    /** Alignement d'une clé entière (mots appris). */
    private fun align(g: Prepared, key: String): Float {
        var prev: FloatArray? = null
        var j0 = -1
        var jp = -1
        var ideal = 0f
        var slack = 0f
        var from = 0
        var until = g.n - 1
        var a = FloatArray(g.n); var b = FloatArray(g.n)
        for (c in key) {
            val j = g.prox.index(c)
            if (j < 0) return INF
            if (step(g, prev, j0, j, b, from, until, INF, jp) >= INF) return INF
            from = first; until = last
            ideal += hop(g, j0, j)
            slack += turnSlack(g, jp, j0, j)
            val t = a; a = b; b = t
            prev = a
            if (j != j0) { jp = j0; j0 = j }
        }
        return if (prev == null) INF else end(g, a, ideal, slack)
    }

    private fun search(di: Int, d: Dictionary, g: Prepared, prevWord: Int, langCost: Float, out: ArrayList<Raw>, threshold: Threshold, preview: Boolean) {
        val pool = ArrayList<ArrayList<FloatArray>>()
        fun buf(depth: Int, k: Int): FloatArray {
            while (pool.size <= depth) pool += ArrayList<FloatArray>()
            val l = pool[depth]
            while (l.size <= k) l += FloatArray(g.n)
            return l[k]
        }

        val aposNodes = d.apostropheNodes
        // Sans mot d'avant, le coût de langue est la fréquence seule : la borne est exacte.
        val lmSlack = if (prevWord < 0) 0f else LM_SLACK

        /** [apos] : le tracé est passé par la touche apostrophe après tant de lettres (-1 : non). */
        fun emit(node: Int, shape: Float, apos: Int) {
            val s0 = d.listStart(node)
            for (q in s0 until s0 + d.listCount(node)) {
                val w = d.listWord(q)
                if (apos >= 0 && !hasApostrophe(d.word(w), apos)) continue
                val total = shape + LM_WEIGHT * s.lm(d, prevWord, w) + langCost + if (d.isOffensive(w)) OFFENSIVE else 0f
                if (total > threshold.value + SLACK) continue
                threshold.offer(total)
                out += Raw(di, w, total, shape)
            }
        }

        /**
         * [skip] : une lettre sautée en attente (touche), coupée par le doigt entre [j0] et la
         * suivante ; [skips] : sauts déjà faits dans ce mot.
         */
        fun go(node: Int, a: FloatArray?, j0: Int, depth: Int, ideal: Float, from: Int, until: Int, apos: Int, skip: Int, skips: Int, jp: Int, slack: Float) {
            if (a != null && skip < 0 && d.listCount(node) > 0) {
                val e = end(g, a, ideal, slack)
                if (e < INF) emit(node, e, apos)
            }
            if (depth >= MAX_DEPTH || preview && stopPreview) return
            val cs = d.childStart(node)
            val cc = d.childCount(node)
            // On calcule tous les enfants, puis on descend dans le plus prometteur d'abord : le
            // seuil se resserre vite.
            val order = IntArray(cc); val bound = FloatArray(cc); val firsts = IntArray(cc); val lasts = IntArray(cc); var m = 0
            for (k in 0 until cc) {
                val ci = cs + k
                val j = g.prox.index(d.letter(ci))
                if (j < 0) continue
                val lmBound = LM_WEIGHT * max(0f, d.best(ci) - lmSlack) + langCost
                // Après une lettre sautée, ce qu'elle coûte : son écart au trait direct.
                val pen = if (skip >= 0) skipCost(g, j0, skip, j) else 0f
                if (pen >= INF) continue
                val budget = threshold.value + SLACK - lmBound - pen
                val out = buf(depth, k)
                var lo = step(g, a, j0, j, out, from, until, budget, jp)
                if (lo >= INF) continue
                firsts[k] = first; lasts[k] = last
                if (pen > 0f) { for (i in first..last) out[i] += pen; lo += pen }
                val b = lo + lmBound
                if (b > threshold.value + SLACK) continue
                order[m] = k; bound[m] = b; m++
            }
            // Tri par insertion (peu d'enfants).
            for (x in 1 until m) {
                val ko = order[x]; val bo = bound[x]; var y = x - 1
                while (y >= 0 && bound[y] > bo) { order[y + 1] = order[y]; bound[y + 1] = bound[y]; y-- }
                order[y + 1] = ko; bound[y + 1] = bo
            }
            for (x in 0 until m) {
                if (bound[x] > threshold.value + SLACK) break
                val k = order[x]
                val ci = cs + k
                val j = g.prox.index(d.letter(ci))
                // Une lettre doublée garde le virage d'avant.
                val (np, ns) = if (j == j0) jp to slack else j0 to slack + turnSlack(g, jp, j0, j)
                go(ci, buf(depth, k), j, depth + 1, ideal + hop(g, j0, j), firsts[k], lasts[k], apos, -1, skips, np, ns)
            }
            // Virage coupé : le doigt va droit de [j0] à la lettre d'après, sans passer par celle-ci
            // (« toujours » : o → j sans revenir au u). Ni la première ni la dernière lettre.
            if (a != null && skip < 0 && skips < MAX_SKIPS && depth >= 1 && SKIP_BASE < INF) {
                var minA = INF
                for (i in from..until) if (a[i] < minA) minA = a[i]
                for (k in 0 until cc) {
                    val ci = cs + k
                    val j = g.prox.index(d.letter(ci))
                    if (j < 0 || j == j0 || d.childCount(ci) == 0) continue
                    val lmBound = LM_WEIGHT * max(0f, d.best(ci) - lmSlack) + langCost
                    if (minA + SKIP_BASE + lmBound > threshold.value + SLACK) continue
                    go(ci, a, j0, depth + 1, ideal, from, until, apos, j, skips + 1, jp, slack)
                }
            }
            // Un détour par la touche apostrophe (« d » → ' → « appoint ») : on reprend les mêmes
            // enfants depuis cette touche, et seuls les mots qui ont une apostrophe ici restent.
            if (apos < 0 && skip < 0 && g.apos >= 0 && a != null && depth <= APOS_DEPTH && aposNodes[node]) {
                val lmBound = LM_WEIGHT * max(0f, d.best(node) - lmSlack) + langCost
                val b = buf(depth, cc)
                val lo = step(g, a, j0, g.apos, b, from, until, threshold.value + SLACK - lmBound)
                if (lo < INF && lo + lmBound <= threshold.value + SLACK)
                    go(node, b, g.apos, depth, ideal + hop(g, j0, g.apos), first, last, depth, -1, skips, j0, slack + turnSlack(g, jp, j0, g.apos))
            }
        }
        go(0, null, -1, 0, 0f, 0, g.n - 1, -1, -1, 0, -1, 0f)
    }

    /** [word] a-t-il une apostrophe après ses [letters] premières lettres (« d'appoint », 1) ? */
    private fun hasApostrophe(word: String, letters: Int): Boolean {
        var n = 0
        for (c in word) {
            if (c == '\'' || c == '’') return n == letters
            if (c != '-') n++
            if (n > letters) return false
        }
        return false
    }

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

    private fun sq(v: Float) = v * v

    companion object {
        const val INF = Float.POSITIVE_INFINITY
        /** Pas de rééchantillonnage, en touches ; et au plus tant de points. */
        var STEP = 0.25f
        var MAX_POINTS = 240
        /** Une lettre à plus de cette distance de tout point du tracé est exclue. */
        var RADIUS = 1.25f
        /** Coût de la distance lettre–point : LOC·d². */
        var LOC = 4f
        /** Écart toléré au segment idéal, puis coût DEV·(e − TOLERANCE)² par point. */
        var TOLERANCE = 0.2f
        var DEV = 3f
        /** Départ ou arrivée décalés : coût par point sauté. */
        var START_SKIP = 1.2f
        var START_POINTS = 5
        var LENGTH = 1.5f
        var LENGTH_TOLERANCE = 0.4f
        /** Part du tracé idéal qu'un tracé peut perdre en coupant ses virages, sans coût. */
        var SHORT_FRAC = 0.3f
        var END_SKIP = 1.2f
        var END_POINTS = 4
        /** Poids du contexte (mot d'avant, fréquence) face à la forme. */
        var LM_WEIGHT = 1f
        var LM_SLACK = 3.5f
        var OFFENSIVE = 4f
        var SLACK = 2f
        var KEEP = 6
        /** Un tracé à moins de tant (écart moyen, en touches) d'une de vos formes pour un mot : ce mot gagne. */
        var SHAPE_MATCH = 1.0f
        /** Mot sans alignement sur le tracé : forme du meilleur mot, plus tant. */
        var SHAPE_FALLBACK = 3f
        /** Première et dernière lettres à moins de tant (en touches) du début et de la fin du tracé. */
        var ENDS_NEAR = 1.0f
        /** Formes oubliées avec un mot effacé : à moins de tant (écart moyen) du tracé. */
        var SHAPE_FORGET = 0.5f
        /** Ce qu'il gagne au plus (forme identique), en nats. */
        var SHAPE_GAIN = 10f
        /** Part du plus grand écart dans [matchDistance]. */
        var SHAPE_MAX_WEIGHT = 0.4f
        /** Un tracé effacé n'est gardé pour le mot écrit ensuite que s'il s'y aligne à moins de tant. */
        var ERASED_MAX = 30f
        var DECODE = 16
        var MAX_DEPTH = 30
        /** Virage : la lettre peut être jusqu'à tant de touches plus loin que le point du demi-tour. */
        var REACH = 1f
        /** Coût par touche d'avancée utilisée. */
        var REACH_COST = 1f
        /** Points (de STEP) de part et d'autre pour mesurer un virage. */
        var TURN_POINTS = 2
        /** En deçà de ce virage (0 : ligne droite, 1 : demi-tour), pas d'avancée. */
        var TURN_MIN = 0.6f
        /** Dépassement toléré au-delà des lettres d'un segment, en touches, et son coût OVER_DEV·d². */
        var OVERSHOOT = 2f
        var OVER_DEV = 0.1f
        /** Longueur permise par demi-tour du mot : TURN_SLACK·OVERSHOOT (aller et retour). */
        var TURN_SLACK = 0.5f
        /** En deçà (−cos de l'angle), pas un demi-tour. */
        var REVERSAL_MIN = 0.7f
        /**
         * Lettre sautée (virage coupé) : coût de base, plus SKIP_DIST·écart² au trait direct ; au plus
         * tant d'écart, et de sauts par mot. Coupé (MAX_SKIPS = 0) : sur les tracés du Pixel (rapports
         * 0.10.1-2), « toujours » ne sortait qu'une fois sur trois, pour un calcul deux fois plus long.
         */
        var SKIP_BASE = 2f
        var SKIP_DIST = 4f
        var SKIP_RADIUS = 1.2f
        var MAX_SKIPS = 0
        /** Passage par la touche apostrophe : après au plus tant de lettres (« aujourd' » : 7). */
        var APOS_DEPTH = 10
    }
}
