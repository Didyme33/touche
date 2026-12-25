package com.didyme.touche.moteurs

import android.content.Context
import com.didyme.reserve.client.Reserve
import com.didyme.touche.BuildConfig
import java.io.File

/**
 * Quel Gemma employer. Le Gemma ordinaire tourne partout (CPU, ou GPU au choix). Celui de la puce d'IA
 * du Tensor G6 répond presque deux fois plus vite, mais ne tire pas ses mots au sort : « Autre version »
 * redonnait la même phrase. Elle reste donc au Gemma ordinaire, s'il est là.
 */
object Gemma {
    const val MODEL = "gemma-4-e2b-litert"
    /** Le même Gemma, préparé par Google pour la puce d'IA du Tensor G6. */
    const val CHIP = "gemma-4-e2b-g6"
    val ALL = setOf(MODEL, CHIP)

    /** Le Gemma à charger parmi [installed], null s'il n'y en a pas. [another] : pour « Autre version ». */
    fun choose(installed: Set<String>, chipOk: Boolean, another: Boolean): String? = when {
        another && MODEL in installed -> MODEL
        chipOk && CHIP in installed -> CHIP
        else -> MODEL.takeIf { it in installed }
    }

    fun guard(ctx: Context) = ChipGuard(File(ctx.noBackupFilesDir, "puce-ia"), BuildConfig.VERSION_CODE)

    /** Ce téléphone a la puce (le catalogue ne garde ce modèle que là), et elle n'a pas planté deux fois de suite. */
    fun chipOk(ctx: Context) = CHIP in Catalog.get(ctx) && !guard(ctx).blocked()

    fun installed(ctx: Context) = choose(Models.installed(ctx), chipOk(ctx), false) != null

    /** Le Gemma à proposer quand aucun n'est là : celui de la puce, si ce téléphone et Réserve le connaissent. */
    fun toInstall(ctx: Context): String =
        if (chipOk(ctx) && (if (Reserve.available(ctx)) knownToReserve(ctx) else BuildConfig.AUTONOMOUS)) CHIP else MODEL

    /** Une version plus ancienne de Réserve ignore ce modèle : elle ne saurait pas l'installer. */
    private fun knownToReserve(ctx: Context): Boolean = try {
        ctx.contentResolver.query(Reserve.MODELS, null, null, null, null)?.use { c ->
            val id = c.getColumnIndexOrThrow("id")
            generateSequence { if (c.moveToNext()) c.getString(id) else null }.any { it == CHIP }
        } ?: false
    } catch (_: Exception) { false }
}
