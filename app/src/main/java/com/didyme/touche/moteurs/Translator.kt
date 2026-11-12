package com.didyme.touche.moteurs

import android.content.Context
import com.didyme.verbatim.engine.Bergamot

/**
 * Traduction par Bergamot (moteur de Firefox Translations), modèles empruntés à Réserve : un
 * modèle par sens X↔EN, les autres paires passent par l'anglais. Mêmes réglages que Verbatim.
 */
class Translator(private val ctx: Context) {
    private val service by lazy { Bergamot.nativeService(256) }
    private val loaded = HashMap<String, Long>()

    /** Les modèles qui manquent pour src→tgt (vide : prêt). */
    fun missing(src: String, tgt: String, installed: Set<String>): List<String> =
        Catalog.translation(Catalog.get(ctx), src, tgt).filterNot { it in installed }

    /** Traduit des phrases (ordre et nombre conservés). */
    fun translate(texts: List<String>, src: String, tgt: String): List<String> {
        if (texts.isEmpty() || src == tgt) return texts
        val route = Catalog.translation(Catalog.get(ctx), src, tgt)
        val arr = texts.toTypedArray()
        return when (route.size) {
            1 -> Bergamot.nativeTranslate(service, load(route[0]), arr).toList()
            2 -> Bergamot.nativePivot(service, load(route[0]), load(route[1]), arr).toList()
            else -> error("Paire non prise en charge : $src→$tgt")
        }
    }

    private fun load(id: String): Long = loaded.getOrPut(id) {
        val m = Catalog.get(ctx).getValue(id)
        val dir = Lend.dir(ctx, m, "Traduction")
        Bergamot.nativeLoad("""
            models: [$dir/${m.path("model")}]
            vocabs: [$dir/${m.path("vocab")}, $dir/${m.path("vocab")}]
            shortlist: [$dir/${m.path("shortlist")}, false]
            beam-size: 1
            normalize: 1.0
            word-penalty: 0
            max-length-break: 128
            mini-batch-words: 1024
            workspaces: 128
            max-length-factor: 2.0
            skip-cost: true
            cpu-threads: 0
            quiet: true
            quiet-translation: true
            gemm-precision: int8shiftAlphaAll
            alignment: soft
        """.trimIndent())
    }

    /** Libère les modèles (≈ 40 Mo chacun). */
    fun unload() { loaded.values.forEach(Bergamot::nativeFree); loaded.clear() }

    companion object {
        /** Découpe un texte en phrases (Bergamot traduit phrase par phrase), en gardant les séparateurs. */
        fun sentences(text: String): List<String> {
            val out = ArrayList<String>()
            val sb = StringBuilder()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                sb.append(c)
                if ((c == '.' || c == '!' || c == '?' || c == '\n') && (i + 1 >= text.length || text[i + 1].isWhitespace())) {
                    out += sb.toString(); sb.clear()
                }
                i++
            }
            if (sb.isNotEmpty()) out += sb.toString()
            return out
        }
    }
}
