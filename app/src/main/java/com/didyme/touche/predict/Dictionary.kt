package com.didyme.touche.predict

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

/**
 * Un dictionnaire construit par `dict-src/build_dict.py`. L'arbre et les mots suivants, parcourus
 * des milliers de fois par lettre, sont recopiés dans des tableaux (≈ 8 Mo pour le français) :
 * sur Android, chaque lecture d'un fichier projeté passe par un appel natif, dix fois plus lent
 * que sur PC. Les mots eux-mêmes, lus seulement pour les meilleurs candidats, restent dans le
 * fichier projeté. Lectures seules : sûr entre fils.
 *
 * Les mots sont rangés dans un arbre de préfixes sur leur **clé** (minuscules, sans accents ni
 * apostrophes ni traits d'union) : « ete » mène à « été », « jai » à « j'ai ».
 */
class Dictionary(buffer: ByteBuffer, val lang: String) {

    private val b: ByteBuffer = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)

    val wordCount: Int
    val nodeCount: Int
    private val oStarts: Int
    private val oBlob: Int
    private val oCost: Int
    private val oFlags: Int
    private val oLetter: Int
    private val oChildStart: Int
    private val oChildCount: Int
    private val oListStart: Int
    private val oListCount: Int
    private val oBest: Int
    private val oList: Int
    private val oNextStart: Int
    private val oNext: Int
    private val oNextCost: Int

    private val letters: CharArray
    private val childStarts: IntArray
    private val childCounts: ShortArray
    private val listStarts: IntArray
    private val listCounts: ByteArray
    private val bests: ByteArray
    private val lists: IntArray
    private val costs: ByteArray
    private val flags: ByteArray
    private val nextStarts: IntArray
    private val nexts: IntArray
    private val nextCosts: ByteArray

    init {
        require(b.getInt(0) == 0x43494454) { "Pas un dictionnaire Touche" } // "TDIC"
        require(b.getInt(4) == 1) { "Version de dictionnaire inconnue" }
        val n = b.getInt(8)
        val nn = b.getInt(12)
        val nl = b.getInt(16)
        val nb = b.getInt(20)
        wordCount = n
        nodeCount = nn
        var o = 24
        oStarts = o; o += 4 * (n + 1)
        oBlob = o; o += align(b.getInt(oStarts + 4 * n))
        oCost = o; o += align(n)
        oFlags = o; o += align(n)
        oLetter = o; o += align(2 * nn)
        oChildStart = o; o += 4 * nn
        oChildCount = o; o += align(2 * nn)
        oListStart = o; o += 4 * nn
        oListCount = o; o += align(nn)
        oBest = o; o += align(nn)
        oList = o; o += 4 * nl
        oNextStart = o; o += 4 * (n + 2)
        oNext = o; o += 4 * nb
        oNextCost = o

        letters = CharArray(nn).also { at(oLetter).asCharBuffer().get(it) }
        childStarts = IntArray(nn).also { at(oChildStart).asIntBuffer().get(it) }
        childCounts = ShortArray(nn).also { at(oChildCount).asShortBuffer().get(it) }
        listStarts = IntArray(nn).also { at(oListStart).asIntBuffer().get(it) }
        listCounts = ByteArray(nn).also { at(oListCount).get(it) }
        bests = ByteArray(nn).also { at(oBest).get(it) }
        lists = IntArray(nl).also { at(oList).asIntBuffer().get(it) }
        costs = ByteArray(n).also { at(oCost).get(it) }
        flags = ByteArray(n).also { at(oFlags).get(it) }
        nextStarts = IntArray(n + 2).also { at(oNextStart).asIntBuffer().get(it) }
        nexts = IntArray(nb).also { at(oNext).asIntBuffer().get(it) }
        nextCosts = ByteArray(nb).also { at(oNextCost).get(it) }
    }

    /** Vue du fichier à partir de [offset], pour une copie en bloc. */
    private fun at(offset: Int): ByteBuffer =
        b.duplicate().order(ByteOrder.LITTLE_ENDIAN).position(offset) as ByteBuffer

    private fun align(v: Int) = (v + 3) and 3.inv()

    // --- Mots --------------------------------------------------------------------------------

    fun word(i: Int): String {
        val s = b.getInt(oStarts + 4 * i)
        val e = b.getInt(oStarts + 4 * (i + 1))
        val bytes = ByteArray(e - s)
        at(oBlob + s).get(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    /** Coût du mot seul : −ln p, en nats. */
    fun cost(i: Int): Float = (costs[i].toInt() and 0xFF) / Q

    fun isOffensive(i: Int) = flags[i].toInt() and 1 != 0

    // --- Arbre --------------------------------------------------------------------------------

    fun letter(node: Int): Char = letters[node]
    fun childStart(node: Int) = childStarts[node]
    fun childCount(node: Int) = childCounts[node].toInt() and 0xFFFF
    fun listStart(node: Int) = listStarts[node]
    fun listCount(node: Int) = listCounts[node].toInt() and 0xFF
    fun listWord(k: Int) = lists[k]
    /** Meilleur coût de mot (non grossier) dans ce sous-arbre, en nats. */
    fun best(node: Int): Float = (bests[node].toInt() and 0xFF) / Q

    /** Enfant portant [c], ou -1. Les enfants sont triés : recherche dichotomique. */
    fun child(node: Int, c: Char): Int {
        var lo = childStart(node)
        var hi = lo + childCount(node) - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val m = letter(mid)
            when {
                m < c -> lo = mid + 1
                m > c -> hi = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    /** Nœud de la clé, ou -1. */
    /**
     * Les nœuds de l'arbre après lesquels un mot a une apostrophe (« d » pour « d'appoint »,
     * « don » pour « don't ») : le geste n'essaie le détour par la touche ' que là. Un parcours
     * des octets des mots, une fois.
     */
    val apostropheNodes: java.util.BitSet by lazy {
        val set = java.util.BitSet(nodeCount)
        val blob = oBlob
        val prefix = StringBuilder()
        for (i in 0 until wordCount) {
            val s = b.getInt(oStarts + 4 * i)
            val e = b.getInt(oStarts + 4 * (i + 1))
            var ap = -1
            for (k in s until e) {
                val c = b.get(blob + k).toInt()
                // ' (0x27) ou ’ (E2 80 99).
                if (c == 0x27 || c == 0xE2.toByte().toInt() && k + 2 < e && b.get(blob + k + 1).toInt() == 0x80.toByte().toInt() && b.get(blob + k + 2).toInt() == 0x99.toByte().toInt()) { ap = k; break }
            }
            if (ap <= s) continue
            val bytes = ByteArray(ap - s)
            for (k in s until ap) bytes[k - s] = b.get(blob + k)
            prefix.setLength(0); prefix.append(String(bytes, Charsets.UTF_8))
            val node = nodeOf(keyOf(prefix))
            if (node > 0) set.set(node)
        }
        set
    }

    fun nodeOf(key: CharSequence): Int {
        var node = 0
        for (c in key) {
            node = child(node, c)
            if (node < 0) return -1
        }
        return node
    }

    /** Index du mot écrit exactement ainsi (casse comprise, puis sans la casse), ou -1. */
    fun find(word: String): Int {
        val node = nodeOf(keyOf(word))
        if (node < 0) return -1
        val s = listStart(node)
        var loose = -1
        for (k in s until s + listCount(node)) {
            val w = word(listWord(k))
            if (w == word) return listWord(k)
            if (loose < 0 && w.equals(word, ignoreCase = true)) loose = listWord(k)
        }
        return loose
    }

    // --- Mots suivants -------------------------------------------------------------------------

    /** Indice du contexte « début de phrase » pour [nextOf] et [nextCost]. */
    val sentenceStart get() = wordCount

    fun nextOf(prev: Int, out: (word: Int, cost: Float) -> Unit) {
        for (k in nextStarts[prev] until nextStarts[prev + 1]) out(nexts[k], (nextCosts[k].toInt() and 0xFF) / Q)
    }

    /** Coût de [word] juste après [prev] (−ln p(word | prev)), ou NaN si ce couple n'est pas connu. */
    fun nextCost(prev: Int, word: Int): Float {
        var lo = nextStarts[prev]
        var hi = nextStarts[prev + 1] - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val w = nexts[mid]
            when {
                w < word -> lo = mid + 1
                w > word -> hi = mid - 1
                else -> return (nextCosts[mid].toInt() and 0xFF) / Q
            }
        }
        return Float.NaN
    }

    companion object {
        const val Q = 12f

        /** La clé de recherche d'un mot (même règle que `key_of` dans build_dict.py). */
        fun keyOf(word: CharSequence): String {
            val sb = StringBuilder(word.length)
            for (ch in word) {
                when (val c = ch.lowercaseChar()) {
                    '\'', '’', '-' -> {}
                    'œ' -> sb.append("oe")
                    'æ' -> sb.append("ae")
                    'ß' -> sb.append("ss")
                    else -> if (c < 'À') sb.append(c) else sb.append(stripAccent(c))
                }
            }
            return sb.toString()
        }

        private fun stripAccent(c: Char): String {
            val d = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
            val sb = StringBuilder()
            for (x in d) if (Character.getType(x) != Character.NON_SPACING_MARK.toInt()) sb.append(x)
            return sb.toString()
        }
    }
}
