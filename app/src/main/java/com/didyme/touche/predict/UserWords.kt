package com.didyme.touche.predict

/**
 * Ce que Touche apprend de vous : les mots absents des dictionnaires (proposés à partir de la
 * deuxième fois), et les enchaînements de mots que vous utilisez. Gardé sur le téléphone, chiffré
 * par [UserStore] ; jamais appris dans un champ mot de passe ou en navigation privée.
 */
class UserWords {
    private val words = HashMap<String, Int>()
    private val pairs = HashMap<String, HashMap<String, Int>>()

    @Volatile var changes = 0
        private set

    val size: Int @Synchronized get() = words.count { it.value >= KNOWN }

    @Synchronized
    fun learn(word: String, prev: String?, known: Boolean) {
        if (word.length < 2 || word.length > 40) return
        if (!known) words[word] = (words[word] ?: 0) + 1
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

    @Synchronized
    fun forget(word: String) {
        words.remove(word)
        pairs.values.forEach { it.remove(word) }
        changes++
    }

    @Synchronized
    fun clear() {
        words.clear(); pairs.clear(); changes++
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

    /** Texte simple : « w\tmot\tn » et « p\tavant\tmot\tn », une entrée par ligne. */
    @Synchronized
    fun serialize(): String = buildString {
        for ((w, c) in words) append("w\t").append(w).append('\t').append(c).append('\n')
        for ((p, m) in pairs) for ((w, c) in m) append("p\t").append(p).append('\t').append(w).append('\t').append(c).append('\n')
    }

    @Synchronized
    fun load(text: String) {
        words.clear(); pairs.clear()
        for (line in text.lineSequence()) {
            val f = line.split('\t')
            when {
                f.size == 3 && f[0] == "w" -> f[2].toIntOrNull()?.let { words[f[1]] = it }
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
