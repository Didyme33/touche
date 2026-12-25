package com.didyme.touche.ime

import com.didyme.touche.L
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Path
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import com.didyme.touche.BuildConfig
import com.didyme.touche.bench.Bench
import com.didyme.touche.gif.Media
import com.didyme.touche.keyboard.KeyType
import com.didyme.touche.keyboard.LayoutParser
import com.didyme.touche.keyboard.LayoutSpec
import com.didyme.touche.keyboard.Shift
import com.didyme.touche.keyboard.Words
import com.didyme.touche.predict.Context
import com.didyme.touche.predict.Engine
import com.didyme.touche.predict.SuggestResult
import com.didyme.touche.predict.Typed
import com.didyme.touche.ui.SettingsActivity
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Le clavier lui-même : relie la grille des touches au champ de texte de l'app.
 *
 * Le mot en cours est « en composition » (souligné dans le champ) : à l'espace ou à la
 * ponctuation, il est validé tel quel ou remplacé par la correction proposée. ⌫ juste après une
 * correction la défait.
 */
private const val GIF_PREFIX = "\u0001gif:"
private const val STICKER_PREFIX = "\u0001sticker:"
private const val CLIP_PREFIX = "\u0001coller:"
private const val UNDO_PREFIX = "\u0001annuler"
/** Le type des vrais stickers de WhatsApp. */
private const val WA_STICKER = "image/webp.wasticker"
/** Un mot tracé effacé : le mot écrit dans ce délai est celui qu'on voulait tracer. */
private const val ERASED_TRACE_MS = 20_000L
/** Choix de l'appui long sur la barre, carnet allumé. */
private const val MISS_PREFIX = "\u0001raté"
private const val FORGET_PREFIX = "\u0001oublier:"
private const val BACK_PREFIX = "\u0001retour"
/** Un mot effacé puis retapé compte comme un raté s'il avait été validé il y a moins de ça. */
private const val RETYPE_MS = 10_000L
/** Le mot au bout d'un texte (lettres, apostrophes, traits d'union). */
private val WORD_END = Regex("[\\p{L}'’-]+$")
/** Les réponses de l'Aide IA ont leurs propres numéros, loin de ceux des traductions. */
private const val AID_SEQ = 1_000_000
/** « Changer » reprend une copie jusqu'à une heure, comme l'historique des copies. */
private const val AID_COPY_MS = 60 * 60_000L
private const val GESTURE_PREFIX = "\u0001geste:"
/** Une copie de moins de 2 minutes est proposée dans la barre. */
private const val CLIP_OFFER_MS = 120_000L
/** Aperçu du geste : un calcul au plus tous les tant de millisecondes. */
private const val GESTURE_LIVE_MS = 50L
/** L'écran reste à 120 Hz tant de millisecondes après le dernier toucher. */
private const val FAST_SCREEN_HOLD_MS = 2000L

