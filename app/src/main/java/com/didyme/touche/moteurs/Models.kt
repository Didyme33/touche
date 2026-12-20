package com.didyme.touche.moteurs

import android.content.Context
import com.didyme.reserve.client.Reserve
import java.io.File
import java.security.MessageDigest

/**
 * Où sont les modèles : téléchargés par Touche (version autonome, `files/models/<id>/`, complets
 * une fois le témoin `.ok` écrit) ou prêtés par Réserve. Un modèle présent ici passe avant Réserve.
 * La version « reserve » ne télécharge jamais rien : pour elle, seule Réserve compte.
 */
object Models {
    fun dir(ctx: Context, id: String) = File(ctx.filesDir, "models/$id")

    fun isLocal(ctx: Context, id: String) = File(dir(ctx, id), ".ok").exists()

    /** Les modèles téléchargés par Touche. */
    fun local(ctx: Context): Set<String> =
        File(ctx.filesDir, "models").listFiles()?.filter { File(it, ".ok").exists() }?.map { it.name }?.toSet().orEmpty()

    /** Tout ce que les moteurs peuvent ouvrir : téléchargé ici, ou dans Réserve. */
    fun installed(ctx: Context): Set<String> = local(ctx) + Reserve.installed(ctx)

    /** Octets déjà reçus (fichiers complets et partiels), pour reprendre là où on en était. */
    fun bytesPresent(ctx: Context, m: ModelSpec): Long {
        val d = dir(ctx, m.id)
        return m.entries.sumOf { f ->
            File(d, f.path).takeIf { it.exists() }?.length() ?: File(d, f.path + ".part").takeIf { it.exists() }?.length() ?: 0L
        }
    }

    fun delete(ctx: Context, id: String) { dir(ctx, id).deleteRecursively() }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
