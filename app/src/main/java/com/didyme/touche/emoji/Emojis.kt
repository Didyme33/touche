package com.didyme.touche.emoji

import com.didyme.touche.predict.Dictionary

/** Un emoji, sa catégorie (1 à 9, ordre Unicode), son nom et ses mots clés. */
class Emoji(
    val group: Int,
    val text: String,
    val name: String,
    val keywordsFr: List<String>,
    val keywordsEn: List<String>,
    /** Variantes de couleur de peau. */
    val variants: List<String>,
)

/**
 * Les emoji embarqués (`assets/emoji/emoji.tsv`, construit par `dict-src/build_emoji.py` depuis
 * Unicode et CLDR), et la recherche par mots clés, en français puis en anglais, sans accents.
 */
class Emojis(tsv: String, private val supported: (String) -> Boolean = { true }) {

    val all: List<Emoji> = tsv.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 5) return@mapNotNull null
        val e = Emoji(
            f[0].toIntOrNull() ?: return@mapNotNull null, f[1], f[2],
            f[3].split('|').filter { it.isNotEmpty() },
            f[4].split('|').filter { it.isNotEmpty() },
            f.getOrNull(5)?.split(' ')?.filter { it.isNotEmpty() } ?: emptyList(),
        )
        // Seulement ce que la police du téléphone sait dessiner (pas de carrés vides).
        if (supported(e.text)) e else null
    }.toList()

    private val byGroup: Map<Int, List<Emoji>> = all.groupBy { it.group }
    private val byText: Map<String, Emoji> = all.associateBy { it.text }
    /** Variante de couleur de peau → emoji de base. */
    private val baseByVariant: Map<String, String> = HashMap<String, String>().also { m ->
        for (e in all) for (v in e.variants) m[v] = e.text
    }
    private val tonesCache = HashMap<String, List<String>>()

    /** Clés de recherche (sans accents), précalculées. */
    private val keysFr = all.map { e -> e.keywordsFr.map { norm(it) } }
    private val keysEn = all.map { e -> e.keywordsEn.map { norm(it) } }

    fun group(g: Int): List<Emoji> = byGroup[g] ?: emptyList()
    fun find(text: String): Emoji? = byText[text]

    /** L'emoji de base d'une variante de couleur de peau (lui-même s'il n'en est pas une). */
    fun baseOf(text: String): String = baseByVariant[text] ?: text

    /**
     * Les cinq couleurs de peau proposées pour [base], de la plus claire à la plus foncée. Pour
     * les emoji à plusieurs personnes (25 combinaisons), seulement celles d'une seule couleur.
     * Vide si l'emoji n'a pas de variantes ou si la police ne sait pas les dessiner.
     */
    fun tones(base: String): List<String> = synchronized(tonesCache) {
        tonesCache.getOrPut(base) {
            val e = byText[base] ?: return@getOrPut emptyList()
            e.variants.filter { v ->
                v.codePoints().filter { it in TONE_FIRST..TONE_LAST }.distinct().count() == 1L && supported(v)
            }.takeIf { it.size == 5 } ?: emptyList()
        }
    }

    /**
     * Emoji correspondant à [query] : mot clé exact d'abord, puis mot clé qui commence par la
     * recherche, puis mot clé qui la contient ; le français avant l'anglais.
     */
    fun search(query: String, max: Int = 40): List<Emoji> {
        val q = norm(query).trim()
        if (q.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<Int, Int>>()
        for (i in all.indices) {
            var best = Int.MAX_VALUE
            for ((lang, keys) in listOf(0 to keysFr[i], 1 to keysEn[i])) {
                for (k in keys) {
                    val s = when {
                        k == q -> 0
                        // Un mot clé court est plus parlant : « cœurs » avant « cœur avec ruban ».
                        k.startsWith(q) -> 10 + minOf(9, (k.length - q.length) / 2)
                        k.split(' ', '-').any { it.startsWith(q) } -> 20
                        q.length >= 3 && k.contains(q) -> 30
                        else -> continue
                    } + lang * 5
                    if (s < best) best = s
                }
            }
            if (best != Int.MAX_VALUE) scored += best to i
        }
        // À score égal, l'ordre Unicode (les emoji les plus courants viennent en premier).
        return scored.sortedWith(compareBy({ it.first }, { it.second })).take(max).map { all[it.second] }
    }

    companion object {
        /** Modificateurs de couleur de peau (Fitzpatrick 1-2 à 6). */
        const val TONE_FIRST = 0x1F3FB
        const val TONE_LAST = 0x1F3FF

        /** Catégories affichées, avec l'emoji qui les représente (points de code). */
        val GROUP_ICONS = intArrayOf(0x1F600, 0x1F44B, 0x1F43B, 0x1F354, 0x26BD, 0x1F697, 0x1F4A1, 0x2764, 0x1F3C1)

        /** Minuscules sans accents ; l'apostrophe devient une espace (« s'il » → « s il »). */
        fun norm(s: String) = Dictionary.keyOf(s.replace('\'', ' ').replace('’', ' '))
    }
}
