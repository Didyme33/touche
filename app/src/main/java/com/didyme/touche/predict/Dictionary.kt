package com.didyme.touche.predict

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

/**
 * Un dictionnaire construit par `dict-src/build_dict.py`, lu directement dans le fichier projeté
 * en mémoire : rien n'est recopié au chargement, et les lectures sont sûres entre fils (lectures
 * absolues seulement).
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
    }

    private fun align(v: Int) = (v + 3) and 3.inv()

    // --- Mots --------------------------------------------------------------------------------

    fun word(i: Int): String {
        val s = b.getInt(oStarts + 4 * i)
        val e = b.getInt(oStarts + 4 * (i + 1))
        val bytes = ByteArray(e - s)
        for (k in bytes.indices) bytes[k] = b.get(oBlob + s + k)
        return String(bytes, Charsets.UTF_8)
    }

    /** Coût du mot seul : −ln p, en nats. */
    fun cost(i: Int): Float = (b.get(oCost + i).toInt() and 0xFF) / Q

    fun isOffensive(i: Int) = b.get(oFlags + i).toInt() and 1 != 0

    // --- Arbre --------------------------------------------------------------------------------

    fun letter(node: Int): Char = b.getShort(oLetter + 2 * node).toInt().toChar()
    fun childStart(node: Int) = b.getInt(oChildStart + 4 * node)
    fun childCount(node: Int) = b.getShort(oChildCount + 2 * node).toInt() and 0xFFFF
    fun listStart(node: Int) = b.getInt(oListStart + 4 * node)
    fun listCount(node: Int) = b.get(oListCount + node).toInt() and 0xFF
    fun listWord(k: Int) = b.getInt(oList + 4 * k)
    /** Meilleur coût de mot (non grossier) dans ce sous-arbre, en nats. */
    fun best(node: Int): Float = (b.get(oBest + node).toInt() and 0xFF) / Q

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
        val s = b.getInt(oNextStart + 4 * prev)
        val e = b.getInt(oNextStart + 4 * (prev + 1))
        for (k in s until e) out(b.getInt(oNext + 4 * k), (b.get(oNextCost + k).toInt() and 0xFF) / Q)
    }

    /** Coût de [word] juste après [prev] (−ln p(word | prev)), ou NaN si ce couple n'est pas connu. */
    fun nextCost(prev: Int, word: Int): Float {
        var lo = b.getInt(oNextStart + 4 * prev)
        var hi = b.getInt(oNextStart + 4 * (prev + 1)) - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val w = b.getInt(oNext + 4 * mid)
            when {
                w < word -> lo = mid + 1
                w > word -> hi = mid - 1
                else -> return (b.get(oNextCost + mid).toInt() and 0xFF) / Q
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
