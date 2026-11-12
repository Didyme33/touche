package com.didyme.touche.moteurs

import android.content.Context
import org.json.JSONArray

/** Un modèle du catalogue de Réserve (`assets/catalog.json`, le même que Réserve et Verbatim). */
class ModelSpec(val id: String, val kind: String, val engine: String, val languages: List<String>, val sizeBytes: Long, val files: Map<String, String>) {
    fun path(role: String): String = files[role] ?: error("$id : fichier « $role » absent du catalogue")
}

object Catalog {
    @Volatile private var all: Map<String, ModelSpec>? = null

    fun get(ctx: Context): Map<String, ModelSpec> = all ?: synchronized(this) {
        all ?: parse(ctx.assets.open("catalog.json").bufferedReader().use { it.readText() }).also { all = it }
    }

    fun parse(json: String): Map<String, ModelSpec> {
        val arr = JSONArray(json)
        return (0 until arr.length()).associate { i ->
            val o = arr.getJSONObject(i)
            val langs = o.getJSONArray("languages")
            val files = o.getJSONArray("files")
            val m = ModelSpec(
                o.getString("id"), o.optString("kind", "asr"), o.getString("engine"),
                (0 until langs.length()).map { langs.getString(it) }, o.getLong("sizeBytes"),
                (0 until files.length()).associate { files.getJSONObject(it).let { f -> f.getString("role") to f.getString("path") } },
            )
            m.id to m
        }
    }

    /** Les modèles de traduction de src→tgt : un, ou deux par l'anglais. */
    fun translation(models: Map<String, ModelSpec>, src: String, tgt: String): List<String> = when {
        src == tgt -> emptyList()
        src == "en" || tgt == "en" -> listOf("bergamot-$src-$tgt")
        else -> listOf("bergamot-$src-en", "bergamot-en-$tgt")
    }.filter { it in models }

    /** Les modèles de la dictée en [lang] : Parakeet (relit chaque phrase), et Kroko s'il existe (texte en direct). */
    fun dictation(models: Map<String, ModelSpec>, lang: String): List<String> =
        listOfNotNull(PARAKEET, "kroko-$lang".takeIf { it in models })

    const val PARAKEET = "parakeet-v3"
}
