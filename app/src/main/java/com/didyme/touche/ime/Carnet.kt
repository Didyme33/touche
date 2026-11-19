package com.didyme.touche.ime

import android.content.Context
import com.didyme.touche.clip.SecureFile
import com.didyme.touche.predict.Miss
import com.didyme.touche.predict.Misses

/**
 * Le carnet des ratés sur le téléphone : chiffré (AES-GCM, clé dans le Keystore), dans l'espace
 * privé du clavier. Lu et écrit hors du fil principal.
 */
object Carnet {
    private var misses: Misses? = null
    private var file: SecureFile? = null

    @Synchronized fun get(ctx: Context): Misses {
        misses?.let { return it }
        val f = SecureFile(ctx.applicationContext, "carnet.bin", "touche-carnet").also { file = it }
        return (f.read()?.let { Misses.parse(it) } ?: Misses()).also {
            it.prune(System.currentTimeMillis())
            misses = it
        }
    }

    @Synchronized fun add(ctx: Context, m: Miss) { get(ctx).add(m); save(ctx) }

    @Synchronized fun save(ctx: Context) {
        val m = get(ctx)
        file?.write(m.serialize())
    }

    @Synchronized fun clear(ctx: Context) { get(ctx).clear(); save(ctx) }
}
