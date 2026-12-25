package com.didyme.touche.moteurs

import android.content.Context
import android.os.Build
import org.json.JSONArray

/**
 * Un modèle du catalogue de Réserve (`assets/catalog.json`, copie exacte de celui de Réserve : les
 * adresses y sont épinglées sur une version, pour que la version autonome télécharge le même fichier).
 */
class ModelSpec(
    val id: String, val name: String, val kind: String, val engine: String, val languages: List<String>, val sizeBytes: Long,
    /** Les fichiers : rôle, chemin, adresse épinglée, taille et empreinte (téléchargement de la version autonome). */
    val entries: List<ModelFile>,
    /** Fait pour une seule puce (« Tensor G6 ») ; null : pour tous les téléphones. */
    val soc: String? = null,
) {
    val files: Map<String, String> = entries.associate { it.role to it.path }

    fun path(role: String): String = files[role] ?: error("$id : fichier « $role » absent du catalogue")
}

class ModelFile(val role: String, val path: String, val url: String, val size: Long, val sha256: String)

object Catalog {
    @Volatile private var all: Map<String, ModelSpec>? = null

    fun get(ctx: Context): Map<String, ModelSpec> = all ?: synchronized(this) {
        all ?: forDevice(parse(ctx.assets.open("catalog.json").bufferedReader().use { it.readText() }), if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "").also { all = it }
    }

    /** Sans les modèles faits pour une autre puce que [soc]. */
    fun forDevice(all: Map<String, ModelSpec>, soc: String) = all.filterValues { it.soc == null || it.soc == soc }

    fun parse(json: String): Map<String, ModelSpec> {
        val arr = JSONArray(json)
        return (0 until arr.length()).associate { i ->
            val o = arr.getJSONObject(i)
            val langs = o.getJSONArray("languages")
            val files = o.getJSONArray("files")
            val m = ModelSpec(
                o.getString("id"), o.optString("name", o.getString("id")), o.optString("kind", "asr"), o.getString("engine"),
                (0 until langs.length()).map { langs.getString(it) }, o.getLong("sizeBytes"),
                (0 until files.length()).map { files.getJSONObject(it).let { f ->
                    ModelFile(f.getString("role"), f.getString("path"), f.getString("url"), f.getLong("size"), f.getString("sha256"))
                } },
                o.optString("soc").ifEmpty { null },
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
