package com.didyme.touche.bench

import java.util.Locale

/** Une série de mesures en nanosecondes, gardée dans un anneau de taille fixe (aucune allocation). */
class Samples(capacity: Int = 4096) {
    private val ring = LongArray(capacity)
    private var next = 0
    var count = 0
        private set

    @Synchronized fun add(ns: Long) {
        ring[next] = ns
        next = (next + 1) % ring.size
        if (count < ring.size) count++
    }

    @Synchronized fun clear() { next = 0; count = 0 }

    @Synchronized fun sorted(): LongArray = ring.copyOf(count).also { it.sort() }

    fun last(): Long? = synchronized(this) {
        if (count == 0) null else ring[(next - 1 + ring.size) % ring.size]
    }

    companion object {
        /** Percentile (0..100) d'un tableau trié, par le rang le plus proche. */
        fun percentile(sorted: LongArray, p: Int): Long {
            if (sorted.isEmpty()) return 0
            val rank = Math.ceil(p / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size)
            return sorted[rank - 1]
        }
    }
}

/**
 * Le banc de fluidité (règle R5). Le clavier y dépose ses mesures pendant qu'on tape ;
 * l'écran Banc de l'app en fait un rapport à copier. Rien ne quitte le téléphone.
 */
object Bench {
    /** Du toucher (horodatage du système) au début du dessin de la touche enfoncée. */
    val touchToDraw = Samples()
    /** Part d'Android : du toucher à sa réception par Touche. */
    val dispatch = Samples()
    /** Part de Touche : de la réception du toucher au début du dessin. */
    val receiveToDraw = Samples()
    /** Calcul des suggestions pour une lettre. */
    val suggest = Samples()
    /** Temps des actions du clavier sur le fil principal (lettre, espace, effacement, choix). */
    val action = Samples()
    /** Saisie gestuelle : du lever du doigt au mot écrit. */
    val gesture = Samples()
    /** Saisie gestuelle : le calcul seul (fil des suggestions). */
    val gestureDecode = Samples()
    /** Mots tracés, et ceux changés ensuite (autre choix de la barre, ou ⌫). */
    @Volatile var gestures = 0
    @Volatile var gesturesChanged = 0

    /**
     * Les 20 dernières corrections automatiques (« tapé → mis », et si ⌫ l'a annulée), pour
     * comprendre une correction gênante. En mémoire seulement, effacé avec les mesures.
     */
    private val corrections = ArrayDeque<String>()

    @Synchronized fun corrected(typed: String, final: String) {
        if (corrections.size == 20) corrections.removeFirst()
        corrections.addLast("$typed → $final")
    }

    @Synchronized fun reverted(typed: String, final: String) {
        val i = corrections.lastIndexOf("$typed → $final")
        if (i >= 0) corrections[i] = "$typed → $final (annulée par ⌫)"
    }

    @Synchronized fun correctionLog(): List<String> = corrections.toList()
    /** Temps passé dans notre code pour traiter un toucher. */
    val touchHandling = Samples()
    /** Durée totale de chaque image du clavier (FrameMetrics). */
    val frames = Samples()
    /** Ouverture du clavier : début de la saisie → premier dessin. */
    val open = Samples()

    @Volatile var jankyFrames = 0
    /** Intervalle réel entre deux rafraîchissements de l'écran, relevé à chaque toucher. */
    val vsync = Samples(1024)
    /** Part du dessin (onDraw enregistré) et du GPU dans chaque image. */
    val frameDraw = Samples()
    val frameGpu = Samples()
    @Volatile var coldStartNs = 0L

    @Volatile private var pendingTouchNs = 0L
    @Volatile private var pendingReceiveNs = 0L
    /** Dernier toucher : les images ne comptent que pendant la frappe. */
    @Volatile private var lastTouchNs = 0L
    @Volatile private var openStartNs = 0L
    @Volatile private var serviceCreatedNs = 0L

    fun serviceCreated(now: Long) { serviceCreatedNs = now; coldStartNs = 0 }
    fun openStarted(now: Long) { openStartNs = now }
    fun touched(eventNs: Long, receivedNs: Long) {
        pendingTouchNs = eventNs
        pendingReceiveNs = receivedNs
        lastTouchNs = receivedNs
        dispatch.add(receivedNs - eventNs)
    }

    /** Une image du clavier ; ignorée hors frappe (ouverture, animations du système). */
    fun frame(totalNs: Long, janky: Boolean, deadlineNs: Long = 0, drawNs: Long = 0, gpuNs: Long = 0) {
        if (System.nanoTime() - lastTouchNs > TYPING_WINDOW_NS) return
        frames.add(totalNs)
        if (janky) jankyFrames++
        if (drawNs > 0) frameDraw.add(drawNs)
        if (gpuNs > 0) frameGpu.add(gpuNs)
    }

    /** Appelé au début de chaque dessin du clavier. */
    fun drawing(now: Long) {
        val t = pendingTouchNs
        if (t != 0L) {
            touchToDraw.add(now - t)
            receiveToDraw.add(now - pendingReceiveNs)
            pendingTouchNs = 0
        }
        val o = openStartNs
        if (o != 0L) { open.add(now - o); openStartNs = 0 }
        val c = serviceCreatedNs
        if (c != 0L && coldStartNs == 0L) { coldStartNs = now - c; serviceCreatedNs = 0 }
    }

    fun clear() {
        touchToDraw.clear(); touchHandling.clear(); frames.clear(); open.clear()
        dispatch.clear(); receiveToDraw.clear(); suggest.clear(); action.clear()
        gesture.clear(); gestureDecode.clear(); gestures = 0; gesturesChanged = 0
        synchronized(this) { corrections.clear() }
        jankyFrames = 0; vsync.clear()
        frameDraw.clear(); frameGpu.clear()
    }

    /** Une ligne de statistiques : médiane, 95 %, 99 %, max, en millisecondes. */
    fun line(label: String, s: Samples): String {
        val v = s.sorted()
        if (v.isEmpty()) return "$label : aucune mesure"
        return String.format(
            Locale.FRANCE, "%s (n=%d) : médiane %s · 95 %% %s · 99 %% %s · max %s ms",
            label, v.size, ms(Samples.percentile(v, 50)), ms(Samples.percentile(v, 95)),
            ms(Samples.percentile(v, 99)), ms(v.last()),
        )
    }

    private const val TYPING_WINDOW_NS = 600_000_000L

    fun ms(ns: Long): String = String.format(Locale.FRANCE, "%.2f", ns / 1e6)
}
