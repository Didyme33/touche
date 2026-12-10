package com.didyme.touche.predict

/**
 * Ce que Touche apprend de vous, gardé sur le téléphone et chiffré par [UserStore] ; jamais appris
 * dans un champ mot de passe ou en navigation privée :
 * - les mots absents des dictionnaires (proposés à partir de la deuxième fois) ;
 * - les mots que vous employez souvent, qui montent dans les suggestions ;
 * - les enchaînements de mots que vous utilisez ;
 * - où tombe votre doigt sur chaque touche ;
 * - les mots que vous avez demandé d'oublier ;
 * - les corrections que vous avez refusées (⌫ juste après), qui ne se font plus d'elles-mêmes ;
 * - les fautes que vous corrigez vous-même (mot effacé puis retapé), que Touche corrige ensuite ;
 * - la forme de vos tracés, par mot (quelques-uns chacun), pour reconnaître votre façon de tracer.
 */
class UserWords {
    private val words = HashMap<String, Int>()
    private val usage = HashMap<String, Int>()
    private val pairs = HashMap<String, HashMap<String, Int>>()
    private val blocked = HashSet<String>()
    /** Par lettre : écart moyen du toucher au centre de la touche (en largeurs de touche), et nombre. */
    private val touch = HashMap<Char, FloatArray>()
    /** « tapé\tcorrigé » (en minuscules) : nombre de fois où la correction a été défaite. */
    private val refusals = HashMap<String, Int>()
    /** Frappe (en minuscules) : le mot que vous mettez à sa place, et combien de fois. */
    private val fixes = HashMap<String, Pair<String, Int>>()
    /** Vos tracés gardés, par mot : [SHAPE_POINTS] points (x, y alternés), en unités de touche. Le plus récent à la fin. */
    private val shapes = LinkedHashMap<String, ArrayList<FloatArray>>(64, 0.75f, true)

    @Volatile var changes = 0
        private set

    val size: Int @Synchronized get() = words.count { it.value >= KNOWN }
    val usedCount: Int @Synchronized get() = usage.size
    val touchSamples: Int @Synchronized get() = touch.values.sumOf { it[2].toInt() }

    @Synchronized
    fun learn(word: String, prev: String?, known: Boolean) {
        if (word.length < 2 || word.length > 40) return
        if (!known) words[word] = (words[word] ?: 0) + 1
        else {
            usage[word] = (usage[word] ?: 0) + 1
            if (usage.size > MAX_WORDS) usage.remove(usage.minByOrNull { it.value }!!.key)
        }
        blocked.remove(word.lowercase())
        if (prev != null) {
            val m = pairs.getOrPut(prev.lowercase()) { HashMap() }
            m[word] = (m[word] ?: 0) + 1
            if (m.size > MAX_NEXT) m.remove(m.minByOrNull { it.value }!!.key)
        }
        changes++
        if (words.size > MAX_WORDS) words.remove(words.minByOrNull { it.value }!!.key)
    }

    /** Vous avez gardé ce mot exprès (correction annulée, frappe choisie) : il est appris d'emblée. */
    @Synchronized
    fun insist(word: String) {
        if (word.length < 2) return
        words[word] = maxOf(words[word] ?: 0, KNOWN)
        changes++
    }

    /** « Oublier ce mot » : retiré de ce qui est appris, et plus jamais proposé de lui-même. */
    @Synchronized
    fun forget(word: String) {
        words.remove(word)
        usage.remove(word)
        pairs.values.forEach { it.remove(word) }
        blocked.add(word.lowercase())
        changes++
    }

    @Synchronized
    fun isBlocked(word: String) = blocked.isNotEmpty() && word.lowercase() in blocked

    /** Bonus (en nats) d'un mot que vous employez souvent : jusqu'à ×12 de probabilité. */
    @Synchronized
    fun boost(word: String): Float {
        val n = usage[word] ?: words[word] ?: return 0f
        return minOf(2.5f, 0.6f * kotlin.math.ln(1f + n))
    }

    /** Une frappe validée puis effacée (corrigée à la main) : elle ne compte plus comme un emploi. */
    @Synchronized
    fun retract(word: String) {
        fun dec(m: HashMap<String, Int>) { val n = m[word] ?: return; if (n <= 1) m.remove(word) else m[word] = n - 1 }
        dec(words); dec(usage)
        changes++
    }