class ToucheService : InputMethodService(), KeyboardView.Host, PanelHost,
    SharedPreferences.OnSharedPreferenceChangeListener {

    override val shift = Shift()

    private lateinit var prefs: Prefs
    private var view: KeyboardView? = null
    private var mode = KeyType.LETTERS

    private val letters by lazy { load("azerty") }
    private val symbols by lazy { load("symbols") }
    private val symbols2 by lazy { load("symbols2") }

    /** Sélection connue du champ, tenue à jour par [onUpdateSelection]. */
    private var selStart = -1
    private var selEnd = -1

    /** Effacement glissé depuis ⌫ : position du curseur et texte qui le précède au départ. */
    private var wordAnchor = -1
    private var wordBefore: CharSequence? = null

    // --- Prédiction ---------------------------------------------------------------------------

    /** Le mot en cours de frappe, avec l'endroit touché pour chaque lettre. */
    private val typed = Typed()
    /** Mot validé juste avant (pour prédire le suivant), et début de phrase. */
    private var prevWord: String? = null
    private var sentenceStart = true
    /** Dernière correction automatique, que ⌫ peut défaire tant que rien d'autre n'a été tapé. */
    private var lastCorrection: Correction? = null
    /** Une espace a été ajoutée après un mot choisi : une ponctuation tapée ensuite se colle au mot. */
    private var autoSpace = false
    /** La dernière frappe était une espace après un mot : une deuxième fait « . ». */
    private var spaceAfterWord = false

    /** [joined] : le mot d'avant, recollé à la frappe (« a vec » → « avec ») ; ⌫ le remet. */
    private class Correction(val typed: String, val final: String, val sep: String, val bar: List<String> = emptyList(), val touches: String = "", val joined: String? = null)

    // --- Carnet des ratés ---------------------------------------------------------------------
    private var missPref = false
    private var missTouchPref = true
    /** Carnet allumé, et champ où l'on apprend (jamais un mot de passe ni la navigation privée). */
    private val missOn get() = missPref && fieldLearns
    /** Le dernier mot validé, pour reconnaître un mot effacé puis retapé. */
    private class Commit(val literal: String, val final: String, val bar: List<String>, val touches: String, val time: Long, val space: String)
    private var lastCommit: Commit? = null
    /** Un mot repris par ⌫ ([resumeWord]) ; [cut] : une de ses lettres a été effacée depuis. */
    private class Resumed(val word: String, val from: Commit?, var cut: Boolean = false)
    private var resumed: Resumed? = null
    /** Caractères effacés un à un depuis le dernier mot validé (hors mot en cours) ; -1 : autre chose. */
    private var erased = 0
    /** Le raté pointé par l'appui long sur la barre, en attente du choix « Signaler ». */
    private var flagged: com.didyme.touche.predict.Miss? = null
    private var lastSpaceX = Float.NaN
    private var lastSpaceY = Float.NaN
    /** Pour le mot en cours : la lettre visée par l'espace qui le précède, si elle l'a frôlée. */
    private var spaceMissed: Char? = null

    /** Les suggestions affichées (sans les GIF, stickers et autres choix spéciaux). */
    private fun barNow() = slotText.filterNotNull().filter { !it.startsWith("\u0001") }

    private fun touchesOf(t: com.didyme.touche.predict.Typed) =
        if (missTouchPref) com.didyme.touche.predict.Misses.touches(t, view?.proximity()) else ""

    private fun noteMiss(m: com.didyme.touche.predict.Miss) {
        val app = applicationContext
        workerHandler.post { runCatching { Carnet.add(app, m) } }
    }

    /** Les 2 mots qui précèdent les [skip] derniers caractères avant le curseur. */
    private fun wordsBefore(skip: Int): String {
        val b = target()?.getTextBeforeCursor(80 + skip, 0)?.toString() ?: return ""
        return com.didyme.touche.predict.Misses.lastWords(b.dropLast(skip))
    }

    /** Un mot vient d'être validé : était-ce un mot repris par ⌫, puis changé ? */
    private fun checkResumed(literal: String, final: String) {
        val now = System.currentTimeMillis()
        val r = resumed
        val gone = erased
        resumed = null
        erased = 0
        if (r == null) {
            // ⌫ tenu ou rapide : le mot d'avant et son espace effacés d'un coup, sans reprise.
            val from = lastCommit ?: return
            if (gone == from.final.length + 1 && now - from.time < RETYPE_MS && final != from.final) retyped(from, final, literal, now)
            return
        }
        val from = r.from ?: return
        if (!r.cut && literal.length > r.word.length && literal.startsWith(r.word)) {
            // « cade␣ » puis ⌫ et « au » : l'espace était de trop.
            if (missOn) noteMiss(com.didyme.touche.predict.Miss(now, com.didyme.touche.predict.Miss.Kind.SPACE,
                r.word + "␣" + literal.substring(r.word.length), "", final, wordsBefore(literal.length), from.bar,
                listOf(from.space, from.touches).filter { it.isNotEmpty() }.joinToString(" ")))
        } else if (r.cut && final != from.final) {
            retyped(from, final, literal, now)
        }
    }

    /** Le mot [from] effacé puis remplacé par [final] : Touche en apprend la faute ; noté au carnet. */
    private fun retyped(from: Commit, final: String, literal: String, now: Long) {
        val engine = Engine.suggest
        if (engine != null) workerHandler.post { engine.fixedByHand(from.literal, from.final, final) }
        if (missOn) noteMiss(com.didyme.touche.predict.Miss(now, com.didyme.touche.predict.Miss.Kind.RETYPED,
            from.literal, if (from.final != from.literal) from.final else "", final, wordsBefore(literal.length), from.bar, from.touches))
    }

    /** Mot rendu par ⌫ après une correction : il sera validé tel quel, sans être recorrigé. */
    private var keepAsTyped: String? = null

    /** Le champ veut des suggestions, de la correction, de l'apprentissage. */
    private var fieldSuggests = false
    private var fieldCorrects = false
    private var fieldLearns = false
    private var fieldCapsSentences = false
    private var fieldGestures = false

    // Même priorité que l'affichage : sinon le système le relègue sur les petits cœurs.
    private val worker = HandlerThread("touche-suggest", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val workerHandler = Handler(worker.looper)
    /**
     * Indique au système que le calcul des suggestions est pressé (cible 4 ms) : il le place sur
     * les gros cœurs au lieu des petits (Android 12+).
     */
    private val hint: android.os.PerformanceHintManager.Session? by lazy {
        if (Build.VERSION.SDK_INT < 31) return@lazy null
        try {
            getSystemService(android.os.PerformanceHintManager::class.java)
                ?.createHintSession(intArrayOf(worker.threadId), 4_000_000L)
        } catch (_: Exception) { null }
    }
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private var result: SuggestResult? = null
    private var resultGen = -1
    /** Calcul en cours (ou en attente) pour la génération [pendingGen]. */
    private var pending: FutureTask<SuggestResult>? = null
    private var pendingGen = -1
    private val suggestToken = Any()
    /** Texte validé par chaque case de la barre (gauche, centre, droite). */
    private val slotText = arrayOfNulls<String>(3)

    // --- Panneaux, outils, médias -------------------------------------------------------------

    private enum class Panel { NONE, EMOJI, CLIPS, GIFS, STICKERS, KLIPY, LANGS, DICTATION, AID }
    /** Le champ accepte la dictée (texte, pas un mot de passe). */
    private var fieldMic = false
    private var panel = Panel.NONE
    private var panelBox: FrameLayout? = null
    private var toolsOpen = false
    /** Recherche d'emoji en cours (null : pas de recherche). */
    private var emojiQuery: StringBuilder? = null
    private var emojiResults: List<String> = emptyList()
    /** Dernière copie déjà proposée dans la barre (on ne la repropose pas). */
    private var clipOffered = 0L
    /** « : » vient d'être tapé : le mot suivant peut appeler un GIF (« :bravo »). */
    private var afterColon = false
    private val clipListener = android.content.ClipboardManager.OnPrimaryClipChangedListener { onClipChanged() }

    // --- Banc ---------------------------------------------------------------------------------

    private var frameThread: HandlerThread? = null
    private var framesWindow: Window? = null
    private val frameListener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
        if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
        val total = m.getMetric(FrameMetrics.TOTAL_DURATION)
        val deadline = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.DEADLINE) else 16_666_667L
        val gpu = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.GPU_DURATION) else 0L
        val counted = Bench.frame(total, total > deadline, if (Build.VERSION.SDK_INT >= 31) deadline else 0L,
            m.getMetric(FrameMetrics.DRAW_DURATION), gpu)
        if (counted && total > deadline) {
            // Seules les étapes d'au moins 1 ms : c'est là que le temps est parti.
            val parts = buildList {
                fun add(name: String, ns: Long) { if (ns >= 1_000_000) add("$name ${Bench.ms(ns)}") }
                add("attente", m.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION))
                add("entrée", m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION))
                add("anim", m.getMetric(FrameMetrics.ANIMATION_DURATION))
                add("mise en page", m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION))
                add("dessin", m.getMetric(FrameMetrics.DRAW_DURATION))
                add("sync", m.getMetric(FrameMetrics.SYNC_DURATION))
                add("envoi", m.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION))
                add("échange", m.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION))
                if (Build.VERSION.SDK_INT >= 31) { add("GPU", gpu); add("limite", deadline) }
            }.joinToString(" · ")
            Bench.lateFrame(m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP), total, parts)
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        prefs.sp.registerOnSharedPreferenceChangeListener(this)
        // Le banc note les tâches longues du fil principal (pour expliquer une image en retard).
        Looper.getMainLooper().setMessageLogging(Bench.mainPrinter)
        Engine.onReady = { main.post(Bench.named("dictionnaires prêts") { if (typed.isEmpty()) showSuggestions() }) }
        Media.loadClips(this)
        // Versions GIF des WebP et vidéos de Mes GIF, en tâche de fond (déjà faites : rien).
        main.postDelayed({ Media.prepareMissing(this) }, 3000)
        // Le paquet de stickers de départ, une seule fois (déjà ajouté : rien).
        main.postDelayed({ Thread { com.didyme.touche.gif.StarterPack.ensure(this) }.start() }, 4000)
        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).addPrimaryClipChangedListener(clipListener)
        // Dictée toujours prête : Kroko se charge dès le démarrage du clavier (au démarrage du
        // téléphone, bien avant le premier toucher du micro).
        if (prefs.dictationReady && prefs.lastDictation != 0L) main.postDelayed({ prewarmDictation() }, 5000)
        downloads?.addListener(downloadsChanged)
        // Les dictionnaires se chargent après le premier affichage : au premier lancement, leur
        // copie depuis l'APK monopolise la lecture des ressources (1 s d'attente sinon).
    }

    override fun onDestroy() {
        downloads?.removeListener(downloadsChanged)
        prefs.sp.unregisterOnSharedPreferenceChangeListener(this)
        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).removePrimaryClipChangedListener(clipListener)
        framesWindow?.removeOnFrameMetricsAvailableListener(frameListener)
        frameThread?.quitSafely()
        worker.quitSafely()
        Engine.saveUser()
        super.onDestroy()
    }

    private fun load(name: String): LayoutSpec {
        val src = assets.open("layouts/$name.txt").bufferedReader().use { it.readText() }
        val popups = LayoutParser.popupsName(src)?.let { p ->
            LayoutParser.parsePopups(assets.open("popups/$p.txt").bufferedReader().use { it.readText() })
        } ?: emptyMap()
        return LayoutParser.parseLayout(src, popups)
    }

    override fun onCreateInputView(): View {
        // Le service peut être créé bien avant d'être affiché : on mesure depuis la création du clavier.
        Bench.serviceCreated(System.nanoTime())
        val v = KeyboardView(this, this)
        view = v
        applyPrefs()
        v.setLayout(letters, true)
        mode = KeyType.LETTERS
        watchFrames()
        // Les panneaux (emoji, presse-papiers, GIF) recouvrent exactement la zone des touches.
        val box = FrameLayout(this)
        panelBox = box
        val root = FrameLayout(this)
        root.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        root.addView(box, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0, android.view.Gravity.BOTTOM))
        v.onKeysArea = { h, bottom ->
            box.layoutParams = (box.layoutParams as FrameLayout.LayoutParams).apply { height = h; bottomMargin = bottom }
        }
        panel = Panel.NONE
        return root
    }

    /** Mesure chaque image de la fenêtre du clavier pour le banc. */
    private fun watchFrames() {
        val w = window?.window ?: return
        // Pendant la frappe, l'écran du Pixel peut rester à 60 Hz : on demande la haute fréquence
        // au toucher (Android 15+). Seulement quand le clavier dessine : pas de surcoût au repos.
        if (Build.VERSION.SDK_INT >= 35) w.setFrameRateBoostOnTouchEnabled(true)
        if (w === framesWindow) return
        framesWindow?.removeOnFrameMetricsAvailableListener(frameListener)
        val t = frameThread ?: HandlerThread("touche-frames").also { it.start(); frameThread = it }
        w.addOnFrameMetricsAvailableListener(frameListener, Handler(t.looper))
        framesWindow = w
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        Bench.openStarted(System.nanoTime())
        applyPrefs()
        selStart = info.initialSelStart
        selEnd = info.initialSelEnd
        wordBefore = null
        pendingEdits = 0
        resetComposing()
        readField(info)
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val numeric = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE ||
            cls == InputType.TYPE_CLASS_DATETIME
        switchTo(if (numeric) KeyType.SYMBOLS else KeyType.LETTERS)
        shift.reset()
        view?.enterIcon = enterIconFor(info)
        view?.cancelAll()
        closePanel()
        exitSearchMode()
        toolsOpen = false
        view?.toolsOpen = false
        view?.tools = null
        view?.micVisible = prefs.micInStrip && fieldMic
        // Dictée utilisée récemment : Kroko se prépare tout de suite (≈ 2 à 5 s), pour être prêt au
        // toucher du micro. Parakeet, plus lourd, attend que l'on dicte vraiment.
        if (fieldMic) prewarmDictation()
        // Le texte déjà présent dit si l'on est en début de phrase : lu après la première image,
        // pour ne pas retarder l'ouverture.
        afterFrame { Engine.start(this); readContext(); updateAutoCaps(); showSuggestions() }
        // Retour d'une page de Touche ou de Réserve (micro, modèles) : on rouvre ce qui était ouvert.
        if (resumeDictation) {
            resumeDictation = false
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) afterFrame { openDictation() }
        } else if (resumeBand) {
            resumeBand = false
            afterFrame { openBand() }
        } else if (resumeAid) {
            resumeAid = false
            afterFrame { openAid() }
        }
        if (!restarting) { rwUndo = null; erasedTrace = null; Engine.suggest?.let { e -> workerHandler.post { e.newField() } } }
        // Retour du scanner : le texte choisi s'écrit au curseur.
        com.didyme.touche.scan.Scanned.take(info.packageName)?.let { p -> afterFrame { writeScanned(p) } }
    }

    /** Ce que le champ accepte : suggestions, correction, apprentissage. */
    private fun readField(info: EditorInfo) {
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val password = cls == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        ) || cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val address = variation in setOf(
            InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_FILTER,
        )
        val noSuggestions = info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
        val text = cls == InputType.TYPE_CLASS_TEXT
        fieldMic = text && !password
        fieldSuggests = prefs.suggestions && text && !password
        fieldCorrects = fieldSuggests && prefs.autoCorrect && !address && !noSuggestions &&
            info.inputType and InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE == 0
        fieldLearns = fieldSuggests && prefs.learn && !password &&
            info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
        fieldCapsSentences = info.inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0
        fieldGestures = prefs.gestures && text && !password
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        setFastScreen(false)
        view?.cancelAll()
        closeBand(commit = true)
        stopDictation()
        currentInputConnection?.finishComposingText()
        resetComposing()
        Engine.saveUser()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selStart = newSelStart
        selEnd = newSelEnd
        if (wordBefore != null) return
        // Chacune de nos modifications produit une annonce ; une annonce de plus vient d'ailleurs
        // (toucher dans le champ, message envoyé et champ vidé par l'app).
        val ours = pendingEdits > 0
        if (ours) pendingEdits--
        val moved = if (typed.isNotEmpty()) {
            // Le curseur a quitté le mot en cours : le mot reste tel quel.
            candidatesEnd < 0 || newSelStart != newSelEnd || newSelEnd != candidatesEnd
        } else {
            !ours
        }
        if (moved) {
            pendingEdits = 0
            if (typed.isNotEmpty()) target()?.finishComposingText()
            resetComposing()
            afterFrame { readContext(); updateAutoCaps(); showSuggestions() }
        }
    }

    /** Nos modifications pas encore annoncées par l'app : à ne pas prendre pour un déplacement. */
    private var pendingEdits = 0

    /** Où écrit la frappe : le bandeau de traduction s'il est ouvert, sinon le champ de l'app. */
    private fun target(): android.view.inputmethod.InputConnection? = bandEditor ?: currentInputConnection

    /**
     * Diagnostic du clavier « pas entièrement déplié » : à l'ouverture, puis 0,4 s et 1,2 s après,
     * on note la hauteur voulue par le clavier, celle de la fenêtre et sa place à l'écran.
     */
    override fun onWindowShown() {
        super.onWindowShown()
        for (ms in longArrayOf(0, 150, 400, 1200)) main.postDelayed({ logGeometry("ouvert +$ms ms") }, ms)
    }

    private var lastInsetsKey = -1L
    private var healed = 0

    private fun logGeometry(moment: String) {
        val v = view ?: return
        val decor = window?.window?.decorView ?: return
        val root = v.parent as? View
        val loc = IntArray(2).also { (root ?: v).getLocationOnScreen(it) }
        val screenH = if (Build.VERSION.SDK_INT >= 30) {
            (getSystemService(WINDOW_SERVICE) as android.view.WindowManager).currentWindowMetrics.bounds.height()
        } else resources.displayMetrics.heightPixels
        val rootH = root?.height ?: -1
        val ime = if (Build.VERSION.SDK_INT >= 30) decor.rootWindowInsets?.let {
            "barres=" + it.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.tappableElement()).bottom
        } ?: "insets=null" else ""
        val bottom = loc[1] + rootH
        val ok = v.height == v.measuredHeight && rootH >= v.height && decor.height >= rootH && bottom <= screenH + 1
        // Fenêtre plus courte que le clavier : on relance la mise en page plutôt que de laisser
        // le bas du clavier coupé.
        if (!ok && v.isShown) { v.relayoutAll(); healed++ }
        android.util.Log.i("Touche", "hauteur [$moment] ${if (ok) "OK" else "ANOMALIE"} : clavier ${v.measuredHeight} mesuré / ${v.height} posé, " +
            "racine $rootH, fenêtre ${decor.height}, haut à y=${loc[1]}, bas à $bottom sur écran $screenH, $ime, " +
            "visible=${v.isShown}, layout demandé=${v.isLayoutRequested}, relances=$healed")
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val v = view ?: return
        if (v.height == 0) return
        // L'app voit le clavier commencer sous la réserve des aperçus, et peut y recevoir ses touchers.
        val top = v.headroom
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(0, top, v.width, v.height)
        val key = (top.toLong() shl 32) or v.height.toLong()
        if (key != lastInsetsKey) {
            lastInsetsKey = key
            android.util.Log.i("Touche", "hauteur : insets annoncés à l'app, haut $top, clavier ${v.height} px")
        }
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        if (key == Prefs.KEY_DICTATION_READY) { if (prefs.dictationReady) prewarmDictation() else engines.release() }
        applyPrefs()
    }

    /**
     * Prépare Kroko (le direct) avant le toucher du micro : toujours si la dictée doit rester
     * prête (et qu'on a déjà dicté), sinon seulement après une dictée de moins de 48 h.
     */
    private fun prewarmDictation() {
        val ready = prefs.dictationReady
        if (prefs.lastDictation == 0L || !ready && System.currentTimeMillis() - prefs.lastDictation > 48 * 3_600_000L) return
        engines.prewarm(prefs.dictationLang, ready)
    }

    private fun applyPrefs() {
        missPref = prefs.missLog
        missTouchPref = prefs.missTouches
        view?.configure(
            KeyboardTheme.resolve(this, prefs.theme), prefs.keyHeightDp,
            prefs.vibrate, prefs.sound, prefs.preview,
        )
        view?.configureGestures(prefs.gestures, prefs.gestureTrace)
        view?.configureLook(prefs.keyStyle, prefs.keyRadius, prefs.keyFont, prefs.letterSize, prefs.digits)
    }

    // --- Frappe -------------------------------------------------------------------------------

    private fun isWordChar(text: String): Boolean {
        val c = text.singleOrNull() ?: return false
        if (c.isLetter()) return true
        // Apostrophe et trait d'union au milieu d'un mot : « aujourd'hui », « peut-être ».
        return (c == '\'' || c == '’' || c == '-') && typed.isNotEmpty()
    }

    override fun onChar(text: String, x: Float, y: Float) {
        val t0 = System.nanoTime()
        onCharImpl(text, x, y)
        Bench.action.add(System.nanoTime() - t0)
    }

    private fun onCharImpl(text: String, x: Float, y: Float) {
        flushGesture()
        val q = emojiQuery
        if (q != null) { q.append(text); updateSearch(); return }
        val ic = target() ?: return
        closeTools()
        // La lettre que l'espace d'avant a peut-être prise (bord haut de l'espace, sous « n »).
        if (typed.isEmpty()) spaceMissed = if (spaceAfterWord) Engine.suggest?.letterAboveSpace(lastSpaceX, lastSpaceY) else null
        spaceAfterWord = false
        if (typed.isEmpty() && text != ":") afterColon = afterColon && isWordChar(text)
        // Un mot tapé à la main juste après un mot tracé : l'espace vient devant lui.
        val spaceFirst = afterGesture && typed.isEmpty() && isWordChar(text) && text.single().isLetter()
        traced = null
        afterGesture = false
        if (fieldSuggests && isWordChar(text)) {
            lastCorrection = null
            autoSpace = false
            typed.add(if (text == "’") "'" else text, x, y)
            pendingEdits++
            if (spaceFirst) { ic.beginBatchEdit(); ic.commitText(" ", 1); ic.setComposingText(typed.toString(), 1); ic.endBatchEdit() }
            else ic.setComposingText(typed.toString(), 1)
            shift.typed()
            shift.autoCaps(false)
            requestSuggestions()
            view?.invalidate()
            return
        }
        val c = text.singleOrNull()
        val punct = c != null && c in ".,!?;:)"
        pendingEdits++
        ic.beginBatchEdit()
        if (spaceFirst) ic.commitText(" ", 1)
        if (typed.isNotEmpty()) finishWord(correct = punct, sep = text)
        if (punct && autoSpace) {
            // « bonjour␣» + « , » → « bonjour,␣» : l'espace ajoutée passe après la ponctuation.
            ic.deleteSurroundingText(1, 0)
            ic.commitText("$text ", 1)
        } else {
            ic.commitText(text, 1)
        }
        ic.endBatchEdit()
        autoSpace = punct && autoSpace
        lastCorrection = lastCorrection?.takeIf { it.sep == text }
        afterColon = text == ":"
        if (c != null && c in ".!?") { sentenceStart = true; prevWord = null }
        else if (c == null || !c.isLetter()) { prevWord = null; sentenceStart = false }
        shift.typed()
        if (autoSpace || c != null && c in ".!?") updateAutoCapsLocal() else shift.autoCaps(false)
        showSuggestions()
        view?.invalidate()
    }

    override fun onSpace(x: Float, y: Float) {
        lastSpaceX = x; lastSpaceY = y
        val t0 = System.nanoTime()
        onSpaceImpl()
        Bench.action.add(System.nanoTime() - t0)
    }

    private fun onSpaceImpl() {
        flushGesture()
        emojiQuery?.let { it.append(' '); updateSearch(); return }
        val ic = target() ?: return
        closeTools()
        traced = null
        afterGesture = false
        afterColon = false
        pendingEdits++
        if (typed.isNotEmpty()) {
            ic.beginBatchEdit()
            finishWord(correct = true, sep = " ")
            ic.commitText(" ", 1)
            ic.endBatchEdit()
            spaceAfterWord = true
        } else if (spaceAfterWord && prefs.doubleSpacePeriod && fieldSuggests) {
            // Deux espaces après un mot : « mot. »
            ic.beginBatchEdit()
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            ic.endBatchEdit()
            spaceAfterWord = false
            sentenceStart = true
            prevWord = null
            lastCorrection = null
        } else {
            ic.commitText(" ", 1)
            spaceAfterWord = false
            lastCorrection = null
        }
        autoSpace = false
        shift.typed()
        updateAutoCapsLocal()
        showSuggestions()
        view?.invalidate()
    }

    /**
     * Valide le mot en cours : corrigé si [correct] et si le moteur est sûr de lui, sinon tel quel.
     * À appeler dans un beginBatchEdit.
     */
    private fun finishWord(correct: Boolean, sep: String) {
        val ic = target() ?: return
        val literal = typed.toString()
        var final = literal
        var joined: String? = null
        if (correct && fieldCorrects && literal != keepAsTyped) {
            val r = resultFor(typed)
            r?.autoCorrect?.let { final = it }
            // Une espace en trop au milieu d'un mot (« a vec ») : on recolle.
            if (r != null && !r.typedIsWord) wordBeforeSpace(ic, literal)?.let { prev ->
                Engine.suggest?.let { e -> e.joined(prev, literal, spaceMissed)?.takeIf { !e.isRefused(literal, it, false) } }
                    ?.let { final = it; joined = prev }
            }
        }
        keepAsTyped = null
        if (fieldLearns) checkResumed(literal, final)
        joined?.let { prev ->
            ic.commitText("", 1)
            ic.deleteSurroundingText(prev.length + 1, 0)
            prevWord = wordBefore(ic)
        }
        ic.commitText(final, 1)
        val bar = if (missOn) barNow() else emptyList()
        val touches = if (missOn) touchesOf(typed) else ""
        lastCorrection = if (final != literal) Correction(literal, final, sep, bar, touches, joined) else null
        lastCommit = if (fieldLearns) Commit(literal, final, bar, touches, System.currentTimeMillis(),
            if (sep == " " && missTouchPref) com.didyme.touche.predict.Misses.spaceTouch(lastSpaceX, lastSpaceY, view?.proximity()) else "") else null
        if (final != literal) Bench.corrected(literal, final)
        // Le modèle du toucher n'apprend que des mots tapés sans correction : une correction
        // erronée ne doit pas déplacer les touches.
        committed(final, if (final == literal) typed.copy() else null)
        typed.clear()
        generation++
    }

    /** Un mot validé : l'apprentissage se fait sur le fil des suggestions, jamais pendant la frappe. */
    private fun committed(word: String, from: Typed?) {
        // « que pense » (une lettre visait l'espace) : deux mots, appris chacun.
        if (' ' in word) { word.split(' ').filter { it.isNotEmpty() }.forEach { committed(it, null) }; return }
        val engine = Engine.suggest
        val prev = prevWord
        val learn = fieldLearns
        // Un tracé effacé juste avant, puis ce mot écrit autrement : sa forme est gardée pour lui.
        val erased = erasedTrace?.takeIf { SystemClock.uptimeMillis() - erasedAt < ERASED_TRACE_MS && !it.word.equals(word, ignoreCase = true) }
        erasedTrace = null
        if (engine != null) workerHandler.post {
            if (learn && erased?.shape != null) engine.gestures.learnErased(word, erased.shape)
            engine.committed(word, prev, learn)
            if (learn && from != null) engine.learnTouch(from, word)
        }
        prevWord = word
        sentenceStart = false
    }

    override fun delete() {
        val t0 = System.nanoTime()
        deleteImpl()
        Bench.action.add(System.nanoTime() - t0)
    }

    private fun deleteImpl() {
        flushGesture()
        emojiQuery?.let { if (it.isNotEmpty()) it.setLength(it.length - 1); updateSearch(); return }
        val ic = target() ?: return
        val ei = currentInputEditorInfo
        spaceAfterWord = false
        val tr = traced
        val eraseTraced = tr != null && tr.shown && typed.isEmpty() && prefs.gestureDeleteWord
        // Le mot tracé effacé n'est pas « gardé » : il est remplacé plus bas par sa version effacée.
        if (!eraseTraced) traced = null
        afterGesture = false
        if (tr != null && eraseTraced) {
            // ⌫ juste après un geste : tout le mot tracé s'en va ; la barre garde les autres choix.
            pendingEdits++
            ic.deleteSurroundingText(tr.word.length + if (tr.space) 1 else 0, 0)
            if (!tr.changed) { Bench.gesturesChanged++; Bench.gestureChanged(tr.word, null, tr.trace) }
            traced = Traced(tr.word, tr.alts, tr.prev, tr.sentenceStart, tr.space, shown = false, changed = true, trace = tr.trace, shape = tr.shape)
            // Le mot tracé n'était pas le bon : ses formes proches de ce tracé s'en vont.
            tr.shape?.let { sh -> Engine.suggest?.let { e -> if (fieldLearns) workerHandler.post { e.gestures.forgetShape(tr.word, sh) } } }
            prevWord = tr.prev
            sentenceStart = tr.sentenceStart
            lastCorrection = null
            updateAutoCapsLocal()
            showSuggestions()
            return
        }
        val corr = lastCorrection
        if (corr != null && typed.isEmpty()) {
            // ⌫ juste après une correction : on revient à ce qui avait été tapé, et on l'apprend.
            lastCorrection = null
            Bench.reverted(corr.typed, corr.final)
            Engine.suggest?.let { e -> val learn = fieldLearns; workerHandler.post { e.refused(corr.typed, corr.final, learn) } }
            if (missOn) noteMiss(com.didyme.touche.predict.Miss(System.currentTimeMillis(), com.didyme.touche.predict.Miss.Kind.UNDONE,
                corr.typed, corr.final, corr.typed, wordsBefore(corr.final.length + corr.sep.length), corr.bar, corr.touches))
            lastCommit = null
            ic.beginBatchEdit()
            ic.deleteSurroundingText(corr.final.length + corr.sep.length, 0)
            corr.joined?.let { ic.commitText("$it ", 1); prevWord = it }
            typed.set(corr.typed)
            keepAsTyped = corr.typed
            pendingEdits++
            ic.setComposingText(corr.typed, 1)
            ic.endBatchEdit()
            // Pas d'apprentissage immédiat : ⌫ visait peut-être l'espace. Le mot sera appris s'il
            // est validé tel quel (puis retapé une 2ᵉ fois).
            requestSuggestions()
            return
        }
        lastCorrection = null
        autoSpace = false
        if (typed.isNotEmpty()) {
            resumed?.let { if (typed.length <= it.word.length) it.cut = true }
            typed.removeLast()
            pendingEdits++
            if (typed.isEmpty()) ic.commitText("", 1) else ic.setComposingText(typed.toString(), 1)
            requestSuggestions()
            return
        }
        when {
            selStart >= 0 && selStart != selEnd -> { pendingEdits++; ic.commitText("", 1) }
            ei == null || ei.inputType == InputType.TYPE_NULL -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            else -> { pendingEdits++; ic.deleteSurroundingTextInCodePoints(1, 0) }
        }
        erased = if (selStart >= 0 && selStart != selEnd || erased < 0) -1 else erased + 1
        // Lire le champ coûte un aller-retour avec l'app : après l'image, pas pendant.
        afterFrame { if (!resumeWord()) { readContext(); updateAutoCaps(); showSuggestions() } }
    }

    /** Le mot juste avant le mot en cours, séparé par une seule espace (« a vec »), ou null. */
    private fun wordBeforeSpace(ic: InputConnection, literal: String): String? {
        val before = ic.getTextBeforeCursor(literal.length + 42, 0)?.toString() ?: return null
        if (!before.endsWith(literal)) return null
        val b = before.dropLast(literal.length)
        if (!b.endsWith(" ") || b.endsWith("  ")) return null
        return WORD_END.find(b.dropLast(1))?.value?.takeIf { w -> w.all { it.isLetter() } }
    }

    /** Le mot juste avant le curseur, après une espace (pour le mot d'avant d'un mot recollé). */
    private fun wordBefore(ic: InputConnection): String? {
        val b = ic.getTextBeforeCursor(42, 0)?.toString()?.trimEnd() ?: return null
        if (b.isEmpty() || b.last() in ".!?\n") return null
        return WORD_END.find(b)?.value?.replace('’', '\'')
    }

    /**
     * Après ⌫ : si le curseur est juste au bout d'un mot (« bon|jour » une fois l'espace parasite
     * effacée), ce mot redevient le mot en cours. La suite s'y rattache et il est corrigé en entier.
     */
    private fun resumeWord(): Boolean {
        if (!fieldSuggests || typed.isNotEmpty() || bandEditor != null || selStart != selEnd) return false
        val ic = currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: return false
        // Au milieu d'un mot (curseur déplacé à la main) : on n'y touche pas.
        if (ic.getTextAfterCursor(1, 0)?.firstOrNull()?.isLetterOrDigit() == true) return false
        val word = WORD_END.find(before)?.value?.trimStart('\'', '’', '-') ?: return false
        if (word.isEmpty() || word.length > 40 || !word[0].isLetter()) return false
        val rest = before.substring(0, before.length - word.length)
        val trimmed = rest.trimEnd()
        sentenceStart = trimmed.isEmpty() || trimmed.last() in ".!?\n"
        prevWord = if (sentenceStart || trimmed.length == rest.length) null
            else WORD_END.find(trimmed)?.value?.replace('’', '\'')
        pendingEdits++
        ic.beginBatchEdit()
        ic.deleteSurroundingText(word.length, 0)
        ic.setComposingText(word, 1)
        ic.endBatchEdit()
        typed.set(word.replace('’', '\''))
        // ⌫ tenu appuyé va plus vite que la reprise : le mot peut déjà avoir perdu des lettres.
        resumed = if (fieldLearns) lastCommit?.takeIf {
            it.final.startsWith(word) && System.currentTimeMillis() - it.time < RETYPE_MS
        }.let { Resumed(word, it, cut = it != null && word.length < it.final.length) } else null
        // Revalidé tel quel (espace aussitôt), le mot n'est pas corrigé une 2ᵉ fois.
        keepAsTyped = word
        shift.autoCaps(false)
        requestSuggestions()
        view?.invalidate()
        return true
    }

    override fun pickSuggestion(slot: Int) {
        val t0 = System.nanoTime()
        pickSuggestionImpl(slot)
        Bench.action.add(System.nanoTime() - t0)
    }

    private fun pickSuggestionImpl(slot: Int) {
        flushGesture()
        val text = slotText.getOrNull(slot) ?: return
        val ic = target() ?: return
        when {
            text.startsWith(GIF_PREFIX) || text.startsWith(STICKER_PREFIX) -> {
                val sticker = text.startsWith(STICKER_PREFIX)
                val g = if (sticker) Media.stickers(this).get(text.removePrefix(STICKER_PREFIX)) ?: return
                    else Media.gifs(this).get(text.removePrefix(GIF_PREFIX)) ?: return
                // « :bravo » : le mot appelant disparaît ; sinon le texte tapé reste.
                if (afterColon && typed.isNotEmpty()) {
                    pendingEdits++
                    ic.beginBatchEdit(); ic.commitText("", 1); ic.deleteSurroundingText(1, 0); ic.endBatchEdit()
                    resetComposing()
                }
                if (sticker) sendSticker(g) else sendGif(g)
                return
            }
            text == UNDO_PREFIX -> { undoRewrite(); return }
            text == MISS_PREFIX -> {
                flagged?.let { noteMiss(it.copy(time = System.currentTimeMillis())) }
                flagged = null
                flash(L("Raté noté ✓", "Miss logged ✓"))
                return
            }
            text.startsWith(FORGET_PREFIX) -> { flagged = null; forget(text.removePrefix(FORGET_PREFIX)); return }
            text == BACK_PREFIX -> { flagged = null; showSuggestions(); return }
            text.startsWith(GESTURE_PREFIX) -> { replaceTraced(text.removePrefix(GESTURE_PREFIX)); return }
            text.startsWith(CLIP_PREFIX) -> {
                clipOffered = Media.clips.recent(System.currentTimeMillis(), Long.MAX_VALUE)?.time ?: clipOffered
                pasteClip(text.removePrefix(CLIP_PREFIX))
                return
            }
        }
        val literal = typed.toString()
        traced = null
        afterGesture = false
        if (fieldLearns) checkResumed(literal, text)
        pendingEdits++
        ic.beginBatchEdit()
        ic.commitText(text, 1)
        ic.commitText(" ", 1)
        ic.endBatchEdit()
        if (typed.isNotEmpty() && text == literal && fieldLearns) Engine.user.insist(literal)
        if (typed.isNotEmpty() && fieldLearns) Engine.suggest?.let { e -> workerHandler.post { e.picked(literal, text) } }
        committed(text, if (typed.isNotEmpty()) typed.copy() else null)
        typed.clear()
        generation++
        lastCorrection = null
        autoSpace = true
        spaceAfterWord = false
        shift.typed()
        shift.autoCaps(false)
        showSuggestions()
        view?.invalidate()
    }

    private fun resetComposing() {
        resumed = null
        erased = 0
        lastCommit = null
        traced = null
        afterGesture = false
        typed.clear()
        keepAsTyped = null
        generation++
        lastCorrection = null
        autoSpace = false
        spaceAfterWord = false
    }

    /** Le mot qui précède le curseur et le début de phrase, d'après le texte du champ. */
    private fun readContext() {
        val before = target()?.getTextBeforeCursor(64, 0)?.toString() ?: ""
        val trimmed = before.trimEnd()
        sentenceStart = trimmed.isEmpty() || trimmed.last() in ".!?\n"
        prevWord = if (sentenceStart || trimmed.length == before.length) null
        else Regex("[\\p{L}'’-]+$").find(trimmed)?.value?.replace('’', '\'')
    }

    // --- Suggestions --------------------------------------------------------------------------

    private fun ctx() = Context(prevWord, sentenceStart)

    /** Calcule les suggestions du mot en cours sur le fil dédié, puis les affiche. */
    private fun requestSuggestions() {
        val engine = Engine.suggest
        if (!fieldSuggests || engine == null) { showSuggestions(); return }
        engine.proximity = view?.proximity()
        val gen = ++generation
        val snapshot = typed.copy()
        val c = ctx()
        val task = FutureTask {
            val t0 = System.nanoTime()
            engine.forWord(snapshot, c).also {
                val d = System.nanoTime() - t0
                Bench.suggest.add(d)
                if (Build.VERSION.SDK_INT >= 31) hint?.reportActualWorkDuration(d)
            }
        }
        pending = task
        pendingGen = gen
        // Seul le calcul périmé est retiré de la file, pas l'apprentissage qui l'attend.
        workerHandler.removeCallbacksAndMessages(suggestToken)
        workerHandler.postAtTime({
            task.run()
            main.post(Bench.named("suggestions : affichage") {
                if (gen == generation) { result = task.get(); resultGen = gen; showSuggestions() }
            })
        }, suggestToken, SystemClock.uptimeMillis())
    }

    /** Résultat pour le mot en cours : celui du fil s'il est à jour, sinon calculé tout de suite. */
    private fun resultFor(t: Typed): SuggestResult? {
        if (resultGen == generation && result?.typed == t.toString()) return result
        // Le calcul de ce mot est déjà lancé : on le termine (ou on l'attend), sans le refaire.
        val p = pending
        if (p != null && pendingGen == generation) {
            p.run()
            try {
                return p.get(50, TimeUnit.MILLISECONDS).also { result = it; resultGen = generation }
            } catch (_: Exception) {}
        }
        val engine = Engine.suggest ?: return null
        engine.proximity = view?.proximity()
        return engine.forWord(t, ctx()).also { result = it; resultGen = generation }
    }

    private fun showSuggestions() {
        val v = view ?: return
        if (emojiQuery != null) return
        val texts = arrayOfNulls<String>(3)
        slotText.fill(null)
        if (toolsOpen) return
        var bold = -1
        val engine = Engine.suggest
        if (typed.isNotEmpty()) rwUndo = null
        // Juste après « Remplacer » : un toucher remet le texte d'origine.
        if (rwUndo != null && panel == Panel.NONE && bandEditor == null) {
            slotText[1] = UNDO_PREFIX
            v.setSuggestions(arrayOf(null, L("↶ Annuler", "↶ Undo"), null), 1)
            return
        }
        // Une copie toute récente est proposée au centre de la barre, une fois.
        if (typed.isEmpty() && panel == Panel.NONE && fieldSuggests) {
            val c = Media.clips.recent(System.currentTimeMillis(), CLIP_OFFER_MS)
            if (c != null && c.time > clipOffered) {
                slotText[1] = CLIP_PREFIX + c.text
                v.setSuggestions(arrayOf(null, L("Coller « ${c.text.trim().take(40)} »", "Paste “${c.text.trim().take(40)}”"), null), 1)
                return
            }
        }
        // Après un geste : le mot tracé au centre, les autres choix autour.
        val tr = traced
        if (tr != null && typed.isEmpty()) {
            val choices = if (tr.shown) listOf(tr.alts.getOrNull(0), tr.word, tr.alts.getOrNull(1)) else listOf(tr.alts.getOrNull(1), tr.alts.getOrNull(0), tr.alts.getOrNull(2))
            for (i in 0..2) { slotText[i] = choices[i]?.let { GESTURE_PREFIX + it }; texts[i] = choices[i] }
            v.setSuggestions(texts, if (tr.shown) 1 else -1)
            return
        }
        if (fieldSuggests && engine != null) {
            if (typed.isEmpty()) {
                if (mode == KeyType.LETTERS) { requestPredictions(engine); return }
            } else {
                val r = result?.takeIf { resultGen == generation && it.typed == typed.toString() }
                if (r != null) {
                    val literal = r.typed
                    val center = r.autoCorrect?.takeIf { fieldCorrects && literal != keepAsTyped } ?: literal
                    slotText[1] = center
                    if (center != literal) { slotText[0] = literal; bold = 1 }
                    val rest = r.candidates.map { it.text }.filter { it != center && it != literal }.distinct()
                    var k = 0
                    for (i in intArrayOf(0, 2)) if (slotText[i] == null && k < rest.size) slotText[i] = rest[k++]
                    for (i in 0..2) texts[i] = slotText[i]
                    if (center != literal) texts[0] = L("« $literal »", "“$literal”")
                    // Un de vos mots clés de GIF (ou de sticker) : la vignette prend la case de gauche.
                    val gif = gifFor(literal)
                    val hit = gif ?: stickerFor(literal)
                    hit?.let { g ->
                        val store = if (gif != null) Media.gifs(this) else Media.stickers(this)
                        val img = Media.thumbnail(this, g, 160, store) { main.post(Bench.named("vignette GIF") { showSuggestions() }) }
                        slotText[0] = (if (gif != null) GIF_PREFIX else STICKER_PREFIX) + g.id
                        // La vignette seule : le mot est déjà au centre de la barre.
                        texts[0] = ""
                        v.setSuggestions(texts, bold, arrayOf(img, null, null))
                        return
                    }
                } else {
                    // En attendant le moteur : la frappe seule, au centre.
                    texts[1] = typed.toString()
                }
            }
        }
        v.setSuggestions(texts, bold)
    }

    /** Mots suivants, calculés sur le fil des suggestions (la barre garde l'ancien contenu ~1 ms). */
    private fun requestPredictions(engine: com.didyme.touche.predict.Suggest) {
        val gen = generation
        val c = ctx()
        workerHandler.post {
            val p = engine.predict(c)
            main.post(Bench.named("mots suivants : affichage") {
                if (gen != generation || typed.isNotEmpty()) return@named
                slotText.fill(null)
                val order = intArrayOf(1, 0, 2)
                p.forEachIndexed { i, cand -> slotText[order[i]] = cand.text }
                view?.setSuggestions(slotText.copyOf(), -1)
            })
        }
    }

    /** GIF personnel appelé par le mot tapé (option : seulement après « : »). */
    private fun gifFor(word: String): com.didyme.touche.gif.MyGif? {
        if (prefs.gifColonOnly && !afterColon) return null
        return Media.gifs(this).matching(word, onlySuggested = true).firstOrNull()
    }

    /** Sticker appelé par le mot tapé (même réglage que les GIF). */
    private fun stickerFor(word: String): com.didyme.touche.gif.MyGif? {
        if (prefs.gifColonOnly && !afterColon) return null
        return Media.stickers(this).matching(word, onlySuggested = true).firstOrNull()
    }

    // --- Traduire en écrivant -------------------------------------------------------------------
    //
    // On tape dans le bandeau (un éditeur interne : suggestions et correction comme d'habitude) ;
    // le champ de l'app montre la traduction, en texte composé, mise à jour au fil de la frappe.
    // ↵ ou ✕ la valide. Moteurs dans le processus `:moteurs`, modèles empruntés à Réserve.

    private val engines by lazy { com.didyme.touche.moteurs.Engines(this).also { it.listener = engineListener } }
    private var bandEditor: BandEditor? = null
    /** Réserve a été ouverte depuis le bandeau : il se rouvre au retour dans le champ. */
    private var resumeBand = false
    /**
     * L'autre langue que le français, et le sens (⇄) : retenus par app. D'ordinaire on écrit en
     * français ; inversé, on écrit dans l'autre langue et le champ reçoit du français.
     */
    private var bandForeign = "en"
    private var bandReversed = false
    private val bandSrc get() = if (bandReversed) bandForeign else "fr"
    private val bandTgt get() = if (bandReversed) "fr" else bandForeign
    private var bandSeq = 0
    /**
     * Traduction par Gemma (réglage, et Gemma installé) : rien pendant la frappe ; ↵ traduit tout
     * le bandeau, un second ↵ valide. Sinon Bergamot traduit en direct.
     */
    private var bandGemma = false
    private var trSeq = 500_000  // loin des numéros de la reformulation et des questions
    private var trRunning = false
    /** Le texte du bandeau que la traduction affichée rend. */
    private var trFor = ""
    private var bandShown = ""
    private var bandMissing: List<String> = emptyList()
    /** ↵ pendant qu'une traduction est en route : valider à son arrivée. */
    private var validateWhenTranslated = false
    private var cardText: String? = null
    private var cardSeq = -1
    /** Le texte copié, et la demande par laquelle Gemma reprend sa traduction (-1 : aucune). */
    private var cardSource = ""
    private var cardGemma = -1
    private var langMode = LangMode.TRANSLATE
    private enum class LangMode { TRANSLATE, DICTATION }

    private val bandTranslate = Bench.named("bande : traduction") {
        val e = bandEditor ?: return@named
        if (bandGemma) { resetGemmaTranslation(); return@named }
        val text = e.content
        bandSeq++
        if (text.isBlank()) { onBandTranslation(bandSeq, ""); return@named }
        engines.translate(bandSeq, text, bandSrc, bandTgt)
    }

    /** Gemma traduit-il de [src] vers [tgt] : voulu, installé, et bon dans ces langues ? Sinon c'est Bergamot. */
    private fun byGemma(src: String, tgt: String) =
        prefs.translateGemma && com.didyme.touche.moteurs.Rewriter.suits(src, tgt) && !rewriteMissing()

    /** Les langues du bandeau ont changé : le moteur aussi, peut-être. */
    private fun chooseBandEngine() {
        val gemma = byGemma(bandSrc, bandTgt)
        if (gemma != bandGemma) {
            // Ce que l'autre moteur était en train de traduire ne doit plus s'écrire.
            if (bandGemma) resetGemmaTranslation() else { bandSeq++; validateWhenTranslated = false; engines.rewritePrepare(prefs.rewriteGpu) }
            bandGemma = gemma
        }
        bandMissing = if (bandGemma) emptyList() else translationMissing(bandSrc, bandTgt)
    }

    private fun openBand() {
        val v = view ?: return
        if (bandEditor != null) return
        if (typed.isNotEmpty()) { currentInputConnection?.finishComposingText(); resetComposing() }
        val kept = prefs.translateTo[currentInputEditorInfo?.packageName ?: ""] ?: "en"
        bandReversed = kept.startsWith("<"); bandForeign = kept.removePrefix("<")
        bandEditor = BandEditor(v) { s, e, cs, ce -> onBandChanged(s, e, cs, ce) }
        bandGemma = byGemma(bandSrc, bandTgt)
        trRunning = false; trFor = ""
        bandMissing = if (bandGemma) emptyList() else translationMissing(bandSrc, bandTgt)
        // Gemma se charge pendant que l'on écrit.
        if (bandGemma) engines.rewritePrepare(prefs.rewriteGpu)
        // La frappe du bandeau suggère et corrige toujours, quel que soit le champ de l'app.
        fieldSuggests = prefs.suggestions; fieldCorrects = fieldSuggests && prefs.autoCorrect; fieldLearns = fieldSuggests && prefs.learn
        fieldCapsSentences = true
        selStart = 0; selEnd = 0; pendingEdits = 0
        resetComposing(); sentenceStart = true; prevWord = null
        offerCopiedText()
        renderBand()
        updateAutoCaps()
        showSuggestions()
    }

    /** Ferme le bandeau ; [commit] : la traduction reste dans le champ. */
    private fun closeBand(commit: Boolean) {
        val e = bandEditor ?: return
        main.removeCallbacks(bandTranslate)
        if (trRunning || cardGemma >= 0) { engines.rewriteStop(); trRunning = false; cardGemma = -1 }
        trFor = ""; trNote = null; trFallback = -1
        val app = currentInputConnection
        if (commit && bandShown.isNotEmpty()) app?.finishComposingText() else app?.setComposingText("", 1)
        bandEditor = null
        bandShown = ""
        cardText = null
        if (aidBand) { aidEnd(); currentInputEditorInfo?.let { view?.enterIcon = enterIconFor(it) } }
        consigne = false; klipyBand = false; aidBand = false
        e.clear()
        view?.band = null
        resetComposing()
        currentInputEditorInfo?.let { readField(it) }
        afterFrame { readContext(); updateAutoCaps(); showSuggestions() }
    }

    override fun closeBand() { if (consigne) closeConsigne(null) else closeBand(commit = true) }

    /** ↵ : la traduction est écrite dans le champ ; le bandeau reste ouvert, vide, pour la suite. */
    private fun validateBand() {
        val e = bandEditor ?: return
        if (consigne) {
            if (typed.isNotEmpty()) { pendingEdits++; e.beginBatchEdit(); finishWord(correct = true, sep = ""); e.endBatchEdit() }
            closeConsigne(if (klipyBand) e.content.trim() else e.content.trim().takeIf { it.isNotEmpty() })
            return
        }
        if (typed.isNotEmpty()) { pendingEdits++; e.beginBatchEdit(); finishWord(correct = true, sep = ""); e.endBatchEdit() }
        main.removeCallbacks(bandTranslate)
        if (bandGemma) {
            val content = e.content
            when {
                content.isBlank() -> {}
                trRunning -> validateWhenTranslated = true
                bandShown.isNotEmpty() && trFor == content -> finishBandText()
                else -> translateWithGemma(content)
            }
            return
        }
        if (inFlight()) {
            validateWhenTranslated = true
            bandTranslate.run()
            return
        }
        finishBandText()
    }

    private var translatedFor = ""
    private fun inFlight() = translatedFor != bandEditor?.content

    /** ↵ : Gemma traduit tout le bandeau ; la traduction s'écrit dans le champ au fil de l'eau. */
    private fun translateWithGemma(content: String) {
        if (content.length > com.didyme.touche.moteurs.Rewriter.MAX_CHARS) { bergamotTakesOver(content, L("trop long pour Gemma", "too long for Gemma")); return }
        // La carte du texte copié attendra : votre message passe devant.
        if (cardGemma >= 0) { engines.rewriteStop(); cardGemma = -1 }
        trSeq++
        trRunning = true
        trFor = content
        trNote = null
        validateWhenTranslated = false
        renderBand()
        engines.translate(trSeq, content, langNameFr(bandSrc).lowercase(), langNameFr(bandTgt).lowercase(), prefs.rewriteGpu)
    }

    private var trNote: String? = null
    /** La traduction affichée est de Bergamot, faute de Gemma. */
    private var trFallback = -1

    /** Gemma ne peut pas traduire [content] ([why]) : Bergamot le fait, s'il a cette langue. */
    private fun bergamotTakesOver(content: String, why: String) {
        if (translationMissing(bandSrc, bandTgt).isNotEmpty()) { trRunning = false; validateWhenTranslated = false; trFor = content; trNote = why; renderBand(); return }
        trRunning = true
        trFor = content
        trNote = "$why · Bergamot"
        trFallback = ++bandSeq + 300_000
        renderBand()
        engines.translate(trFallback, content, bandSrc, bandTgt)
    }

    private fun onGemmaTranslation(text: String, done: Boolean) {
        if (bandEditor == null) return
        bandShown = text
        currentInputConnection?.setComposingText(text, 1)
        if (done) {
            trRunning = false
            if (validateWhenTranslated && text.isNotEmpty()) { finishBandText(); return }
        }
        renderBand()
    }

    /** Sens changé : la traduction affichée ne vaut plus, le champ est vidé jusqu'au prochain ↵. */
    private fun resetGemmaTranslation() {
        if (trRunning) { engines.rewriteStop(); trRunning = false; trSeq++ }
        trFor = ""; trNote = null; trFallback = -1
        bandShown = ""
        currentInputConnection?.setComposingText("", 1)
        renderBand()
    }

    private fun finishBandText() {
        validateWhenTranslated = false
        trFor = ""; trNote = null
        currentInputConnection?.finishComposingText()
        bandShown = ""
        translatedFor = ""
        bandEditor?.clear()
        resetComposing(); sentenceStart = true; prevWord = null
        renderBand(); updateAutoCaps(); showSuggestions()
    }

    private fun onBandChanged(s: Int, e: Int, cs: Int, ce: Int) {
        if (bandEditor == null) return
        if (consigne) { onUpdateSelection(selStart, selEnd, s, e, cs, ce); renderBand(); return }
        if (bandMissing.isNotEmpty()) bandMissing = translationMissing(bandSrc, bandTgt)
        onUpdateSelection(selStart, selEnd, s, e, cs, ce)
        renderBand()
        if (bandGemma) return
        main.removeCallbacks(bandTranslate)
        main.postDelayed(bandTranslate, 120)
    }

    private fun onBandTranslation(seq: Int, text: String) {
        if (seq != bandSeq || bandEditor == null) return
        translatedFor = bandEditor!!.content
        bandShown = text
        currentInputConnection?.setComposingText(text, 1)
        if (validateWhenTranslated) finishBandText()
    }

    private fun renderBand() {
        val e = bandEditor ?: return
        if (aidBand) { renderAidBand(e); return }
        if (consigne) {
            view?.band = KeyboardView.Band("Klipy", "Search KLIPY", e.content, e.cursor, e.composingStart, e.composingEnd,
                L("↵ cherche · ✕ revient", "↵ searches · ✕ goes back"), null, null, languages = false)
            return
        }
        val note = when {
            bandMissing.isNotEmpty() -> bandInstallNote()
            bandGemma -> when {
                trNote != null && trFor == e.content -> if (!trRunning && bandShown.isNotEmpty()) L("↵ valide · ", "↵ confirms · ") + trNote else trNote
                trRunning -> if (validateWhenTranslated) L("Gemma traduit… puis valide", "Gemma is translating… then confirms") else L("Gemma traduit…", "Gemma is translating…")
                bandShown.isNotEmpty() && trFor == e.content -> L("↵ valide · Gemma", "↵ confirms · Gemma")
                bandShown.isNotEmpty() -> L("texte modifié : ↵ retraduit", "text changed: ↵ translates again")
                e.content.isBlank() -> currentInputEditorInfo?.packageName?.let(::appLabel)
                else -> L("↵ traduit avec Gemma", "↵ translates with Gemma")
            }
            else -> currentInputEditorInfo?.packageName?.let(::appLabel)
        }
        view?.band = KeyboardView.Band(
            "${bandSrc.uppercase()} → ${bandTgt.uppercase()}", L("Écrivez en ${langName(bandSrc).lowercase()}…", "Write in ${langName(bandSrc)}…"), e.content, e.cursor, e.composingStart, e.composingEnd,
            note, cardText, cardText?.let { L("Texte copié · ${langName(bandTgt).lowercase()} → ${langName(bandSrc).lowercase()}", "Copied text · ${langName(bandTgt)} → ${langName(bandSrc)}") },
        )
    }

    private fun appLabel(pkg: String): String? = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { null }

    /** Un texte copié récemment, sans doute dans la langue de l'interlocuteur : traduit pour vous seul. */
    private fun offerCopiedText() {
        if (bandReversed) return
        val c = Media.clips.recent(System.currentTimeMillis(), 5 * 60_000L) ?: return
        val text = c.text.trim()
        if (text.isEmpty() || text.length > 1000 || looksFrench(text) || translationMissing(bandTgt, bandSrc).isNotEmpty()) return
        cardGemma = -1
        cardSource = text
        cardSeq = ++bandSeq + 100_000
        engines.translate(cardSeq, text, bandTgt, bandSrc)
    }

    /** Bergamot n'a pas pu non plus. */
    private fun fallbackFailed() {
        trFallback = -1; trRunning = false; validateWhenTranslated = false
        trNote = L("la traduction a échoué", "translation failed")
        renderBand()
    }

    /** Bergamot a traduit le texte copié ; Gemma le reprend, si rien d'autre ne l'occupe. */
    private fun refineCard() {
        if (trRunning || bandEditor == null || cardText == null || !byGemma(bandTgt, bandSrc)) return
        cardGemma = ++trSeq
        engines.translate(cardGemma, cardSource, langNameFr(bandTgt).lowercase(), langNameFr(bandSrc).lowercase(), prefs.rewriteGpu)
    }

    /** Rien à traduire : le texte est déjà en français. */
    private fun looksFrench(text: String): Boolean {
        val s = Engine.suggest ?: return false
        return com.didyme.touche.predict.looksFrench(text, s.dictionary("fr") ?: return false, s.dictionary("en"))
    }

    override fun bandLanguages() { if (consigne) return; langMode = LangMode.TRANSLATE; openPanel(Panel.LANGS) }

    /** ⇄ : on écrit dans l'autre langue. Le texte déjà tapé est retraduit dans le nouveau sens. */
    override fun swapBand() {
        if (consigne || bandEditor == null) return
        bandReversed = !bandReversed
        keepBandLanguages()
        chooseBandEngine()
        if (bandMissing.isNotEmpty() && requestModels(bandMissing, "Pour traduire ${pairName()} en écrivant")) resumeBand = true
        cardText = null; cardSeq = -1; cardGemma = -1
        offerCopiedText()
        renderBand()
        bandTranslate.run()
    }

    private fun keepBandLanguages() {
        currentInputEditorInfo?.packageName?.let { pkg -> prefs.translateTo = prefs.translateTo + (pkg to (if (bandReversed) "<" else "") + bandForeign) }
    }

    private fun pairName() = "du ${langNameFr(bandSrc).lowercase()} vers le ${langNameFr(bandTgt).lowercase()}"

    // --- Langues et modèles (Réserve) ------------------------------------------------------------

    private val LANGS = listOf("fr", "en", "es", "de", "it", "pt", "nl", "pl", "cs", "uk", "ru")
    /** Le nom d'une langue, dans la langue de l'interface. */
    private fun langName(c: String) = (if (com.didyme.touche.Lang.french) NAMES_FR else NAMES_EN)[c] ?: c
    /** En français, toujours : pour les consignes à Gemma et les demandes à Réserve. */
    private fun langNameFr(c: String) = NAMES_FR[c] ?: c
    private val NAMES_FR = mapOf(
        "fr" to "Français", "en" to "Anglais", "es" to "Espagnol", "de" to "Allemand", "it" to "Italien", "pt" to "Portugais",
        "nl" to "Néerlandais", "pl" to "Polonais", "cs" to "Tchèque", "uk" to "Ukrainien", "ru" to "Russe", "sk" to "Slovaque", "zh" to "Chinois",
    )
    private val NAMES_EN = mapOf(
        "fr" to "French", "en" to "English", "es" to "Spanish", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
        "nl" to "Dutch", "pl" to "Polish", "cs" to "Czech", "uk" to "Ukrainian", "ru" to "Russian", "sk" to "Slovak", "zh" to "Chinese",
    )

    private fun catalog() = com.didyme.touche.moteurs.Catalog.get(this)
    private fun installed(): Set<String> = com.didyme.touche.moteurs.Models.installed(this)
    private fun translationMissing(src: String, tgt: String) =
        com.didyme.touche.moteurs.Catalog.translation(catalog(), src, tgt).filterNot { it in installed() }
    private fun dictationMissing(lang: String) =
        com.didyme.touche.moteurs.Catalog.dictation(catalog(), lang).filterNot { it in installed() }
    private fun sizeOf(ids: List<String>) = ids.sumOf { catalog()[it]?.sizeBytes ?: 0L }
    private fun mo(bytes: Long) = com.didyme.touche.sizeLabel(bytes)

    /**
     * Ouvre la feuille de Réserve pour installer [ids] ; false si Réserve n'est pas là. Version
     * autonome sans Réserve : lance le téléchargement (suivi par [downloadsChanged]), et false.
     */
    private fun requestModels(ids: List<String>, purpose: String): Boolean {
        if (!com.didyme.reserve.client.Reserve.available(this)) {
            downloads?.enqueue(ids.mapNotNull { catalog()[it] })
            return false
        }
        try {
            startActivity(com.didyme.reserve.client.Reserve.requestIntent(ids, purpose).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { return false }
        return true
    }

    // --- Version autonome : téléchargement des modèles ---------------------------------------------

    /** La file de téléchargement (version autonome), null dans la version « reserve ». */
    private val downloads by lazy { com.didyme.touche.moteurs.Autonomy.downloads(this) }

    /** Les modèles passent par Réserve : version « reserve », ou version autonome avec Réserve installée. */
    private fun viaReserve() = downloads == null || com.didyme.reserve.client.Reserve.available(this)

    /** Un panneau qui attend un téléchargement : encore ouvert ?, le redessiner, que faire une fois prêt. */
    private class Awaiting(val ids: List<String>, val alive: () -> Boolean, val show: () -> Unit, val ready: () -> Unit)
    private var awaiting: Awaiting? = null

    /** Progression d'un téléchargement : le panneau qui l'attend, et le bandeau de traduction. */
    private val downloadsChanged: () -> Unit = {
        val snap = downloads?.snapshot().orEmpty()
        awaiting?.let { a ->
            when {
                !a.alive() -> awaiting = null
                // Plus dans la file : fini (ou annulé) ; installed() ne se lit qu'à ce moment.
                a.ids.none { it in snap } && a.ids.all { it in installed() } -> { awaiting = null; a.ready() }
                else -> a.show()
            }
        }
        if (bandMissing.isNotEmpty() && bandEditor != null) {
            if (bandMissing.none { it in snap }) bandMissing = translationMissing(bandSrc, bandTgt)
            renderBand()
            if (bandMissing.isEmpty()) bandTranslate.run()
        }
    }

    /**
     * Le bouton d'un panneau « modèle à installer ». Par Réserve : sa feuille. Version autonome :
     * « Télécharger », puis la progression (un nouveau toucher arrête).
     */
    private fun needAction(ids: List<String>): String {
        if (viaReserve()) return if (com.didyme.reserve.client.Reserve.available(this)) L("Installer avec Réserve", "Install with Réserve") else L("Réserve n'est pas installée", "Réserve is not installed")
        val st = ids.mapNotNull { downloads!!.snapshot()[it] }
        st.firstNotNullOfOrNull { it.error }?.let { return L("Réessayer", "Try again") + " (${it.take(60)})" }
        if (st.isEmpty()) return L("Télécharger · ", "Download · ") + mo(sizeOf(ids))
        if (st.any { it.waitingNetwork }) return L("En attente du réseau · toucher pour arrêter", "Waiting for the network · tap to stop")
        val pct = 100 * st.sumOf { it.done } / sizeOf(ids).coerceAtLeast(1)
        return L("Téléchargement · $pct % · toucher pour arrêter", "Downloading · $pct% · tap to stop")
    }

    /**
     * Affiche un panneau « modèle à installer » ([show] le redessine) : si un téléchargement de
     * [ids] est déjà en cours, le panneau le suit et [ready] s'exécutera à la fin.
     */
    private fun needLabel(ids: List<String>, alive: () -> Boolean, show: () -> Unit, ready: () -> Unit): String {
        if (!viaReserve() && ids.any { it in downloads!!.snapshot() }) awaiting = Awaiting(ids, alive, show, ready)
        return needAction(ids)
    }

    /**
     * Toucher du bouton : Réserve s'ouvre (true : rouvrir le panneau au retour), ou le téléchargement
     * démarre et se suit dans le panneau ; un second toucher pendant le téléchargement l'arrête.
     */
    private fun onNeed(ids: List<String>, purpose: String, alive: () -> Boolean, show: () -> Unit, ready: () -> Unit): Boolean {
        if (viaReserve()) return requestModels(ids, purpose)
        val q = downloads!!
        val snap = q.snapshot()
        if (ids.any { snap[it]?.error == null && it in snap }) {
            ids.forEach(q::cancel)
            awaiting = null
        } else {
            q.enqueue(ids.mapNotNull { catalog()[it] })
            awaiting = Awaiting(ids, alive, show, ready)
        }
        show()
        return false
    }

    /** Bandeau de traduction dont les modèles manquent : à installer, ou téléchargement en cours. */
    private fun bandInstallNote(): String {
        val st = bandMissing.mapNotNull { downloads?.snapshot()?.get(it) }
        return when {
            viaReserve() || st.isEmpty() -> L("à installer : touchez la langue", "to install: tap the language")
            st.any { it.error != null } -> L("échec du téléchargement : touchez la langue", "download failed: tap the language")
            st.any { it.waitingNetwork } -> L("téléchargement : en attente du réseau", "download: waiting for the network")
            else -> (100 * st.sumOf { it.done } / sizeOf(bandMissing).coerceAtLeast(1)).let { L("téléchargement · $it %", "downloading · $it%") }
        }
    }

    private fun langPanel(): View {
        val theme = KeyboardTheme.resolve(this, prefs.theme)
        val inst = installed()
        return if (langMode == LangMode.TRANSLATE) {
            val items = LANGS.filter { it != "fr" }.map { c ->
                val pair = if (bandReversed) c to "fr" else "fr" to c
                val miss = com.didyme.touche.moteurs.Catalog.translation(catalog(), pair.first, pair.second).filterNot { it in inst }
                LangItem(c, langName(c), if (miss.isEmpty() || byGemma(pair.first, pair.second)) L("prêt", "ready") else mo(sizeOf(miss)), c == bandForeign)
            }
            if (bandReversed) LangPanel(this, theme, this, L("Écrire en", "Write in"), L("traduit en français", "translated into French"), items, L("Retenu pour cette app", "Remembered for this app")) { c -> pickTranslation(c) }
            else LangPanel(this, theme, this, L("Traduire en", "Translate into"), L("depuis le français", "from French"), items, L("Retenu pour cette app", "Remembered for this app")) { c -> pickTranslation(c) }
        } else {
            val items = LANGS.map { c ->
                val miss = com.didyme.touche.moteurs.Catalog.dictation(catalog(), c).filterNot { it in inst }
                val live = "kroko-$c" in catalog()
                LangItem(c, langName(c), if (miss.isEmpty()) (if (live) L("direct", "live") else L("prêt", "ready")) else mo(sizeOf(miss)), c == prefs.dictationLang)
            }
            LangPanel(this, theme, this, L("Langue de la dictée", "Dictation language"), L("direct : FR, EN, DE, ES", "live: FR, EN, DE, ES"), items, null) { c -> prefs.dictationLang = c; openPanel(Panel.DICTATION) }
        }
    }

    private fun pickTranslation(c: String) {
        bandForeign = c
        keepBandLanguages()
        chooseBandEngine()
        if (bandMissing.isNotEmpty() && requestModels(bandMissing, "Pour traduire ${pairName()} en écrivant")) resumeBand = true
        cardText = null; cardSeq = -1; cardGemma = -1
        panelBack()
        offerCopiedText()
        renderBand()
        bandTranslate.run()
    }

    // --- Aide IA -----------------------------------------------------------------------------------
    //
    // Un seul panneau, qui part du texte trouvé : la sélection, le champ, une copie récente, ou rien
    // (voir [Aid]). Gemma, dans `:moteurs`, réécrit le texte de l'utilisateur, ou répond à une demande :
    // l'échange vit là-bas tant que le panneau est ouvert, puis il est oublié. Le champ de l'app n'est
    // modifié qu'au toucher du bouton principal ; « Annuler » remet l'original.

    /** Un texte du champ, et où il s'y trouve. */
    private class RwSource(val text: String, val start: Int, val end: Int)
    private class RwUndo(val start: Int, val written: String, val original: String)
    /** Une réécriture. [to] : traduction, et sa langue d'arrivée ; [own] : le résultat peut remplacer le texte du champ. */
    private class AidJob(val input: String, val title: String, val instruction: String, val own: Boolean, val from: String? = null, val to: String? = null)
    /** Une demande et sa réponse (null : en cours) ; [shown] : la demande telle qu'on l'affiche. */
    private class AidTurn(val shown: String?, val sent: String, var answer: String? = null)
    private enum class AidScreen { HOME, CHOICES, ANSWER }

    private var aidPanel: AidPanel? = null
    private var aidScreen = AidScreen.HOME
    /** Les textes que l'on peut prendre, lus à l'ouverture (le bandeau a ensuite son propre curseur). */
    private val aidTexts = java.util.EnumMap<Aid.Source, String>(Aid.Source::class.java)
    /** Où sont ceux du champ. */
    private val aidPlaces = java.util.EnumMap<Aid.Source, RwSource>(Aid.Source::class.java)
    private var aidSource = Aid.Source.NONE
    private var aidCopyAge = Long.MAX_VALUE
    private var aidTitle = ""
    /** La réécriture affichée ; null : un échange ([aidTurns]). */
    private var aidJob: AidJob? = null
    private var aidVariant = 0
    private val aidTurns = ArrayList<AidTurn>()
    /** Le texte joint à l'échange, avec sa première demande. */
    private var aidAttached: String? = null
    private var aidAttachedName = ""
    /** Gemma écrit : [aidSeq] est attendu. */
    private var aidBusy = false
    private var aidSeq = 0
    private var aidCount = 0
    /** La dernière réponse complète. */
    private var aidResult: String? = null
    /** La conversation de `:moteurs` est perdue (erreur) : la demande suivante en ouvre une autre. */
    private var aidLost = false
    /** Le panneau se ferme pour écrire dans le bandeau : rien n'est oublié. */
    private var aidKeep = false
    /** Le bandeau sert à écrire une demande. */
    private var aidBand = false
    /** Le curseur de l'app pendant que le bandeau a le sien. */
    private var aidCursor = 0 to 0
    private var resumeAid = false
    private var rwReady = false
    private var rwUndo: RwUndo? = null
    /** Le bandeau sert à écrire une demande ou une recherche (et non à traduire). */
    private var consigne = false

    private fun openAid() {
        if (bandEditor != null) closeBand(commit = true)
        aidEnd()
        workerHandler.post { textLanguage }
        readAidTexts()
        aidSource = Aid.source(aidTexts.keys, aidCopyAge)
        openPanel(Panel.AID)
    }

    private fun readAidTexts() {
        val ic = currentInputConnection
        if (ic != null) {
            if (typed.isNotEmpty()) { ic.finishComposingText(); resetComposing() }
            val et = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = 100_000 }, 0)
            ic.getSelectedText(0)?.toString()?.let { t ->
                val at = if (et != null && et.selectionStart >= 0) et.startOffset + minOf(et.selectionStart, et.selectionEnd) else minOf(selStart, selEnd)
                keepPlace(Aid.Source.SELECTION, t, at)
            }
            if (et?.text != null) keepPlace(Aid.Source.FIELD, et.text.toString(), et.startOffset)
            else {
                val before = ic.getTextBeforeCursor(10_000, 0)?.toString() ?: ""
                keepPlace(Aid.Source.FIELD, before + (ic.getTextAfterCursor(10_000, 0)?.toString() ?: ""), maxOf(selEnd, 0) - before.length)
            }
        }
        val now = System.currentTimeMillis()
        Media.clips.recent(now, AID_COPY_MS)?.let { c ->
            c.text.trim().takeIf { it.isNotEmpty() }?.let { aidTexts[Aid.Source.COPY] = it; aidCopyAge = now - c.time }
        }
    }

    /** Sans les blancs autour, pour ne remplacer que le texte lui-même. */
    private fun keepPlace(s: Aid.Source, raw: String, start: Int) {
        val text = raw.trim()
        if (text.isEmpty() || start < 0) return
        val at = start + raw.length - raw.trimStart().length
        aidTexts[s] = text
        aidPlaces[s] = RwSource(text, at, at + text.length)
    }

    private fun rewriteMissing() = !com.didyme.touche.moteurs.Gemma.installed(this)

    private fun aidPanelView(): View {
        aidPanel = AidPanel(this, KeyboardTheme.resolve(this, prefs.theme), this, aidHost, mic = fieldMic,
            compact = (view?.keysHeight ?: 0) + aidExtra() < 340 * resources.displayMetrics.density)
        // Gemma se charge pendant que l'on choisit.
        if (rewriteMissing()) showAidMissing() else { if (aidScreen == AidScreen.HOME) engines.rewritePrepare(prefs.rewriteGpu); renderAid() }
        return aidPanel!!
    }

    private fun aidStrip(title: String, back: Boolean) { view?.stripBack = back; view?.stripTitle = title }

    private fun renderAid() {
        val p = aidPanel ?: return
        val text = aidTexts[aidSource]
        when (aidScreen) {
            AidScreen.HOME -> if (text == null) {
                aidStrip(L("Que voulez-vous faire ?", "What would you like to do?"), back = false)
                p.showStarts(if (aidTexts.isEmpty()) null else if (aidTexts.keys == setOf(Aid.Source.COPY)) L("Prendre le texte copié plus tôt", "Use the text copied earlier") else L("Partir d'un texte", "Start from a text"))
            } else {
                aidStrip(L("Que faire de ce texte ?", "What to do with this text?"), back = false)
                val to = langName(aidLanguages(text).second)
                val fresh = aidSource == Aid.Source.COPY && aidCopyAge <= Aid.FRESH_COPY_MS
                p.showText(if (fresh) L("Texte que vous venez de copier", "Text you just copied") else aidSource.label, text, tooLong(text),
                    Aid.actions(aidSource).map { it to it.label(to) },
                    if (aidSource.own) L("Ou dites ce que vous voulez…", "Or say what you want…") else L("Ou posez une question dessus…", "Or ask a question about it…"))
            }
            AidScreen.CHOICES -> {
                aidStrip(L("Quel texte ?", "Which text?"), back = true)
                p.showChoices(aidTexts.map { (s, t) -> Triple(s, s.label, t) } +
                    Triple(Aid.Source.NONE, Aid.Source.NONE.label, L("Écrire un nouveau message, trouver une idée, poser une question", "Write a new message, find an idea, ask a question")), aidSource)
            }
            AidScreen.ANSWER -> {
                aidStrip(aidTitle, back = true)
                val job = aidJob
                val apply = when {
                    job?.own != true -> L("Insérer dans mon message", "Insert into my message")
                    aidSource == Aid.Source.SELECTION -> L("Remplacer la sélection", "Replace the selection")
                    else -> L("Remplacer mon message", "Replace my message")
                }
                if (job != null) p.showAnswer(emptyList(), null, apply, L("Demander un changement…", "Ask for a change…"))
                else p.showAnswer(aidTurns.dropLast(1).map { it.shown to (it.answer ?: "") }, aidTurns.lastOrNull()?.shown, apply, L("Demander autre chose…", "Ask something else…"))
                aidResult?.let { p.showResult(it, true, aidChip()) } ?: p.showWaiting(aidWaiting())
            }
        }
    }

    private fun aidWaiting() = if (rwReady) L("Gemma écrit…", "Gemma is writing…") else L("Préparation de Gemma… quelques secondes (la toute première fois, un peu plus).", "Preparing Gemma… a few seconds (a bit longer the very first time).")

    private fun aidChip() = engines.gemmaUnit == com.didyme.touche.moteurs.Rewriter.CHIP_UNIT

    private fun tooLong(t: String): String? {
        val max = com.didyme.touche.moteurs.Rewriter.MAX_CHARS
        if (t.length <= max) return null
        return L("Ce texte est trop long pour Gemma : ${t.length} caractères, $max au plus. ", "This text is too long for Gemma: ${t.length} characters, $max at most. ") +
            if (aidSource == Aid.Source.COPY) L("Copiez-en une partie.", "Copy part of it.") else L("Sélectionnez-en une partie, puis rouvrez l'aide.", "Select part of it, then open this help again.")
    }

    /** De quelle langue (null : inconnue) vers laquelle traduire [text]. */
    private fun aidLanguages(text: String): Pair<String?, String> {
        val from = languageOf(text)
        val kept = prefs.translateTo[currentInputEditorInfo?.packageName ?: ""]?.removePrefix("<")
        return Aid.languages(com.didyme.touche.Lang.french, from ?: if (aidSource.own && com.didyme.touche.Lang.french) "fr" else null, kept?.takeIf { com.didyme.touche.moteurs.Rewriter.suits("fr", it) })
    }

    /** Les profils des 13 langues, lus à la première ouverture de l'aide. */
    private val textLanguage by lazy { com.didyme.touche.predict.TextLanguage(assets.open("langid.txt").bufferedReader().readText()) }

    /** La langue de [text], null si rien ne la dit. Quelques mots : le dictionnaire français les connaît mieux. */
    private fun languageOf(text: String): String? =
        if (text.length < 40 && looksFrench(text)) "fr" else textLanguage.guess(text)

    private fun showAidMissing(ids: List<String> = listOf(com.didyme.touche.moteurs.Gemma.toInstall(this))) {
        val p = aidPanel ?: return
        aidStrip(L("Aide IA", "AI help"), back = false)
        val alive = { aidPanel === p && panel == Panel.AID }
        val show = { showAidMissing(ids) }
        val ready = { openAid() }
        p.showNeed(gemmaNeedTitle(), gemmaNeedBody(ids), "Gemma 4 E2B · ${mo(sizeOf(ids))}", needLabel(ids, alive, show, ready)) {
            if (onNeed(ids, "Pour l'aide à l'écriture", alive, show, ready)) resumeAid = true
        }
    }

    private fun gemmaNeedTitle() = if (viaReserve()) L("Gemma 4 E2B s'installe dans Réserve", "Gemma 4 E2B installs in Réserve") else L("Gemma 4 E2B se télécharge une fois", "Gemma 4 E2B downloads once")
    private fun gemmaNeedBody(ids: List<String>) =
        if (com.didyme.touche.moteurs.Gemma.CHIP in ids) L("Fait pour le Tensor G6 de ce téléphone : il répond presque deux fois plus vite que le Gemma ordinaire.",
            "Made for this phone's Tensor G6: it answers almost twice as fast as the usual Gemma.")
        else if (viaReserve()) L("Le modèle des résumés de Verbatim : déjà là si vous vous en servez. Touche garde en plus sa propre préparation du modèle (environ 790 Mo).",
            "The model behind Verbatim's summaries: already there if you use it. Touche also keeps its own preparation of the model (about 790 MB).")
        else L("Depuis Hugging Face, vérifié, puis gardé sur le téléphone. Touche y ajoute sa propre préparation du modèle (environ 790 Mo).",
            "From Hugging Face, checked, then kept on the phone. Touche adds its own preparation of the model (about 790 MB).")

    /**
     * La consigne envoyée à Gemma. Il transforme volontiers une question en affirmation, et un
     * nouveau tirage redonnait la même phrase : on le lui dit explicitement.
     */
    private fun fullInstruction(job: AidJob, previous: String?) = buildString {
        append(if (job.to != null) "Traduis ce texte en ${langNameFr(job.to).lowercase()}, de façon naturelle." else job.instruction)
        if (job.input.trimEnd().endsWith("?")) append(" Le texte est une question : la réécriture doit rester une question et finir par « ? ».")
        // Un extrait suffit à s'en écarter, et le contexte est compté.
        if (previous != null) append(" Propose une formulation nettement différente de celle-ci : « ${previous.take(600)} ».")
    }

    /** Réécrit ou traduit ; [variant] > 0 : une autre version. */
    private fun aidRewrite(job: AidJob, variant: Int = 0) {
        val previous = aidResult.takeIf { variant > 0 }
        aidForget()
        aidJob = job; aidVariant = variant; aidTitle = job.title.replaceFirstChar { it.uppercase() }
        aidStart()
        if (job.to != null && previous == null) engines.translate(aidSeq, job.input, job.from?.let { langNameFr(it).lowercase() }, langNameFr(job.to).lowercase(), prefs.rewriteGpu)
        else {
            // La langue du texte est nommée, sauf si l'on en demande une autre, ou si c'est déjà celle des consignes.
            val lang = if (job.to != null || Aid.namesLanguage(job.instruction)) null else languageOf(job.input)?.takeIf { it != "fr" }
            engines.rewrite(aidSeq, job.input, fullInstruction(job, previous), lang?.let { langNameFr(it).lowercase() }, variant, prefs.rewriteGpu)
        }
    }

    /** Une nouvelle demande, avec [attached] ou sans texte. */
    private fun aidAsk(title: String, shown: String?, question: String, attached: String?, name: String) {
        aidForget()
        aidTitle = title; aidAttached = attached; aidAttachedName = name
        aidSend(shown, question)
    }

    /** La demande part, la première ou la suite de l'échange. */
    private fun aidSend(shown: String?, question: String) {
        val fresh = aidTurns.isEmpty() || aidLost
        aidLost = false
        aidTurns += AidTurn(shown, question)
        aidStart()
        val date = if (prefs.askDate) java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", java.util.Locale.FRANCE)) else null
        engines.ask(aidSeq, question, aidAttached.takeIf { fresh }, aidAttachedName, fresh, !prefs.askDetailed, date, prefs.rewriteGpu)
    }

    private fun aidStart() {
        aidSeq = AID_SEQ + ++aidCount
        aidBusy = true
        aidResult = null
        aidScreen = AidScreen.ANSWER
        renderAid()
    }

    /** La demande écrite dans le bandeau : sur le texte de départ, ou la suite de la réponse affichée. */
    private fun aidRequest(t: String) {
        val job = aidJob
        val last = aidResult
        when {
            aidScreen == AidScreen.ANSWER && last != null && job != null ->
                if (Aid.isQuestion(t)) aidAsk(L("Réponse", "Answer"), t, t, last, "le texte")
                else { keepRequest(t, job.own); aidRewrite(requested(last, t, job.own)) }
            aidScreen == AidScreen.ANSWER && aidTurns.isNotEmpty() -> {
                aidTitle = L("Réponse", "Answer")
                // Trop long pour le contexte : on repart du texte joint.
                if (aidLength() + t.length > aidBudget()) aidAsk(aidTitle, t, t, aidAttached, aidAttachedName) else aidSend(t, t)
            }
            aidSource.own && !Aid.isQuestion(t) -> { keepRequest(t, true); aidRewrite(requested(aidTexts[aidSource]!!, t, own = true)) }
            else -> aidAsk(L("Réponse", "Answer"), t, t, aidTexts[aidSource], aidSource.prompt)
        }
    }

    /** Une consigne libre ; « en anglais » est une traduction. */
    private fun requested(text: String, t: String, own: Boolean) = AidJob(text, t, t, own, to = Aid.translationTo(t))

    /** Seules les consignes de réécriture sont retenues, pour être reproposées ; jamais les questions. */
    private fun keepRequest(t: String, own: Boolean) { if (own) prefs.rewriteRecent = listOf(t) + prefs.rewriteRecent.filter { it != t } }

    /** Ce que l'échange occupe déjà (caractères). */
    private fun aidLength() = (aidAttached?.length ?: 0) + aidTurns.sumOf { it.sent.length + (it.answer?.length ?: 0) }

    /** Le contexte de 2 048 jetons, moins la réponse et la consigne, à ≈ 3 caractères par jeton. */
    private fun aidBudget() = (com.didyme.touche.moteurs.Rewriter.CONTEXT - 250 -
        (if (prefs.askDetailed) com.didyme.touche.moteurs.Rewriter.DETAILED_TOKENS else com.didyme.touche.moteurs.Rewriter.BRIEF_TOKENS)) * 3

    private fun onAidText(text: String, done: Boolean) {
        rwReady = true
        val job = aidJob
        val shown = if (job?.own == true && aidSource == Aid.Source.SELECTION) fitExcerpt(text) else text
        if (done) { aidBusy = false; aidResult = shown; if (job == null) aidTurns.lastOrNull()?.answer = shown }
        aidPanel?.showResult(shown, done, aidChip())
    }

    private fun onAidError(error: String) {
        aidBusy = false
        if (aidJob == null) { aidLost = true; aidTurns.removeLastOrNull() }
        aidPanel?.showError(L("Gemma n'a pas pu répondre : ", "Gemma could not answer: ") + error.take(160))
    }

    /**
     * Un extrait de phrase garde la casse de son premier mot et sa fin : Gemma y met volontiers une
     * majuscule et un point, même quand on lui demande de ne pas le faire.
     */
    private fun fitExcerpt(text: String): String {
        val src = aidTexts[Aid.Source.SELECTION] ?: return text
        if (text.isEmpty()) return text
        var t = text
        val first = src.first()
        val word = t.takeWhile { !it.isWhitespace() }
        if (first.isLowerCase() && t.first().isUpperCase() && word.drop(1).none { it.isUpperCase() }) t = t.replaceFirstChar { it.lowercase() }
        if (src.last() !in ".!?…" && t.last() == '.' && !t.endsWith("...")) t = t.dropLast(1)
        return t
    }

    /** La réponse affichée est oubliée, dans `:moteurs` aussi ; les textes restent. */
    private fun aidForget() {
        if (aidBusy) engines.rewriteStop()
        if (aidTurns.isNotEmpty() || aidLost) engines.askEnd()
        aidBusy = false; aidSeq = -1; aidLost = false; aidJob = null; aidResult = null
        aidTurns.clear(); aidAttached = null
    }

    /** Fin de l'aide : plus rien n'est gardé. */
    private fun aidEnd() {
        aidForget()
        aidTexts.clear(); aidPlaces.clear(); aidCopyAge = Long.MAX_VALUE
        aidSource = Aid.Source.NONE; aidScreen = AidScreen.HOME
    }

    /** Remplace le texte d'origine par la réponse. */
    private fun replaceWithAnswer(out: String) {
        val src = aidPlaces[aidSource] ?: return
        val ic = currentInputConnection ?: return
        // L'app a pu changer son texte entre-temps : on n'écrase que le texte lu à l'ouverture.
        val et = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = 100_000 }, 0)
        if (et?.text != null && !et.text.toString().regionMatches(src.start - et.startOffset, src.text, 0, src.text.length)) { insertAnswer(out); return }
        pendingEdits++
        ic.beginBatchEdit()
        ic.finishComposingText()
        ic.setSelection(src.start, src.end)
        ic.commitText(out, 1)
        ic.endBatchEdit()
        rwUndo = RwUndo(src.start, out, src.text)
        panelBack()
    }

    /** Écrit la réponse au curseur de l'app (après la sélection, sans la remplacer). */
    private fun insertAnswer(text: String) {
        val ic = currentInputConnection ?: return
        val et = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
        val at = if (et != null) et.startOffset + maxOf(et.selectionStart, et.selectionEnd) else maxOf(selStart, selEnd)
        if (at < 0) return
        val before = if (et?.text != null) et.text.toString().take((at - et.startOffset).coerceAtLeast(0)).takeLast(1) else ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        pendingEdits++
        ic.beginBatchEdit()
        ic.finishComposingText()
        ic.setSelection(at, at)
        val out = (if (before.isNotEmpty() && !before.last().isWhitespace()) (if ('\n' in text) "\n\n" else " ") else "") + text
        ic.commitText(out, 1)
        ic.endBatchEdit()
        rwUndo = RwUndo(at, out, "")
        panelBack()
    }

    /** Remet le texte d'origine, si la proposition est toujours là telle quelle. */
    private fun undoRewrite() {
        val u = rwUndo ?: return
        rwUndo = null
        val ic = currentInputConnection ?: return
        val end = u.start + u.written.length
        // Lu avant de modifier : dans un champ Compose, une sélection faite pendant un lot ne se lit qu'à la fin du lot.
        val et = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = 100_000 }, 0)
        val there = if (et?.text != null) et.text.toString().regionMatches(u.start - et.startOffset, u.written, 0, u.written.length)
            else { ic.setSelection(u.start, end); ic.getSelectedText(0)?.toString() == u.written }
        if (!there) { ic.setSelection(end, end); showSuggestions(); return }
        pendingEdits++
        ic.beginBatchEdit()
        ic.setSelection(u.start, end)
        ic.commitText(u.original, 1)
        ic.endBatchEdit()
        showSuggestions()
    }

    /** Le bandeau, pour écrire une demande avec les touches (suggestions et correction comme d'habitude). */
    private fun openAidBand(begin: String) {
        val v = view ?: return
        if (bandEditor != null) return
        aidKeep = true; closePanel(); aidKeep = false
        aidBand = true
        consigne = true
        aidCursor = selStart to selEnd
        bandEditor = BandEditor(v) { s, e, cs, ce -> onBandChanged(s, e, cs, ce) }
        fieldSuggests = prefs.suggestions; fieldCorrects = fieldSuggests && prefs.autoCorrect; fieldLearns = fieldSuggests && prefs.learn
        fieldCapsSentences = false
        selStart = 0; selEnd = 0; pendingEdits = 0
        resetComposing(); sentenceStart = false; prevWord = null
        if (begin.isNotEmpty()) bandEditor?.commitText(begin, 1)
        v.enterIcon = Icons.send
        switchTo(KeyType.LETTERS)
        renderBand(); updateAutoCaps(); showSuggestions()
    }

    /** Les consignes déjà données, proposées dans le bandeau quand il s'agit de réécrire. */
    private fun aidRecents(): List<String> =
        if (if (aidScreen == AidScreen.ANSWER) aidJob?.own == true else aidSource.own) prefs.rewriteRecent else emptyList()

    private fun renderAidBand(e: BandEditor) {
        val follow = aidScreen == AidScreen.ANSWER
        val title = when {
            !follow -> L("Votre demande", "Your request")
            aidJob != null -> L("Changer la réponse", "Change the answer")
            else -> L("Continuer", "Continue")
        }
        val hint = when {
            follow && aidJob != null -> L("Plus poli, ajoute merci, en anglais…", "More polite, add thanks, in French…")
            follow -> L("Votre question de suite…", "Your follow-up question…")
            aidSource.own -> L("Plus poli, ajoute merci, en anglais…", "More polite, add thanks, in French…")
            else -> L("Votre question…", "Your question…")
        }
        view?.band = KeyboardView.Band(title, hint, e.content, e.cursor, e.composingStart, e.composingEnd, null, null, null, languages = false,
            chips = aidRecents().map { if (it.length > 30) it.take(29).trim() + "…" else it }.takeIf { it.isNotEmpty() }, chipsLabel = L("Déjà demandé :", "Asked before:"),
            pill = aidSource.about.takeIf { !follow && aidSource != Aid.Source.NONE }, tall = true)
    }

    /** ✕ de la pastille : la demande se passe du texte. */
    override fun bandPill() { if (aidBand) { aidSource = Aid.Source.NONE; renderBand() } }

    /** Une consigne déjà donnée : elle repart aussitôt. */
    override fun bandChip(index: Int) { if (aidBand) aidRecents().getOrNull(index)?.let { closeConsigne(it) } }

    /** La flèche, à gauche du titre : retour au choix. */
    override fun stripBack() {
        if (panel != Panel.AID) return
        aidForget()
        aidScreen = AidScreen.HOME
        renderAid()
    }

    private val aidHost = object : AidHost {
        override fun aidAction(a: Aid.Action) {
            val text = aidTexts[aidSource] ?: return
            val (from, to) = aidLanguages(text)
            val title = a.label(langName(to))
            when {
                a == Aid.Action.TRANSLATE -> aidRewrite(AidJob(text, title, "", aidSource.own, from, to))
                aidSource.own -> aidRewrite(AidJob(text, title, Aid.rewriting(a), own = true))
                else -> aidAsk(title, null, Aid.question(a), text, aidSource.prompt)
            }
        }
        override fun aidStart(s: Aid.Start) = openAidBand(s.begin)
        override fun aidChange() { aidScreen = AidScreen.CHOICES; renderAid() }
        override fun aidTake(s: Aid.Source) { aidSource = s; aidScreen = AidScreen.HOME; renderAid() }
        override fun aidWrite(dictate: Boolean) {
            if (aidBusy) return
            openAidBand("")
            if (dictate) openDictation()
        }
        override fun aidRetouch(r: Aid.Retouch) {
            val job = aidJob
            val last = aidResult ?: return
            when {
                job != null && r == Aid.Retouch.AGAIN -> aidRewrite(job, aidVariant + 1)
                job != null -> aidRewrite(AidJob(last, r.label, r.rewriting, job.own))
                // L'échange ne tient plus dans le contexte : la réponse est retouchée seule.
                aidLost || aidLength() + r.followUp.length > aidBudget() ->
                    aidRewrite(AidJob(last, r.label, if (r == Aid.Retouch.AGAIN) "Réécris ce texte autrement." else r.rewriting, own = false))
                else -> aidSend(r.label, r.followUp)
            }
        }
        override fun aidApply() {
            val out = aidResult?.takeIf { it.isNotBlank() } ?: return
            if (aidJob?.own == true) replaceWithAnswer(out) else insertAnswer(out)
        }
        override fun aidCopy() {
            val out = aidResult ?: return
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                .setPrimaryClip(android.content.ClipData.newPlainText("Touche", out))
        }
    }

    // --- Klipy ----------------------------------------------------------------------------------
    //
    // L'onglet Klipy du panneau GIF. Tout passe par l'app Touche GIF (le clavier n'a pas le
    // réseau) ; la recherche s'écrit dans le bandeau. Résultats dans l'ordre de Klipy.

    private var klipyLast = false
    private var klipyQuery = ""
    private var klipyItems: List<com.didyme.touche.gif.KlipyClient.Item> = emptyList()
    private var klipyNextPage = 1
    private var klipyHasNext = false
    private var klipySeq = 0
    private var klipyPanelRef: KlipyPanel? = null
    /** Le bandeau sert à écrire une recherche Klipy. */
    private var klipyBand = false

    private fun klipyPanel(): View {
        val theme = KeyboardTheme.resolve(this, prefs.theme)
        val p = KlipyPanel(this, theme, this, klipyHost, klipyQuery)
        klipyPanelRef = p
        val k = com.didyme.touche.gif.KlipyClient
        if (packageManager.resolveContentProvider(k.AUTHORITY, 0) == null) { p.showNeed(missing = true); return p }
        if (klipyItems.isNotEmpty()) p.setPage(klipyItems, false, klipyHasNext)
        else klipyLoad(1)
        return p
    }

    private fun klipyLoad(page: Int) {
        val seq = ++klipySeq
        val q = klipyQuery
        com.didyme.touche.gif.KlipyClient.page(this, q, page) { r ->
            main.post {
                val p = klipyPanelRef ?: return@post
                if (seq != klipySeq) return@post
                when (r.error) {
                    null -> {
                        klipyItems = if (page == 1) r.items else klipyItems + r.items
                        klipyNextPage = page + 1; klipyHasNext = r.hasNext
                        p.setPage(r.items, append = page > 1, more = r.hasNext)
                    }
                    "nokey" -> p.showNeed(missing = false)
                    "missing" -> p.showNeed(missing = true)
                    else -> p.showError(r.message ?: L("Klipy ne répond pas", "Klipy is not responding"))
                }
            }
        }
    }

    private val klipyHost = object : KlipyHost {
        override fun klipySearch() {
            val v = view ?: return
            if (bandEditor != null) return
            closePanel()
            klipyBand = true
            consigne = true
            bandEditor = BandEditor(v) { s, e, cs, ce -> onBandChanged(s, e, cs, ce) }
            fieldSuggests = prefs.suggestions; fieldCorrects = false; fieldLearns = false
            fieldCapsSentences = false
            selStart = 0; selEnd = 0; pendingEdits = 0
            resetComposing(); sentenceStart = false; prevWord = null
            if (klipyQuery.isNotEmpty()) bandEditor?.commitText(klipyQuery, 1)
            renderBand(); updateAutoCaps(); showSuggestions()
        }

        override fun klipyMore() { if (klipyHasNext) klipyLoad(klipyNextPage) }

        override fun klipyThumb(item: com.didyme.touche.gif.KlipyClient.Item) =
            com.didyme.touche.gif.KlipyClient.thumbnail(this@ToucheService, item, (120 * resources.displayMetrics.density).toInt()) {
                main.post { klipyPanelRef?.refresh() }
            }

        override fun klipySend(item: com.didyme.touche.gif.KlipyClient.Item) {
            val ei = currentInputEditorInfo ?: return
            val types = ei.contentMimeTypes ?: emptyArray()
            fun accepts(mime: String) = types.any { android.content.ClipDescription.compareMimeTypes(mime, it) }
            val gif = accepts("image/gif")
            if (!gif && !(accepts("image/webp") && item.webp.isNotEmpty())) { flash(L("Pas de GIF dans ce champ", "No GIFs in this field")); return }
            panelBack()
            flash(L("Envoi du GIF…", "Sending the GIF…"))
            val field = ei.fieldId to ei.packageName
            com.didyme.touche.gif.KlipyClient.fetch(this@ToucheService, item, gif) { file ->
                main.post {
                    val now = currentInputEditorInfo
                    // Le champ a changé entre-temps : on n'envoie rien ailleurs.
                    if (now == null || (now.fieldId to now.packageName) != field) { file?.delete(); return@post }
                    if (file == null) { flash(L("Klipy ne répond pas", "Klipy is not responding")); return@post }
                    val ic = currentInputConnection ?: return@post
                    val mime = if (file.name.endsWith(".gif")) "image/gif" else "image/webp"
                    val uri = android.net.Uri.parse("content://$packageName.gifs/${file.name}")
                    val info = android.view.inputmethod.InputContentInfo(uri, android.content.ClipDescription(item.title.ifEmpty { "GIF" }, arrayOf(mime)))
                    if (typed.isNotEmpty()) { ic.finishComposingText(); resetComposing() }
                    val ok = ic.commitContent(info, android.view.inputmethod.InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
                    if (ok) { com.didyme.touche.gif.KlipyClient.sent(this@ToucheService); showSuggestions() } else flash(L("GIF refusé par l'app", "GIF refused by the app"))
                }
            }
        }

        override fun klipyOpenApp() {
            val i = packageManager.getLaunchIntentForPackage(com.didyme.touche.gif.KlipyClient.PACKAGE)
            if (i == null) { flash(L("Touche GIF n'est pas installée", "Touche GIF is not installed")); return }
            closePanel()
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    // --- Scanner ---------------------------------------------------------------------------------
    //
    // Une activité de Touche (photo ou galerie, PaddleOCR) ; le texte choisi revient par [Scanned]
    // et s'écrit au curseur à la réouverture du clavier, traduit si on l'a demandé.

    private var scanSeq = -1

    private fun openScanner() {
        if (typed.isNotEmpty()) { currentInputConnection?.finishComposingText(); resetComposing() }
        startActivity(Intent(this, com.didyme.touche.scan.ScanActivity::class.java)
            .putExtra(com.didyme.touche.scan.ScanActivity.EXTRA_APP, currentInputEditorInfo?.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun writeScanned(p: com.didyme.touche.scan.Scanned.Pending) {
        if (!p.translate) { insertScanned(p.text); return }
        // Du français part dans la langue retenue pour l'app ; une autre langue revient en français.
        val foreign = (prefs.translateTo[currentInputEditorInfo?.packageName ?: ""] ?: "en").removePrefix("<")
        val (src, tgt) = if (looksFrench(p.text)) "fr" to foreign else foreign to "fr"
        scanGemma = -1; scanning = p; scanLangs = src to tgt
        if (byGemma(src, tgt) && p.text.length <= com.didyme.touche.moteurs.Rewriter.MAX_CHARS) {
            scanGemma = ++trSeq
            flash(L("Gemma traduit le texte…", "Gemma is translating the text…"))
            engines.translate(scanGemma, p.text, langNameFr(src).lowercase(), langNameFr(tgt).lowercase(), prefs.rewriteGpu)
        } else scanFallback()
    }

    /** Le texte scanné qui attend sa traduction, ses langues, et la demande faite à Gemma (-1 : aucune). */
    private var scanning: com.didyme.touche.scan.Scanned.Pending? = null
    private var scanLangs = "" to ""
    private var scanGemma = -1

    /** Sans Gemma, ou s'il a échoué : Bergamot traduit le texte scanné. */
    private fun scanFallback() {
        val p = scanning ?: return
        val (src, tgt) = scanLangs
        scanning = null; scanGemma = -1
        val missing = translationMissing(src, tgt)
        if (missing.isNotEmpty()) {
            // Le modèle manque : Réserve le propose, puis on revient écrire la traduction.
            if (requestModels(missing, "Pour traduire le texte scanné")) com.didyme.touche.scan.Scanned.put(p.text, true, p.app)
            else insertScanned(p.text)
            return
        }
        scanSeq = ++bandSeq + 200_000
        engines.translate(scanSeq, p.text, src, tgt)
    }

    /** La traduction de Gemma prend quelques secondes : si on a quitté l'app entre-temps, elle attend qu'on y revienne. */
    private fun putScanned(p: com.didyme.touche.scan.Scanned.Pending, text: String) {
        if (currentInputConnection != null && (p.app == null || p.app == currentInputEditorInfo?.packageName)) insertScanned(text)
        else com.didyme.touche.scan.Scanned.put(text, false, p.app)
    }

    /** Écrit [text] au curseur (à la place de la sélection) ; « Annuler » le retire ensuite. */
    private fun insertScanned(text: String) {
        val ic = currentInputConnection ?: return
        pendingEdits++
        ic.beginBatchEdit()
        ic.finishComposingText()
        val original = ic.getSelectedText(0)?.toString() ?: ""
        val before = if (original.isEmpty()) ic.getTextBeforeCursor(1, 0)?.toString() ?: "" else ""
        val out = (if (before.isNotEmpty() && !before.last().isWhitespace()) " " else "") + text
        val start = minOf(selStart, selEnd).coerceAtLeast(0)
        ic.commitText(out, 1)
        ic.endBatchEdit()
        rwUndo = RwUndo(start, out, original)
        resetComposing()
        afterFrame { readContext(); updateAutoCaps(); showSuggestions() }
    }

    /** Ferme le bandeau de demande ou de recherche, et revient au panneau ; [text] : ce qui est demandé (null : ✕). */
    private fun closeConsigne(text: String?) {
        val e = bandEditor ?: return
        // Ce que la dictée relit encore ne doit pas s'écrire dans l'app.
        if (panel == Panel.DICTATION) closePanel()
        dictDrop = true; dictPartial = ""
        bandEditor = null
        consigne = false
        e.clear()
        view?.band = null
        resetComposing()
        currentInputEditorInfo?.let { readField(it) }
        if (aidBand) {
            aidBand = false
            selStart = aidCursor.first; selEnd = aidCursor.second
            currentInputEditorInfo?.let { view?.enterIcon = enterIconFor(it) }
            openPanel(Panel.AID)
            if (text != null && !rewriteMissing()) aidRequest(text)
            return
        }
        klipyBand = false
        if (text != null && text != klipyQuery) { klipyQuery = text; klipyItems = emptyList() }
        openPanel(Panel.KLIPY)
    }

    // --- Dictée ----------------------------------------------------------------------------------
    //
    // Le micro est lu ici (le clavier est visible : Android l'autorise), seulement pendant la
    // dictée ; l'audio part par paquets de 0,1 s vers `:moteurs`. Le texte en direct s'écrit comme
    // un mot en cours (souligné), la phrase relue à chaque pause le remplace.

    private var dictPanel: DictationPanel? = null
    /** Le micro vient d'être demandé : au retour dans le champ, la dictée reprend. */
    private var resumeDictation = false
    /** La demande dictée à l'aide est partie : ce que la dictée relit encore est perdu. */
    private var dictDrop = false
    private var recorder: Thread? = null
    @Volatile private var recording = false
    private var dictLive = false
    private var dictStart = 0L
    /** Le texte en direct déjà affiché (à remplacer). */
    private var dictPartial = ""
    /** Les derniers caractères du champ avant le texte provisoire. */
    private var dictBefore = ""
    /** La dernière phrase dictée finit par un point, qu'une virgule dite ensuite peut remplacer. */
    private var dictDot = false

    override fun openDictation() {
        closeTools()
        if (!fieldMic && bandEditor == null) return
        openPanel(Panel.DICTATION)
    }

    private fun dictationPanel(): View {
        dictDot = false
        val theme = KeyboardTheme.resolve(this, prefs.theme)
        val p = DictationPanel(this, theme, this, dictationHost)
        p.showDiagnostic(prefs.dictationDiag)
        dictPanel = p
        val lang = prefs.dictationLang
        p.setLanguage(lang, langName(lang), "kroko-$lang" in catalog())
        main.post { startDictation() }
        return p
    }

    private fun startDictation() {
        val p = dictPanel ?: return
        val lang = prefs.dictationLang
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            p.showNeed(L("Touche a besoin du micro", "Touche needs the microphone"), L("Seulement pendant la dictée. Le son ne quitte jamais le téléphone", "Only during dictation. The sound never leaves the phone") + if (BuildConfig.AUTONOMOUS) "." else L(" : Touche n'a pas la permission Réseau.", ": Touche has no Network permission."), null, L("Autoriser le micro", "Allow the microphone")) {
                if (aidBand) resumeAid = true else resumeDictation = true
                startActivity(Intent(this, com.didyme.touche.ui.MicActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }
        val missing = dictationMissing(lang)
        if (missing.isNotEmpty()) { showDictationMissing(missing); return }
        if (typed.isNotEmpty()) { target()?.finishComposingText(); resetComposing() }
        dictPartial = ""
        // Le micro s'ouvre tout de suite : le son part vers `:moteurs`, qui le garde jusqu'à ce que
        // les modèles soient prêts. On peut parler sans attendre le chargement.
        dictStart = SystemClock.elapsedRealtime()
        prefs.lastDictation = System.currentTimeMillis()
        dictDrop = false
        engines.startDictation(lang)
        p.showMic(true, L("J'écoute · préparation…", "Listening · preparing…"))
        record()
    }

    private fun showDictationMissing(missing: List<String>) {
        val lang = prefs.dictationLang
        val p = dictPanel ?: return
        val reserve = viaReserve()
        val alive = { dictPanel === p && panel == Panel.DICTATION }
        val show = { showDictationMissing(missing) }
        val ready = { startDictation() }
        p.showNeed(
            L("La dictée en ${langName(lang).lowercase()} ", "${langName(lang)} dictation ") + if (reserve) L("s'installe dans Réserve", "installs in Réserve") else L("se télécharge une fois", "downloads once"),
            (if ("kroko-$lang" in catalog()) L("Kroko écrit pendant que vous parlez, Parakeet relit chaque phrase.", "Kroko writes while you speak, Parakeet rereads each sentence.")
                else L("Parakeet écrit chaque phrase à la pause.", "Parakeet writes each sentence at the pause.")) +
                if (reserve) L(" Déjà là si Verbatim s'en sert.", " Already there if Verbatim uses it.") else L(" Depuis Hugging Face, vérifiés, puis gardés sur le téléphone.", " From Hugging Face, checked, then kept on the phone."),
            missing.joinToString(" · ") { "${catalog()[it]?.let { m -> if (m.id.startsWith("kroko")) "Kroko" else "Parakeet v3" }} ${mo(sizeOf(listOf(it)))}" },
            needLabel(missing, alive, show, ready),
        ) { if (onNeed(missing, "Pour dicter en ${langNameFr(lang).lowercase()}", alive, show, ready)) { if (aidBand) resumeAid = true else resumeDictation = true } }
    }

    private fun stopDictation() {
        if (recording) { recording = false; engines.stopDictation() }
        recorder = null
        dictPanel = null
    }

    @SuppressLint("MissingPermission")
    private fun record() {
        if (recording) return
        recording = true
        recorder = Thread({
            val rate = com.didyme.touche.moteurs.SAMPLE_RATE
            val min = android.media.AudioRecord.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_FLOAT)
            val rec = try {
                android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                    android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_FLOAT, maxOf(min, rate / 2 * 4))
            } catch (e: Exception) { null }
            if (rec == null || rec.state != android.media.AudioRecord.STATE_INITIALIZED) {
                recording = false
                main.post { dictPanel?.showMic(false, L("Micro indisponible", "Microphone unavailable")) }
                return@Thread
            }
            rec.startRecording()
            val buf = FloatArray(rate / 10)
            // Essai sur émulateur (sans micro) : en debug seulement, un fichier dictee.wav (16 kHz
            // mono, 16 bits) remplace le micro, lu en temps réel.
            val wav = if (BuildConfig.DEBUG) java.io.File(getExternalFilesDir(null), "dictee.wav").takeIf { it.exists() }?.readBytes() else null
            var wavPos = 44
            while (recording) {
                val n = if (wav != null) {
                    if (wavPos + 2 > wav.size) { Thread.sleep(100); buf.fill(0f); buf.size } else {
                        var k = 0
                        while (k < buf.size && wavPos + 1 < wav.size) {
                            buf[k++] = ((wav[wavPos].toInt() and 0xFF) or (wav[wavPos + 1].toInt() shl 8)).toShort() / 32768f
                            wavPos += 2
                        }
                        Thread.sleep(100); k
                    }
                } else rec.read(buf, 0, buf.size, android.media.AudioRecord.READ_BLOCKING)
                if (n <= 0) continue
                val chunk = buf.copyOf(n)
                var peak = 0f
                for (x in chunk) peak = maxOf(peak, kotlin.math.abs(x))
                main.post { dictPanel?.peak(peak) }
                engines.audio(chunk)
            }
            rec.stop(); rec.release()
        }, "touche-micro").apply { start() }
    }

    /** Écrit le texte en direct à la place du précédent (comme un mot en cours). */
    private fun dictationText(text: String, final: Boolean) {
        val ic = target() ?: return
        // Le provisoire est déjà dans le champ : ce qui le précède a été lu avant de l'écrire.
        if (dictPartial.isEmpty()) dictBefore = ic.getTextBeforeCursor(4, 0)?.toString() ?: ""
        val (erase, shown) = com.didyme.touche.moteurs.Spoken.join(dictBefore, text, dictDot, prefs.dictationLang, live = !final)
        pendingEdits++
        if (final) {
            ic.beginBatchEdit()
            if (erase > 0) { ic.setComposingText("", 1); ic.deleteSurroundingText(erase, 0) }
            ic.setComposingText(shown, 1)
            ic.finishComposingText()
            ic.endBatchEdit()
            dictPartial = ""
            if (shown.isNotEmpty()) dictDot = shown.endsWith(".")
        } else {
            ic.setComposingText(shown, 1)
            dictPartial = shown
        }
    }

    private val dictationHost = object : DictationHost {
        override fun dictationMic() {
            if (recording) {
                recording = false
                engines.stopDictation()
                dictPanel?.showMic(false, L("Touchez pour reprendre", "Tap to resume"))
            } else startDictation()
        }
        override fun dictationLanguages() {
            if (recording) { recording = false; engines.stopDictation() }
            langMode = LangMode.DICTATION
            openPanel(Panel.LANGS)
        }
        override fun dictationDeleteWord() {
            val ic = target() ?: return
            val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: return
            val trimmed = before.trimEnd()
            val start = trimmed.lastIndexOfAny(charArrayOf(' ', '\n')) + 1
            val n = before.length - start
            if (n > 0) { pendingEdits++; ic.deleteSurroundingText(n, 0) }
        }
        override fun dictationEnter() = enter()
        override fun dictationBack() = panelBack()
    }

    private val engineListener = object : com.didyme.touche.moteurs.Engines.Listener {
        override fun onTranslated(seq: Int, text: String) {
            if (seq == cardSeq) { cardText = text.takeIf { it.isNotBlank() }; renderBand(); refineCard(); return }
            if (seq == trFallback) { trFallback = -1; onGemmaTranslation(text, true); return }
            if (seq == scanSeq) { scanSeq = -1; if (text.isNotBlank()) insertScanned(text); return }
            onBandTranslation(seq, text)
        }
        override fun onMissing(ids: List<String>) {
            if (panel == Panel.AID) { aidForget(); aidScreen = AidScreen.HOME; showAidMissing(ids); return }
            if (scanning != null) { scanFallback(); return }
            if (trRunning) { trRunning = false; validateWhenTranslated = false; trNote = if (viaReserve()) L("Gemma manque : installez-le dans Réserve", "Gemma is missing: install it in Réserve") else L("Gemma manque : ✦ Aide IA le télécharge", "Gemma is missing: ✦ AI help downloads it"); renderBand(); return }
            if (dictPanel != null) { recording = false; showDictationMissing(ids) }
            else { bandMissing = ids; renderBand() }
        }
        override fun onError(seq: Int, error: String) {
            if (dictPanel != null) { recording = false; dictPanel?.showMic(false, error.take(80)) }
            // Moteurs arrêtés pendant que Gemma écrivait : la réponse ne viendra plus.
            if (seq == 0) {
                rwReady = false
                cardGemma = -1
                scanFallback()
                if (trFallback >= 0) fallbackFailed()
                if (trRunning || (panel == Panel.AID && aidBusy)) onRewriteError(0, error)
                else if (aidTurns.isNotEmpty()) aidLost = true
            }
            if (seq == trFallback && seq > 0) fallbackFailed()
            android.util.Log.w("Touche", "moteurs : $error")
        }
        override fun onReady(live: Boolean) {
            val p = dictPanel ?: return
            dictLive = live
            p.setLanguage(prefs.dictationLang, langName(prefs.dictationLang), live)
            val ms = SystemClock.elapsedRealtime() - dictStart
            // Une préparation longue est affichée : c'est l'information utile pour l'améliorer.
            p.showMic(true, if (ms < 1000) L("J'écoute · touchez pour arrêter", "Listening · tap to stop") else L("J'écoute · préparée en ", "Listening · ready in ") + String.format(com.didyme.touche.Lang.locale, "%.1f", ms / 1000f) + L(" s · touchez pour arrêter", " s · tap to stop"))
            android.util.Log.i("Touche", "dictée : micro → prête en $ms ms")
            record()
        }
        override fun onPartial(text: String) { if (dictDrop) return; if (dictPanel != null || dictPartial.isNotEmpty()) dictationText(text, false) }
        override fun onFinal(text: String) { if (!dictDrop) dictationText(text, true) }
        override fun onDiag(key: String, text: String) { if (prefs.dictationDiag) dictPanel?.diag(key, text) }
        override fun onDone() { if (dictPartial.isNotEmpty()) dictationText("", true) }
        override fun onRewriteReady() {
            rwReady = true
            if (aidBusy) aidPanel?.showWaiting(aidWaiting())
        }
        override fun onRewrite(seq: Int, text: String, done: Boolean, ms: Long) {
            if (seq == cardGemma) { if (done) { cardGemma = -1; if (text.isNotBlank() && bandEditor != null) { cardText = text; renderBand() } }; return }
            if (seq == scanGemma) { if (done) { if (text.isBlank()) scanFallback() else { val p = scanning; scanGemma = -1; scanning = null; if (p != null) putScanned(p, text) } }; return }
            if (seq == trSeq && trRunning) { onGemmaTranslation(text, done); return }
            if (seq == aidSeq) onAidText(text, done)
        }
        override fun onRewriteError(seq: Int, error: String) {
            // Bergamot garde la carte du texte copié ; il traduit le texte scanné.
            if (seq == cardGemma) { cardGemma = -1; return }
            if (seq == scanGemma) { android.util.Log.w("Touche", "texte scanné : Gemma a échoué ($error)"); scanFallback(); return }
            if (trRunning && trFallback < 0 && (seq == trSeq || seq == 0)) {
                android.util.Log.w("Touche", "traduction : Gemma a échoué ($error)")
                bergamotTakesOver(trFor, L("Gemma a échoué", "Gemma failed")); return
            }
            // seq 0 : l'erreur ne répond à aucune demande précise (préparation, moteurs arrêtés).
            if (if (seq == 0) panel == Panel.AID else seq == aidSeq) onAidError(error)
        }
    }

    // --- Outils et panneaux -------------------------------------------------------------------

    override fun toggleTools() {
        if (panel != Panel.NONE) { panelBack(); return }
        toolsOpen = !toolsOpen
        view?.toolsOpen = toolsOpen
        view?.tools = if (toolsOpen) TOOLS.map { Triple(it.icon, it.label, it.fresh) } else null
        showSuggestions()
    }

    private fun closeTools() {
        if (!toolsOpen) return
        toolsOpen = false
        view?.toolsOpen = false
        view?.tools = null
    }

    private enum class Tool(val icon: android.graphics.Path, private val fr: String, private val en: String, val fresh: Boolean) {
        AID(Icons.spark, "Aide IA", "AI help", false),
        CLIPS(Icons.clipboard, "Copies", "Copies", false), GIFS(Icons.gif, "GIF", "GIF", false),
        TRANSLATE(Icons.translate, "Traduire", "Translate", false), DICTATE(Icons.mic, "Dictée", "Dictation", false),
        SCAN(Icons.scan, "Scanner", "Scanner", false), SETTINGS(Icons.settings, "Réglages", "Settings", false);

        val label: String get() = L(fr, en)
    }
    /** Pas d'Aide IA dans un mot de passe ni un champ de chiffres. */
    private val TOOLS get() = Tool.entries.filter { fieldMic || bandEditor != null || it != Tool.AID }

    override fun pickTool(index: Int) {
        val t = TOOLS.getOrNull(index) ?: return
        closeTools()
        when (t) {
            Tool.AID -> openAid()
            Tool.CLIPS -> openPanel(Panel.CLIPS)
            Tool.GIFS -> openPanel(if (klipyLast) Panel.KLIPY else Panel.GIFS)
            Tool.TRANSLATE -> openBand()
            Tool.DICTATE -> openDictation()
            Tool.SCAN -> openScanner()
            Tool.SETTINGS -> openSettings()
        }
    }

    override fun openEmoji() = openPanel(Panel.EMOJI)
    override fun openEmojiPanel() = openPanel(Panel.EMOJI)
    override fun openGifs() { klipyLast = false; openPanel(Panel.GIFS) }
    override fun openKlipy() { klipyLast = true; openPanel(Panel.KLIPY) }
    override fun openStickers() = openPanel(Panel.STICKERS)

    private fun openPanel(p: Panel) {
        val box = panelBox ?: return
        val v = view ?: return
        val ic = target()
        if (typed.isNotEmpty() && ic != null) { ic.finishComposingText(); resetComposing() }
        exitSearchMode()
        box.removeAllViews()
        val theme = KeyboardTheme.resolve(this, prefs.theme)
        val content: View = when (p) {
            Panel.EMOJI -> EmojiPanel(this, theme, this, Media.emojis(this), { prefs.emojiRecents }, ::toned)
            Panel.CLIPS -> ClipPanel(this, theme, this, Media.clips.list(System.currentTimeMillis()))
            Panel.KLIPY -> klipyPanel()
            Panel.GIFS -> {
                val gifs = Media.gifs(this)
                GifPanel(this, theme, this, gifs.all(), gifs.keywords()) { k -> if (k == null) gifs.all() else gifs.matching(k) }
            }
            Panel.STICKERS -> {
                val st = Media.stickers(this)
                GifPanel(this, theme, this, st.all(), st.keywords(), stickers = true) { k -> if (k == null) st.all() else st.matching(k) }
            }
            Panel.LANGS -> langPanel()
            Panel.DICTATION -> dictationPanel()
            Panel.AID -> aidPanelView()
            Panel.NONE -> { closePanel(); return }
        }
        box.addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        panel = p
        // Les GIF montent plus haut que les touches : sinon il n'en reste qu'une rangée visible.
        v.panelExtra = if (p == Panel.GIFS || p == Panel.KLIPY || p == Panel.STICKERS) gifExtra() else if (p == Panel.AID) aidExtra() else 0
        if (p != Panel.AID) v.stripTitle = null
        v.panelOpen = true
        v.setSuggestions(arrayOfNulls(3), -1)
        slotText.fill(null)
    }

    private fun closePanel() {
        if (panel == Panel.DICTATION) stopDictation()
        if (panel == Panel.AID) { aidPanel = null; view?.stripTitle = null; if (!aidKeep) aidEnd() }
        if (panel == Panel.KLIPY) { klipyPanelRef = null; com.didyme.touche.gif.KlipyClient.clearThumbnails() }
        panelBox?.removeAllViews()
        panel = Panel.NONE
        view?.panelExtra = 0
        view?.panelOpen = false
    }

    /** Hauteur ajoutée à l'Aide IA, pour montrer le texte, les six actions et le champ : 60 % de l'écran au plus. */
    private fun aidExtra(): Int {
        val d = resources.displayMetrics
        return (160 * d.density).toInt().coerceAtMost((screenHeight() * 0.6f).toInt() - (view?.baseHeight ?: 0)).coerceAtLeast(0)
    }

    private fun screenHeight() = if (Build.VERSION.SDK_INT >= 30) (getSystemService(WINDOW_SERVICE) as android.view.WindowManager).currentWindowMetrics.bounds.height()
        else resources.displayMetrics.heightPixels

    /** Hauteur ajoutée aux panneaux de GIF : 130 dp, sans que le clavier passe 55 % de l'écran. */
    private fun gifExtra(): Int {
        val v = view ?: return 0
        val d = resources.displayMetrics
        val visible = v.measuredHeight - v.headroom - v.panelExtra
        return (130 * d.density).toInt().coerceAtMost((screenHeight() * 0.55f).toInt() - visible).coerceAtLeast(0)
    }

    override fun panelBack() {
        closePanel()
        switchTo(KeyType.LETTERS)
        showSuggestions()
    }

    override fun panelDelete() {
        target()?.let { pendingEdits++; it.deleteSurroundingTextInCodePoints(1, 0) }
    }

    override fun commitEmoji(text: String) {
        val ic = target() ?: return
        if (typed.isNotEmpty()) { ic.finishComposingText(); resetComposing() }
        pendingEdits++
        ic.commitText(text, 1)
        // Une seule couleur de peau par emoji dans les récents : la dernière employée.
        val emojis = Media.emojis(this)
        val base = emojis.baseOf(text)
        prefs.emojiRecents = (listOf(text) + prefs.emojiRecents.filter { emojis.baseOf(it) != base }).take(32)
        prevWord = null
        if (Build.VERSION.SDK_INT >= 27) view?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
    }

    // --- Recherche d'emoji : les lettres du clavier écrivent dans la recherche -------------------

    override fun startEmojiSearch() {
        closePanel()
        switchTo(KeyType.LETTERS)
        emojiQuery = StringBuilder()
        shift.reset()
        updateSearch()
    }

    /** L'emoji dans la couleur de peau retenue pour lui. */
    private fun toned(base: String): String = tones()[base] ?: base

    /** Les couleurs de peau retenues, lues une fois (appelé pour chaque case de la grille). */
    private var emojiTones: Map<String, String>? = null
    private fun tones() = emojiTones ?: prefs.emojiTones.also { emojiTones = it }

    override fun setTone(base: String, variant: String) {
        val m = if (variant == base) tones() - base else tones() + (base to variant)
        emojiTones = m
        prefs.emojiTones = m
    }

    private fun updateSearch() {
        val q = emojiQuery ?: return
        emojiResults = Media.emojis(this).search(q.toString(), 12).map { toned(it.text) }
        view?.setSearch(q.toString(), emojiResults)
        view?.invalidate()
    }

    override fun pickSearchResult(index: Int) {
        val e = emojiResults.getOrNull(index) ?: return
        commitEmoji(e)
    }

    override fun exitSearch() {
        exitSearchMode()
        openPanel(Panel.EMOJI)
    }

    private fun exitSearchMode() {
        if (emojiQuery == null) return
        emojiQuery = null
        emojiResults = emptyList()
        view?.setSearch(null, emptyList())
    }

    // --- Presse-papiers -----------------------------------------------------------------------

    private fun onClipChanged() {
        if (!prefs.clipHistory) return
        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = try { cm.primaryClip } catch (_: Exception) { null } ?: return
        // Mots de passe copiés depuis un gestionnaire : jamais gardés (Android 13+).
        val extras = clip.description.extras
        if (Build.VERSION.SDK_INT >= 33 && extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE) == true) return
        val text = clip.getItemAt(0)?.coerceToText(this)?.toString() ?: return
        Media.clips.add(text, System.currentTimeMillis())
        Media.saveClips()
        if (typed.isEmpty()) showSuggestions()
    }

    override fun pasteClip(text: String) {
        val ic = target() ?: return
        if (typed.isNotEmpty()) { ic.finishComposingText(); resetComposing() }
        pendingEdits++
        ic.commitText(text, 1)
        clipOffered = System.currentTimeMillis()
        if (panel == Panel.CLIPS) panelBack() else showSuggestions()
    }

    override fun pinClip(text: String) {
        Media.clips.togglePin(text)
        Media.saveClips()
        openPanel(Panel.CLIPS)
    }

    override fun clearClips() {
        Media.clips.clear()
        Media.saveClips()
        openPanel(Panel.CLIPS)
    }

    // --- Mes GIF ------------------------------------------------------------------------------

    /**
     * Envoie un GIF personnel. Si l'app accepte les GIF, on lui envoie toujours un vrai GIF :
     * Signal, Molly… recompressent les autres images (WebP compris) en image fixe. Un WebP ou une
     * vidéo est donc converti (une fois, puis gardé) ; sinon on envoie l'original si l'app le prend.
     */
    override fun sendGif(g: com.didyme.touche.gif.MyGif) {
        val ei = currentInputEditorInfo ?: return
        val types = ei.contentMimeTypes ?: emptyArray()
        fun accepts(mime: String) = types.any { android.content.ClipDescription.compareMimeTypes(mime, it) }
        val gifs = Media.gifs(this)
        if (panel == Panel.GIFS) panelBack()
        when {
            gifs.needsGifVersion(g) && accepts("image/gif") -> {
                val ready = gifs.gifVersion(g)
                if (ready.exists()) { commitGif(g, "${g.id}${com.didyme.touche.gif.MyGifs.GIF_VERSION}", "image/gif"); return }
                flash(L("Préparation du GIF…", "Preparing the GIF…"))
                val field = ei.fieldId to ei.packageName
                Media.prepareGif(this, g) { file ->
                    main.post {
                        val now = currentInputEditorInfo
                        when {
                            // Le champ a changé entre-temps : on n'envoie rien ailleurs.
                            now == null || (now.fieldId to now.packageName) != field -> {}
                            file != null -> { commitGif(g, file.name, "image/gif"); showSuggestions() }
                            accepts(g.mime) -> { commitGif(g, g.fileName, g.mime); showSuggestions() }
                            else -> flash(L("Conversion impossible", "Conversion failed"))
                        }
                    }
                }
            }
            accepts(g.mime) -> commitGif(g, g.fileName, g.mime)
            else -> flash(L("Pas de GIF dans ce champ", "No GIFs in this field"))
        }
    }

    private fun commitGif(g: com.didyme.touche.gif.MyGif, name: String, mime: String) {
        val ic = currentInputConnection ?: return
        val uri = android.net.Uri.parse("content://$packageName.gifs/$name")
        val info = android.view.inputmethod.InputContentInfo(uri, android.content.ClipDescription(g.keywords.firstOrNull() ?: "GIF", arrayOf(mime)))
        if (typed.isNotEmpty()) { ic.finishComposingText(); resetComposing() }
        val ok = ic.commitContent(info, android.view.inputmethod.InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        if (ok) Media.gifs(this).used(g.id) else flash(L("GIF refusé par l'app", "GIF refused by the app"))
    }

    override fun manageGifs() {
        startActivity(Intent(this, com.didyme.touche.ui.GifsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun thumbnail(g: com.didyme.touche.gif.MyGif) =
        Media.thumbnail(this, g, 240, if (panel == Panel.STICKERS) Media.stickers(this) else Media.gifs(this)) {
            main.post { (panelBox?.getChildAt(0) as? GifPanel)?.invalidateViews() }
        }

    // --- Mes stickers ---------------------------------------------------------------------------

    /**
     * Envoie un sticker : le WebP si l'app le prend, sinon une copie PNG (faite une fois, puis
     * gardée). Une app qui ne prend aucune image : un message, rien n'est envoyé.
     */
    override fun sendSticker(g: com.didyme.touche.gif.MyGif) {
        val ei = currentInputEditorInfo ?: return
        val types = ei.contentMimeTypes ?: emptyArray()
        fun accepts(mime: String) = types.any { android.content.ClipDescription.compareMimeTypes(mime, it) }
        val st = Media.stickers(this)
        if (panel == Panel.STICKERS) panelBack()
        // WhatsApp annonce son propre type : envoyé ainsi, c'est un vrai sticker, pas une photo.
        // (Comparaison exacte : « image/* » accepterait aussi ce type, que les autres apps ignorent.)
        if (types.any { it.equals(WA_STICKER, ignoreCase = true) }) {
            val wa = st.waVersion(g)
            val src = st.file(g)
            Thread {
                val ok = wa.exists() || runCatching { com.didyme.touche.gif.StickerMaker.whatsapp(src, wa) }.getOrDefault(false)
                main.post {
                    if (currentInputEditorInfo !== ei) return@post
                    if (ok) commitSticker(g, wa.name, WA_STICKER) else sendStickerPlain(g, ::accepts)
                }
            }.start()
            return
        }
        sendStickerPlain(g, ::accepts)
    }

    private fun sendStickerPlain(g: com.didyme.touche.gif.MyGif, accepts: (String) -> Boolean) {
        val st = Media.stickers(this)
        when {
            accepts(g.mime) -> commitSticker(g, g.fileName, g.mime)
            accepts("image/png") -> {
                val png = st.pngVersion(g)
                if (png.exists() || com.didyme.touche.gif.StickerMaker.png(st.file(g), png)) commitSticker(g, png.name, "image/png")
                else flash(L("Conversion impossible", "Conversion failed"))
            }
            else -> flash(L("Pas d'image dans ce champ", "No images in this field"))
        }
    }

    private fun commitSticker(g: com.didyme.touche.gif.MyGif, name: String, mime: String) {
        val ic = currentInputConnection ?: return
        val uri = android.net.Uri.parse("content://$packageName.gifs/sticker/$name")
        val info = android.view.inputmethod.InputContentInfo(uri, android.content.ClipDescription(g.keywords.firstOrNull() ?: "Sticker", arrayOf(mime)))
        if (typed.isNotEmpty()) { ic.finishComposingText(); resetComposing() }
        val ok = ic.commitContent(info, android.view.inputmethod.InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        if (ok) Media.stickers(this).used(g.id) else flash(L("Sticker refusé par l'app", "Sticker refused by the app"))
    }

    override fun manageStickers() {
        startActivity(Intent(this, com.didyme.touche.ui.GifsActivity::class.java)
            .putExtra(com.didyme.touche.ui.GifsActivity.EXTRA_STICKERS, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Un message bref au centre de la barre. */
    private fun flash(msg: String) {
        slotText.fill(null)
        view?.setSuggestions(arrayOf(null, msg, null), -1)
    }

    override fun forgetSuggestion(slot: Int) {
        val text = slotText.getOrNull(slot) ?: return
        if (!missOn) { if (!text.startsWith("\u0001")) forget(text); return }
        // Carnet allumé : signaler un raté, ou oublier la suggestion comme avant.
        val word = typed.toString().ifEmpty { lastCommit?.final ?: "" }
        val skip = if (typed.isNotEmpty()) typed.length else lastCommit?.let { it.final.length + 1 } ?: 0
        flagged = com.didyme.touche.predict.Miss(System.currentTimeMillis(), com.didyme.touche.predict.Miss.Kind.FLAGGED,
            word, "", "", wordsBefore(skip), barNow(), if (typed.isNotEmpty()) touchesOf(typed) else lastCommit?.touches ?: "")
        val forgettable = !text.startsWith("\u0001")
        slotText[0] = MISS_PREFIX
        slotText[1] = if (forgettable) FORGET_PREFIX + text else null
        slotText[2] = BACK_PREFIX
        view?.setSuggestions(arrayOf(L("⚑ Signaler un raté", "⚑ Report a miss"), if (forgettable) L("Oublier « $text »", "Forget “$text”") else null, L("Retour", "Back")), 0)
    }

    private fun forget(text: String) {
        Engine.user.forget(text)
        view?.setSuggestions(arrayOf(null, L("« $text » oublié", "“$text” forgotten"), null), -1)
        slotText.fill(null)
    }

    // --- Saisie gestuelle ---------------------------------------------------------------------
    //
    // Le décodeur tourne sur le fil des suggestions : un aperçu toutes les [GESTURE_LIVE_MS]
    // pendant le geste, puis le calcul final au lever. Le mot est écrit directement (pas en
    // composition) ; tant qu'on n'a rien fait d'autre, la barre propose les autres choix et ⌫
    // l'enlève en entier.

    /** Le dernier mot tracé, tant qu'on peut le changer ; [shown] : encore dans le champ. */
    private class Traced(
        val word: String, val alts: List<String>, val prev: String?, val sentenceStart: Boolean,
        /** Une espace a été ajoutée devant le mot : ⌫ l'enlève avec lui. */
        val space: Boolean,
        val shown: Boolean = true, val changed: Boolean = false,
        /** Le tracé, en texte (pour le banc, s'il est changé ensuite). */
        val trace: String = "",
        /** Sa forme, gardée pour le mot s'il reste (voir [settleTraced]). */
        val shape: FloatArray? = null,
    )
    /** Remplacé par un autre geste ou par autre chose : le mot tracé est réglé ([settleTraced]). */
    private var traced: Traced? = null
        set(v) {
            val old = field
            field = v
            if (old?.shape != null && v?.shape !== old.shape) settleTraced(old)
        }
    /** Un mot tracé puis effacé : le mot écrit juste après était peut-être celui qu'on traçait. */
    private var erasedTrace: Traced? = null
    private var erasedAt = 0L

    /**
     * On est passé à autre chose après un geste. Resté dans le champ, sa forme est apprise pour
     * le mot ; effacé, ses formes proches sont oubliées pour ce mot, et le tracé attend le mot
     * écrit ensuite ([committed]).
     */
    private fun settleTraced(t: Traced) {
        if (!fieldLearns) return
        val e = Engine.suggest ?: return
        val sh = t.shape ?: return
        if (t.shown) workerHandler.post { e.gestures.learnShape(t.word, sh) }
        else {
            erasedTrace = t
            erasedAt = SystemClock.uptimeMillis()
        }
    }
    /** Juste après un mot tracé : le mot suivant, tracé ou tapé, prend une espace devant. */
    private var afterGesture = false
    private var gestureSeq = 0
    private var gestureLiveAt = 0L
    private var gestureLiveBusy = false

    override val gesturesAllowed get() = fieldGestures && emojiQuery == null && Engine.suggest != null

    /** Le contexte du mot tracé : un mot en cours de frappe sera validé juste avant. */
    private fun gestureCtx() = if (typed.isNotEmpty()) Context(typed.toString(), false) else ctx()

    /** La casse demandée par ⇧ (ou par le début de phrase) au moment du geste. */
    private fun cased(w: String) = when {
        shift.state == Shift.State.LOCKED -> w.uppercase()
        shift.isUpper -> com.didyme.touche.predict.Suggest.capitalize(w)
        else -> w
    }

    /** Espace à mettre devant le mot tracé, lue au début du geste (le champ est lu pendant que le doigt glisse). */
    private var gestureSpace = false

    override fun gestureStart() {
        flushGesture()   // le mot du geste précédent d'abord
        val ic = target()
        gestureSpace = typed.isEmpty() && ic != null && spaceBeforeGesture(ic)
    }

    override fun gestureMove(path: com.didyme.touche.predict.GesturePath) {
        val now = SystemClock.uptimeMillis()
        if (gestureLiveBusy || now - gestureLiveAt < GESTURE_LIVE_MS || path.size < 4) return
        val engine = Engine.suggest ?: return
        engine.proximity = view?.proximity() ?: return
        gestureLiveBusy = true
        gestureLiveAt = now
        val copy = path.copy()
        val seq = gestureSeq
        val c = gestureCtx()
        workerHandler.post {
            val r = engine.gestures.decode(copy, c, 3, capitalize = false, preview = true)
            main.post(Bench.named("geste : aperçu") {
                gestureLiveBusy = false
                if (seq != gestureSeq) return@named
                val words = r.map { cased(it.text) }
                view?.gestureWord = if (prefs.gesturePreview) words.firstOrNull() else null
                view?.setSuggestions(arrayOf(words.getOrNull(1), words.getOrNull(0), words.getOrNull(2)), 1)
            })
        }
    }

    /** Le geste levé dont le mot n'est pas encore écrit : une frappe qui arrive avant l'attend. */
    private var gestureTask: FutureTask<List<String>>? = null
    private var gestureTrace = ""
    private var gestureShape: FloatArray? = null
    private var gestureT0 = 0L

    override fun gestureEnd(path: com.didyme.touche.predict.GesturePath) {
        val engine = Engine.suggest ?: return
        engine.proximity = view?.proximity() ?: return
        gestureT0 = System.nanoTime()
        // Le tracé en texte, gardé avec le mot : s'il est changé, le banc le montre pour le rejouer.
        engine.proximity?.let { p ->
            gestureTrace = path.encode(p.keyWidth / 4)
            gestureShape = engine.gestures.shape(path)
            if (Bench.gestureGeometry.isEmpty()) Bench.gestureGeometry = buildString {
                append("touche ${p.keyWidth.toInt()}×${p.rowHeight.toInt()} px ; centres")
                for (c in "aqwpm") { val j = p.index(c); if (j >= 0) append(" $c=${p.xs[j].toInt()},${p.ys[j].toInt()}") }
                if (!p.aposX.isNaN()) append(" '=${p.aposX.toInt()},${p.aposY.toInt()}")
            }
        }
        engine.gestures.stopPreview = true
        val seq = ++gestureSeq
        val c = gestureCtx()
        val task = FutureTask {
            val t = System.nanoTime()
            engine.gestures.decode(path, c, 4, capitalize = false).map { it.text }.also { Bench.gestureDecode.add(System.nanoTime() - t) }
        }
        gestureTask = task
        workerHandler.postAtFrontOfQueue {
            task.run()
            // En tête de file : le mot passe avant les images du tracé qui s'efface.
            main.postAtFrontOfQueue(Bench.named("geste : mot écrit") {
                if (seq == gestureSeq && gestureTask === task) { gestureTask = null; writeGesture(task.get(), gestureT0) }
            })
        }
    }

    /** Écrit tout de suite le mot d'un geste encore en calcul (avant une lettre, une espace…). */
    private fun flushGesture() {
        val task = gestureTask ?: return
        gestureTask = null
        gestureSeq++
        task.run()
        val words = try { task.get(200, TimeUnit.MILLISECONDS) } catch (_: Exception) { return }
        writeGesture(words, gestureT0)
    }

    override fun gestureCancel() {
        gestureSeq++
        gestureTask = null
        showSuggestions()
    }

    private fun writeGesture(all: List<String>, t0: Long) {
        // Après « c' » tapé, pas de « s'est » : le mot tracé ne porte pas sa propre élision.
        val glue = typed.isNotEmpty() && typed.toString().last() in "'’-"
        val words = if (glue) all.filter { w -> w.none { it == '\'' || it == '’' } }.ifEmpty { all } else all
        val first = words.firstOrNull() ?: run { showSuggestions(); return }
        val ic = target() ?: return
        closeTools()
        val word = cased(first)
        val alts = words.drop(1).map { cased(it) }.filter { it != word }
        var spaced = false
        pendingEdits++
        ic.beginBatchEdit()
        // « d' », « qu' », « est- » tapés à la main : le mot tracé s'y colle (« d'appoint »).
        val head = if (glue) typed.toString() else null
        if (head != null) {
            ic.commitText(head, 1)
            typed.clear()
            generation++
        } else if (typed.isNotEmpty()) {
            // Un mot commencé à la main avant le geste : il est validé, puis une espace.
            finishWord(correct = true, sep = " ")
            ic.commitText(" ", 1)
            spaced = false
        } else if (gestureSpace) {
            ic.commitText(" ", 1)
            spaced = true
        }
        val prev = prevWord
        val start = sentenceStart
        ic.commitText(word, 1)
        ic.endBatchEdit()
        traced = Traced(word, alts, prev, start, spaced, trace = gestureTrace, shape = gestureShape)
        afterGesture = true
        lastCorrection = null
        autoSpace = false
        spaceAfterWord = false
        afterColon = false
        committed(if (head != null) head + word else word, null)
        generation++
        shift.typed()
        shift.autoCaps(false)
        Bench.gesture.add(System.nanoTime() - t0)
        Bench.gestures++
        showSuggestions()
        view?.invalidate()
    }

    /** Faut-il une espace avant le mot tracé ? Pas en début de champ, ni après une espace, une apostrophe… */
    private fun spaceBeforeGesture(ic: android.view.inputmethod.InputConnection): Boolean {
        if (afterGesture) return true
        if (autoSpace || spaceAfterWord) return false
        val c = ic.getTextBeforeCursor(1, 0)?.lastOrNull() ?: return false
        return !c.isWhitespace() && c !in "'’-([{«\"/@#"
    }

    /** Un autre choix de la barre remplace le mot tracé (ou le réécrit, après ⌫). */
    private fun replaceTraced(w: String) {
        val t = traced ?: return
        if (t.shown && w == t.word) return
        val ic = target() ?: return
        pendingEdits++
        ic.beginBatchEdit()
        if (t.shown) ic.deleteSurroundingText(t.word.length, 0)
        ic.commitText(if (!t.shown && t.space) " $w" else w, 1)
        ic.endBatchEdit()
        if (!t.changed) { Bench.gesturesChanged++; Bench.gestureChanged(t.word, w, t.trace) }
        else if (!t.shown) Bench.gestureRechosen(t.word, w)
        traced = Traced(w, (listOf(t.word) + t.alts).filter { it != w }, t.prev, t.sentenceStart, t.space, shown = true, changed = true, trace = t.trace, shape = t.shape)
        if (t.shown) t.shape?.let { sh -> Engine.suggest?.let { e -> if (fieldLearns) workerHandler.post { e.gestures.forgetShape(t.word, sh) } } }
        afterGesture = true
        // Le bon mot est appris avec son contexte.
        prevWord = t.prev
        committed(w, null)
        shift.autoCaps(false)
        showSuggestions()
    }

    // --- Autres touches -----------------------------------------------------------------------

    override fun enter() {
        flushGesture()
        if (emojiQuery != null) { exitSearchMode(); showSuggestions(); return }
        if (bandEditor != null) { validateBand(); return }
        val ic = target() ?: return
        val ei = currentInputEditorInfo ?: return
        if (typed.isNotEmpty()) {
            pendingEdits++
            ic.beginBatchEdit(); finishWord(correct = true, sep = ""); ic.endBatchEdit()
        }
        lastCorrection = null
        autoSpace = false
        spaceAfterWord = false
        traced = null
        afterGesture = false
        val action = ei.imeOptions and EditorInfo.IME_MASK_ACTION
        val noAction = ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        when {
            !noAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED ->
                ic.performEditorAction(action)
            ei.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 -> {
                pendingEdits++
                ic.commitText("\n", 1)
                sentenceStart = true
                prevWord = null
                updateAutoCapsLocal()
                showSuggestions()
            }
            else -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    private fun enterIconFor(info: EditorInfo): Path {
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return Icons.enter
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> Icons.search
            EditorInfo.IME_ACTION_SEND -> Icons.send
            EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> Icons.next
            EditorInfo.IME_ACTION_PREVIOUS -> Icons.previous
            EditorInfo.IME_ACTION_DONE -> Icons.done
            else -> Icons.enter
        }
    }

    override fun shiftDown() {
        shift.down(SystemClock.uptimeMillis())
        view?.invalidate()
    }

    override fun shiftUp() {
        shift.up()
        view?.invalidate()
    }

    override fun switchTo(type: KeyType) {
        mode = type
        val spec = when (type) {
            KeyType.SYMBOLS -> symbols
            KeyType.SYMBOLS2 -> symbols2
            else -> letters
        }
        view?.setLayout(spec, type == KeyType.LETTERS)
        if (type == KeyType.LETTERS) updateAutoCapsLocal()
    }

    override fun moveCursor(steps: Int) {
        val ic = target() ?: return
        if (typed.isNotEmpty()) { ic.finishComposingText(); resetComposing() }
        val code = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(abs(steps)) { sendDownUpKeyEvents(code) }
    }

    override fun selectWordsBefore(count: Int) {
        val ic = target() ?: return
        if (wordBefore == null) {
            if (typed.isNotEmpty()) { ic.finishComposingText(); resetComposing() }
            if (selStart < 0) return
            wordAnchor = minOf(selStart, selEnd)
            wordBefore = ic.getTextBeforeCursor(1000, 0) ?: return
        }
        val chars = Words.charsForWords(wordBefore!!, count)
        ic.setSelection(wordAnchor - chars, wordAnchor)
    }

    override fun deleteSelectedWords(count: Int) {
        val ic = target() ?: return
        val before = wordBefore ?: return
        val chars = if (count > 0) Words.charsForWords(before, count) else 0
        pendingEdits++
        ic.beginBatchEdit()
        ic.setSelection(wordAnchor, wordAnchor)
        if (chars > 0) ic.deleteSurroundingText(chars, 0)
        ic.endBatchEdit()
        wordBefore = null
        afterFrame { readContext(); updateAutoCaps(); showSuggestions() }
    }

    override fun pickInputMethod() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
    }

    override fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // --- Majuscule automatique ----------------------------------------------------------------

    /** Sans interroger l'app : on sait déjà si l'on est en début de phrase. */
    private fun updateAutoCapsLocal() {
        // Pas au milieu d'un mot : « Est-ce », de retour des symboles après « - », n'est pas « Est-Ce ».
        shift.autoCaps(prefs.autoCaps && mode == KeyType.LETTERS && fieldCapsSentences && sentenceStart && typed.isEmpty())
        view?.invalidate()
    }

    /** En demandant à l'app (aller-retour inter-processus) : après un déplacement du curseur. */
    private fun updateAutoCaps() {
        if (!prefs.autoCaps || mode != KeyType.LETTERS) { shift.autoCaps(false); view?.invalidate(); return }
        val ic = target()
        val ei = currentInputEditorInfo
        val needed = ic != null && ei != null && ei.inputType != InputType.TYPE_NULL &&
            ic.getCursorCapsMode(ei.inputType) != 0
        shift.autoCaps(needed)
        view?.invalidate()
    }

    // --- Écran à 120 Hz pendant la frappe ----------------------------------------------------------

    /** Android baisse l'écran à 60 Hz quand rien ne bouge : un toucher attend alors jusqu'à 16,7 ms. */
    private var fastScreenOn = false
    private val fastScreenOff = Bench.named("écran : fin de la frappe") { setFastScreen(false) }

    override fun typing() {
        if (!prefs.fastScreen) return
        if (!fastScreenOn) setFastScreen(true)
        main.removeCallbacks(fastScreenOff)
        main.postDelayed(fastScreenOff, FAST_SCREEN_HOLD_MS)
    }

    /** Demande (ou rend) le mode d'écran le plus rapide, à la même définition. */
    private fun setFastScreen(on: Boolean) {
        if (!on) main.removeCallbacks(fastScreenOff)
        if (on == fastScreenOn) return
        fastScreenOn = on
        val w = window?.window ?: return
        val d = (if (Build.VERSION.SDK_INT >= 30) w.decorView.display else null) ?: return
        val cur = d.mode
        val id = if (!on) 0 else d.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .maxByOrNull { it.refreshRate }?.modeId ?: 0
        val lp = w.attributes
        if (lp.preferredDisplayModeId == id) return
        lp.preferredDisplayModeId = id
        w.attributes = lp
    }

    /** Exécute [f] juste après la prochaine image : le travail lent ne retarde pas l'affichage. */
    private fun afterFrame(f: () -> Unit) {
        Choreographer.getInstance().postFrameCallback { main.post(f) }
        view?.invalidate()
    }
}
