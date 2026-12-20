package com.didyme.touche.moteurs

/** L'état du téléchargement d'un modèle (version autonome). */
data class Download(
    val done: Long,
    val running: Boolean,
    val waitingNetwork: Boolean = false,
    val error: String? = null,
)

/**
 * La file de téléchargement de la version autonome ; absente de la version « reserve »
 * ([Autonomy.downloads] y vaut null), qui n'a pas le réseau.
 */
interface DownloadQueue {
    fun enqueue(models: List<ModelSpec>)
    fun cancel(id: String)
    fun snapshot(): Map<String, Download>
    /** Appelé sur le fil principal à chaque changement. */
    fun addListener(l: () -> Unit)
    fun removeListener(l: () -> Unit)
}