    /** La correction [typed] → [fixed] a été défaite. */
    @Synchronized
    fun refuse(typed: String, fixed: String) {
        val k = typed.lowercase() + '\t' + fixed.lowercase()
        refusals[k] = (refusals[k] ?: 0) + 1
        if (refusals.size > MAX_PAIRS) refusals.remove(refusals.minByOrNull { it.value }!!.key)
        // Une faute apprise dont la correction est défaite : on l'oublie.
        if (fixes[typed.lowercase()]?.first.equals(fixed, ignoreCase = true)) fixes.remove(typed.lowercase())
        changes++
    }

    /** La correction [typed] → [fixed], choisie dans la barre : un refus de moins. */
    @Synchronized
    fun accept(typed: String, fixed: String) {
        val k = typed.lowercase() + '\t' + fixed.lowercase()
        val n = refusals[k] ?: return
        if (n <= 1) refusals.remove(k) else refusals[k] = n - 1
        changes++
    }

    @Synchronized
    fun refusals(typed: String, fixed: String) = refusals[typed.lowercase() + '\t' + fixed.lowercase()] ?: 0

    /** Vous avez remplacé à la main la frappe [typed] par [fixed]. */
    @Synchronized
    fun fixed(typed: String, fixed: String) {
        val t = typed.lowercase()
        val old = fixes[t]
        fixes[t] = fixed to if (old != null && old.first == fixed) old.second + 1 else 1
        if (fixes.size > MAX_PAIRS) fixes.remove(fixes.minByOrNull { it.value.second }!!.key)
        changes++
    }

    /** Le mot que vous mettez d'habitude à la place de [typed], et combien de fois. */
    @Synchronized
    fun fixOf(typed: String): Pair<String, Int>? = if (fixes.isEmpty()) null else fixes[typed.lowercase()]

    /**
     * Garde la forme d'un tracé de [word]. Une forme presque pareille déjà gardée est remplacée
     * (c'est la même habitude) ; au plus [SHAPES_PER_WORD] par mot et [MAX_SHAPE_WORDS] mots.
     */
    @Synchronized
    fun addShape(word: String, shape: FloatArray) {
        if (shape.size != 2 * SHAPE_POINTS) return
        val l = shapes.getOrPut(word) { ArrayList() }
        l.removeAll { shapeDistance(it, shape) < SHAPE_SAME }
        l += shape
        while (l.size > SHAPES_PER_WORD) l.removeAt(0)
        while (shapes.size > MAX_SHAPE_WORDS) shapes.remove(shapes.keys.first())
        changes++
    }

    /** Oublie les formes de [word] proches de [shape] (le mot tracé a été effacé ou remplacé). */
    @Synchronized
    fun removeShapesNear(word: String, shape: FloatArray, within: Float) {
        val l = shapes[word] ?: return
        if (l.removeAll { shapeDistance(it, shape) < within }) changes++
        if (l.isEmpty()) shapes.remove(word)
    }

    @Synchronized
    fun forEachShape(f: (String, FloatArray) -> Unit) {
        for ((w, l) in shapes.entries.toList()) for (sh in l) f(w, sh)
    }

    val shapeCount: Int @Synchronized get() = shapes.values.sumOf { it.size }

    /** Nombre de fois où [word] a été validé (appris ou employé). */
    @Synchronized
    fun count(word: String) = usage[word] ?: words[word] ?: 0

    val refusalCount: Int @Synchronized get() = refusals.size
    val fixCount: Int @Synchronized get() = fixes.size

    @Synchronized
    fun touched(c: Char, dx: Float, dy: Float) {
        val t = touch.getOrPut(c) { FloatArray(3) }
        // Moyenne glissante lente : il faut une habitude, pas un accident.
        val a = if (t[2] < 20f) 1f / (t[2] + 1f) else 0.05f
        t[0] += a * (dx - t[0])
        t[1] += a * (dy - t[1])
        t[2] += 1f
        changes++
    }

    /** Écart appris, appliqué seulement après une vingtaine de frappes, et borné. */
    fun offsetX(c: Char): Float = offset(c, 0)
    fun offsetY(c: Char): Float = offset(c, 1)

    @Synchronized
    private fun offset(c: Char, axis: Int): Float {
        val t = touch[c] ?: return 0f
        if (t[2] < 20f) return 0f
        return t[axis].coerceIn(-0.35f, 0.35f)
    }

