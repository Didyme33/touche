package com.didyme.touche.moteurs

import android.content.Context
import com.didyme.reserve.client.Reserve
import com.didyme.reserve.client.ReserveFs

/**
 * Le dossier d'un modèle pour les moteurs, dans le processus `:moteurs` seulement. Téléchargé par
 * Touche (version autonome) : son dossier. Sinon, emprunté à Réserve : ses fichiers apparaissent
 * sous `/reserve/<id>/…` (couche native ReserveFs, branchée sur la bibliothèque du moteur).
 */
object Lend {
    private val lent = HashSet<String>()
    private val hooked = HashSet<String>()

    @Synchronized fun dir(ctx: Context, m: ModelSpec, purpose: String): String {
        // Téléchargé par Touche (version autonome) : un dossier ordinaire, rien à emprunter.
        if (Models.isLocal(ctx, m.id)) return Models.dir(ctx, m.id).path
        val libs = when (m.engine) {
            "bergamot" -> listOf("bergamot-jni")
            // Depuis LiteRT-LM 0.20, les poids externes sont lus par libLiteRt.so : on la branche aussi.
            "litert" -> listOf("LiteRt", "litertlm_jni")
            else -> listOf("onnxruntime", "sherpa-onnx-jni")
        }
        for (lib in libs) if (hooked.add(lib)) { System.loadLibrary(lib); ReserveFs.hook("lib$lib.so") }
        if (lent.add(m.id)) {
            try { Reserve.lend(ctx, m.id, purpose) } catch (e: Exception) { lent.remove(m.id); throw e }
        }
        return "/reserve/${m.id}"
    }

    /** Réserve a changé (modèle réinstallé ou supprimé) : on empruntera à nouveau. */
    @Synchronized fun forget() = lent.clear()
}
