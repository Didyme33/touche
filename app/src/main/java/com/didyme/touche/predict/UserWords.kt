package com.didyme.touche.predict

/**
 * Ce que Touche apprend de vous, gardé sur le téléphone et chiffré par [UserStore] ; jamais appris
 * dans un champ mot de passe ou en navigation privée :
 * - les mots absents des dictionnaires (proposés à partir de la deuxième fois) ;
 * - les mots que vous employez souvent, qui montent dans les suggestions ;
 * - les enchaînements de mots que vous utilisez ;
 * - où tombe votre doigt sur chaque touche ;
 * - les mots que vous avez demandé d'oublier.
 */
class UserWords {
    private val words = HashMap<String, Int>()
    private val usage = HashMap<String, Int>()
    private val pairs = HashMap<String, HashMap<String, Int>>()
    private val blocked = HashSet<String>()
    /** Par lettre : écart moyen du toucher au centre de la touche (en largeurs de touche), et nombre. */
    private val touch = HashMap<Char, FloatArray>()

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
        words.clear(); usage.clear(); pairs.clear(); blocked.clear(); touch.clear(); changes++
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

    /** Texte simple, une entrée par ligne : w (mot appris), u (usage), p (enchaînement), b (oublié), t (toucher). */
    @Synchronized
    fun serialize(): String = buildString {
        for ((w, c) in words) append("w\t").append(w).append('\t').append(c).append('\n')
        for ((w, c) in usage) append("u\t").append(w).append('\t').append(c).append('\n')
        for (w in blocked) append("b\t").append(w).append('\n')
        for ((c, t) in touch) append("t\t").append(c).append('\t').append(t[0]).append('\t').append(t[1]).append('\t').append(t[2]).append('\n')
        for ((p, m) in pairs) for ((w, c) in m) append("p\t").append(p).append('\t').append(w).append('\t').append(c).append('\n')
    }

    @Synchronized
    fun load(text: String) {
        words.clear(); usage.clear(); pairs.clear(); blocked.clear(); touch.clear()
        for (line in text.lineSequence()) {
            val f = line.split('\t')
            when {
                f.size == 3 && f[0] == "w" -> f[2].toIntOrNull()?.let { words[f[1]] = it }
                f.size == 3 && f[0] == "u" -> f[2].toIntOrNull()?.let { usage[f[1]] = it }
                f.size == 2 && f[0] == "b" -> blocked.add(f[1])
                f.size == 5 && f[0] == "t" && f[1].length == 1 ->
                    touch[f[1][0]] = floatArrayOf(f[2].toFloat(), f[3].toFloat(), f[4].toFloat())
                f.size == 4 && f[0] == "p" -> f[3].toIntOrNull()?.let { pairs.getOrPut(f[1]) { HashMap() }[f[2]] = it }
            }
        }
    }

    companion object {
        const val KNOWN = 2
        const val MAX_WORDS = 20000
        const val MAX_NEXT = 30
    }
}
