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

    /** Retire la dernière mesure (elle ne valait rien). */
    @Synchronized fun removeLast() {
        if (count == 0) return
        next = (next - 1 + ring.size) % ring.size
        count--
    }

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

    /** Les 20 derniers mots tracés changés ensuite (« tracé → choisi », ou « → effacé » par ⌫). */
    private val gestureChanges = ArrayDeque<String>()

    /** Les tracés des 8 derniers mots changés (« mot → choisi : x,y x,y… »), pour les rejouer. */
    private val gestureTraces = ArrayDeque<Pair<String, String>>()
    /** Dimensions du clavier au dernier geste : touche, centres de quelques lettres (pixels). */
    @Volatile var gestureGeometry = ""

    @Synchronized fun gestureChanged(traced: String, chosen: String?, trace: String = "") {
        if (gestureChanges.size == 20) gestureChanges.removeFirst()
        val label = "$traced → ${chosen ?: "effacé"}"
        gestureChanges.addLast(label)
        if (trace.isNotEmpty()) {
            if (gestureTraces.size == 8) gestureTraces.removeFirst()
            gestureTraces.addLast(label to trace)
        }
    }

    /** Après ⌫, un autre choix de la barre : la ligne « effacé » devient ce choix. */
    @Synchronized fun gestureRechosen(traced: String, chosen: String) {
        val old = "$traced → effacé"
        val i = gestureChanges.lastIndexOf(old)
        if (i >= 0) gestureChanges[i] = "$traced → $chosen" else gestureChanged(traced, chosen)
        val j = gestureTraces.indexOfLast { it.first == old }
        if (j >= 0) gestureTraces[j] = "$traced → $chosen" to gestureTraces[j].second
    }

    @Synchronized fun gestureChangeLog(): List<String> = gestureChanges.toList()
    @Synchronized fun gestureTraceLog(): List<Pair<String, String>> = gestureTraces.toList()

    // --- Incidents : ce qui se passait quand une image a pris du retard ------------------------

    /**
     * Une tâche du fil principal qui porte son nom dans le journal du banc (R8 fusionne et
     * renomme les lambdas : sans nom, on ne saurait pas laquelle a pris du temps).
     */
    fun named(name: String, r: Runnable): Runnable = object : Runnable {
        override fun run() = r.run()
        override fun toString() = name
    }

    /** Une tâche longue du fil principal : sa fin, sa durée, ce qu'elle était. */
    private class Task(val endNs: Long, val ns: Long, val what: String)
    private val tasks = ArrayDeque<Task>()
    private val incidents = ArrayDeque<String>()
    /** Dernière ouverture du clavier (pour dater un incident). */
    @Volatile private var openedNs = 0L
    @Volatile private var mainStartNs = 0L
    @Volatile private var mainWhat: String? = null

    /**
     * Le journal du fil principal (Looper.setMessageLogging) : seules les tâches de 8 ms ou plus
     * sont gardées (les 32 dernières), avec ce qu'en dit Android.
     */
    val mainPrinter = android.util.Printer { line ->
        val now = System.nanoTime()
        if (line.startsWith(">")) { mainStartNs = now; mainWhat = line }
        else {
            val what = mainWhat ?: return@Printer
            mainWhat = null
            val ns = now - mainStartNs
            if (ns >= LONG_TASK_NS) synchronized(tasks) {
                if (tasks.size == 32) tasks.removeFirst()
                tasks.addLast(Task(now, ns, what))
            }
        }
    }

    /** Les tâches longues qui ont touché l'intervalle [from, to]. */
    private fun tasksDuring(from: Long, to: Long): String = synchronized(tasks) {
        tasks.filter { it.endNs >= from && it.endNs - it.ns <= to }.takeLast(3)
            .joinToString(" ; ") { "${ms(it.ns)} ms ${shortTask(it.what)}" }
    }

    /** « >>>>> Dispatching to Handler (android.view.Choreographer$FrameHandler) {a1b2} x.y$z@c3d4: 0 » → l'essentiel. */
    private fun shortTask(s: String) =
        if ("Choreographer\$FrameHandler" in s) "image (entrée, animation, mise en page, dessin)"
        else s.removePrefix(">>>>> Dispatching to ")
            .replace(Regex("\\{[0-9a-f]+\\} ?"), "").replace(Regex("@[0-9a-f]+"), "")
            .replace("android.view.", "").replace("android.os.", "").replace("com.didyme.touche.", "").take(140)

    private fun incident(line: String) = synchronized(incidents) {
        if (incidents.size == 20) incidents.removeFirst()
        incidents.addLast(line)
    }

    fun incidentLog(): List<String> = synchronized(incidents) { incidents.toList() }

    private fun since(now: Long) = if (openedNs == 0L) "?" else String.format(Locale.FRANCE, "%.1f", (now - openedNs) / 1e9)

    // Ce que montrait le clavier à chaque dessin (les 32 derniers) : un masque de SCENE_*.
    private val drawNs = LongArray(32)
    private val drawScene = IntArray(32)
    private var drawNext = 0

    fun drawn(now: Long, scene: Int) = synchronized(drawNs) {
        drawNs[drawNext] = now; drawScene[drawNext] = scene; drawNext = (drawNext + 1) % drawNs.size
    }

    /** Ce que montraient les dessins du clavier entre [from] et [to] ; null : aucun dessin du clavier. */
    private fun sceneDuring(from: Long, to: Long): String? {
        var mask = 0; var any = false
        synchronized(drawNs) { for (i in drawNs.indices) if (drawNs[i] in from..to) { mask = mask or drawScene[i]; any = true } }
        if (!any) return null
        return SCENES.filter { mask and it.first != 0 }.joinToString(", ") { it.second }.ifEmpty { "touches seules" }
    }

    /** Une image en retard pendant la frappe : sa répartition (FrameMetrics), ce qui était affiché, le fil principal. */
    fun lateFrame(startNs: Long, totalNs: Long, parts: String) {
        val end = startNs + totalNs
        val t = tasksDuring(startNs - 20_000_000, end)
        val scene = sceneDuring(startNs - 2_000_000, end) ?: "pas de dessin du clavier (autre vue : panneau…)"
        incident("image ${ms(totalNs)} ms à +${since(startNs)} s ($parts) · affiché : $scene" + if (t.isNotEmpty()) " · fil principal : $t" else "")
    }

    /** Touchers qui n'ont rien changé à l'écran (zone vide…) : pas de « toucher → dessin » à mesurer. */
    @Volatile var touchesWithoutRedraw = 0

    /** Le toucher en cours n'a demandé aucun dessin : on ne le mesure pas. */
    fun noRedraw() {
        if (pendingTouchNs == 0L) return
        pendingTouchNs = 0
        dispatch.removeLast()
        touchesWithoutRedraw++
    }
    /** Temps passé dans notre code pour traiter un toucher. */
    val touchHandling = Samples()
    /** Durée totale de chaque image du clavier (FrameMetrics). */
    val frames = Samples()
    /** Ouverture du clavier : début de la saisie → premier dessin. */
    val open = Samples()

    @Volatile var jankyFrames = 0
    /** Intervalle réel entre deux rafraîchissements de l'écran, relevé à chaque toucher. */
    val vsync = Samples(1024)
    /** Réception → dessin, selon la fréquence de l'écran au moment du toucher (rapide : < 10 ms par image). */
    val receiveToDrawFast = Samples()
    val receiveToDrawSlow = Samples()
    /** Intervalle entre images relevé pour le toucher en cours (0 : pas encore connu). */
    @Volatile private var touchPeriodNs = 0L

    /** La fréquence de l'écran au moment du toucher (rappel de la prochaine image). */
    fun touchPeriod(ns: Long) { vsync.add(ns); touchPeriodNs = ns }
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
    fun openStarted(now: Long) { openStartNs = now; openedNs = now }
    fun touched(eventNs: Long, receivedNs: Long) {
        pendingTouchNs = eventNs
        pendingReceiveNs = receivedNs
        lastTouchNs = receivedNs
        touchPeriodNs = 0
        dispatch.add(receivedNs - eventNs)
    }

    /** Une image du clavier ; ignorée hors frappe (ouverture, animations du système). */
    fun frame(totalNs: Long, janky: Boolean, deadlineNs: Long = 0, drawNs: Long = 0, gpuNs: Long = 0): Boolean {
        if (System.nanoTime() - lastTouchNs > TYPING_WINDOW_NS) return false
        frames.add(totalNs)
        if (janky) jankyFrames++
        if (drawNs > 0) frameDraw.add(drawNs)
        if (gpuNs > 0) frameGpu.add(gpuNs)
        return true
    }

    /** Appelé au début de chaque dessin du clavier. */
    fun drawing(now: Long) {
        val t = pendingTouchNs
        if (t != 0L) {
            touchToDraw.add(now - t)
            val r = pendingReceiveNs
            receiveToDraw.add(now - r)
            val period = touchPeriodNs
            if (period > 0) (if (period < FAST_FRAME_NS) receiveToDrawFast else receiveToDrawSlow).add(now - r)
            pendingTouchNs = 0
            if (now - r > SLOW_TOUCH_NS) {
                val tk = tasksDuring(r, now)
                incident("toucher → dessin ${ms(now - r)} ms à +${since(r)} s" + if (tk.isNotEmpty()) " · fil principal : $tk" else " · fil principal : rien de long")
            }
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
        synchronized(this) { corrections.clear(); gestureChanges.clear(); gestureTraces.clear() }
        synchronized(incidents) { incidents.clear() }
        touchesWithoutRedraw = 0
        synchronized(tasks) { tasks.clear() }
        jankyFrames = 0; vsync.clear(); receiveToDrawFast.clear(); receiveToDrawSlow.clear()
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
    private const val LONG_TASK_NS = 8_000_000L
    /** Sous 10 ms par image : l'écran tourne à 120 Hz (au-dessus : 60 Hz ou moins). */
    const val FAST_FRAME_NS = 10_000_000L

    const val SCENE_GESTURE = 1
    const val SCENE_TRACE_FADE = 2
    const val SCENE_GESTURE_WORD = 4
    const val SCENE_PREVIEW = 8
    const val SCENE_POPUP = 16
    const val SCENE_PANEL = 32
    const val SCENE_BAND = 64
    private val SCENES = listOf(
        SCENE_GESTURE to "geste en cours", SCENE_TRACE_FADE to "tracé qui s'efface", SCENE_GESTURE_WORD to "pastille du geste",
        SCENE_PREVIEW to "aperçu de touche", SCENE_POPUP to "menu d'accents", SCENE_PANEL to "panneau", SCENE_BAND to "bande",
    )
    /** Un toucher dessiné plus de 20 ms après sa réception devient un incident. */
    private const val SLOW_TOUCH_NS = 20_000_000L

    fun ms(ns: Long): String = String.format(Locale.FRANCE, "%.2f", ns / 1e6)
}