    @Synchronized
    fun clear() {
        words.clear(); usage.clear(); pairs.clear(); blocked.clear(); touch.clear(); refusals.clear(); fixes.clear(); shapes.clear(); changes++
    }

    @Synchronized
    fun isKnown(word: String) = (words[word] ?: 0) >= KNOWN

    @Synchronized
    fun forEachKnown(f: (String, Int) -> Unit) {
        for ((w, c) in words) if (c >= KNOWN) f(w, c)
    }

    @Synchronized
    fun nextOf(prev: String, f: (String, Int) -> Unit) {
        pairs[prev.lowercase()]?.forEach { (w, c) -> if (c >= KNOWN) f(w, c) }
    }

    /**
     * Texte simple, une entrée par ligne : w (mot appris), u (usage), p (enchaînement), b (oublié),
     * t (toucher), r (correction refusée), f (faute corrigée à la main), g (forme d'un tracé).
     */
    @Synchronized
    fun serialize(): String = buildString {
        for ((w, c) in words) append("w\t").append(w).append('\t').append(c).append('\n')
        for ((w, c) in usage) append("u\t").append(w).append('\t').append(c).append('\n')
        for (w in blocked) append("b\t").append(w).append('\n')
        for ((c, t) in touch) append("t\t").append(c).append('\t').append(t[0]).append('\t').append(t[1]).append('\t').append(t[2]).append('\n')
        for ((p, m) in pairs) for ((w, c) in m) append("p\t").append(p).append('\t').append(w).append('\t').append(c).append('\n')
        for ((k, n) in refusals) append("r\t").append(k).append('\t').append(n).append('\n')
        for ((t, f) in fixes) append("f\t").append(t).append('\t').append(f.first).append('\t').append(f.second).append('\n')
        for ((w, l) in shapes) for (sh in l) {
            append("g\t").append(w).append('\t')
            for (i in sh.indices) { if (i > 0) append(' '); append(Math.round(sh[i] * 100) / 100f) }
            append('\n')
        }
    }

    @Synchronized
    fun load(text: String) {
        words.clear(); usage.clear(); pairs.clear(); blocked.clear(); touch.clear(); refusals.clear(); fixes.clear(); shapes.clear()
        for (line in text.lineSequence()) {
            val f = line.split('\t')
            when {
                f.size == 3 && f[0] == "w" -> f[2].toIntOrNull()?.let { words[f[1]] = it }
                f.size == 3 && f[0] == "u" -> f[2].toIntOrNull()?.let { usage[f[1]] = it }
                f.size == 2 && f[0] == "b" -> blocked.add(f[1])
                f.size == 5 && f[0] == "t" && f[1].length == 1 ->
                    touch[f[1][0]] = floatArrayOf(f[2].toFloat(), f[3].toFloat(), f[4].toFloat())
                f.size == 4 && f[0] == "p" -> f[3].toIntOrNull()?.let { pairs.getOrPut(f[1]) { HashMap() }[f[2]] = it }
                f.size == 4 && f[0] == "r" -> f[3].toIntOrNull()?.let { refusals[f[1] + '\t' + f[2]] = it }
                f.size == 4 && f[0] == "f" -> f[3].toIntOrNull()?.let { fixes[f[1]] = f[2] to it }
                f.size == 3 && f[0] == "g" -> f[2].split(' ').mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 2 * SHAPE_POINTS }
                    ?.let { shapes.getOrPut(f[1]) { ArrayList() } += it.toFloatArray() }
            }
        }
    }

    companion object {
        const val KNOWN = 2
        const val MAX_WORDS = 20000
        const val MAX_NEXT = 30
        const val MAX_PAIRS = 500
        const val SHAPE_POINTS = 32
        const val SHAPES_PER_WORD = 3
        const val MAX_SHAPE_WORDS = 300
        /** Deux formes plus proches que ça (écart moyen, en touches) : la même. */
        const val SHAPE_SAME = 0.12f

        /** Écart moyen, en touches, entre deux formes de [SHAPE_POINTS] points. */
        fun shapeDistance(a: FloatArray, b: FloatArray): Float {
            var sum = 0f
            for (i in 0 until SHAPE_POINTS) {
                val dx = a[2 * i] - b[2 * i]; val dy = a[2 * i + 1] - b[2 * i + 1]
                sum += kotlin.math.sqrt(dx * dx + dy * dy)
            }
            return sum / SHAPE_POINTS
        }
    }
}
