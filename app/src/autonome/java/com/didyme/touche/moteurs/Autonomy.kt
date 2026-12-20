package com.didyme.touche.moteurs

import android.content.Context

/** Version autonome : Touche télécharge ses modèles quand Réserve n'est pas là. */
object Autonomy {
    fun downloads(ctx: Context): DownloadQueue = ModelDownloads.get(ctx)
}
