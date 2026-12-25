package com.didyme.touche.ime

import com.didyme.touche.L
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Build
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.didyme.touche.R
import com.didyme.touche.bench.Bench
import com.didyme.touche.keyboard.Geometry
import com.didyme.touche.keyboard.KeyType
import com.didyme.touche.keyboard.LayoutSpec
import com.didyme.touche.keyboard.Metrics
import com.didyme.touche.keyboard.PopupItem
import com.didyme.touche.keyboard.Shift
import com.didyme.touche.predict.GesturePath
import kotlin.math.abs
import kotlin.math.max

/**
 * La grille des touches, peinte directement sur le Canvas (règle « fluidité ») :
 * pas de vue par touche, pas de recomposition, aucune allocation pendant la frappe.
 *
 * La vue est plus haute que le clavier : une réserve transparente au-dessus ([headroom]) reçoit
 * les aperçus et les listes d'appui long de la première rangée. Le service la déclare hors de la
 * zone de toucher, si bien que l'app en dessous reste utilisable.
 */
class KeyboardView(context: Context, private val host: Host) : View(context) {

    interface Host {
        val shift: Shift
        /** Un caractère tapé ; (x, y) = endroit touché dans la zone des touches, NaN si choisi dans une liste. */
        fun onChar(text: String, x: Float, y: Float)
        fun onSpace(x: Float, y: Float)
        fun pickSuggestion(slot: Int)
        /** Appui long sur une suggestion : ne plus la proposer. */
        fun forgetSuggestion(slot: Int)
        fun delete()
        fun enter()
        /** Un doigt se pose sur le clavier (l'écran passe à 120 Hz). */
        fun typing() {}
        fun shiftDown()
        fun shiftUp()
        fun switchTo(type: KeyType)
        fun moveCursor(steps: Int)
        fun selectWordsBefore(count: Int)
        fun deleteSelectedWords(count: Int)
        fun pickInputMethod()
        fun openSettings()
        fun openEmoji()
        /** La grille : ouvre ou ferme la barre d'outils. */
        fun toggleTools()
        fun exitSearch()
        fun pickSearchResult(index: Int)
        /** Un outil de la barre d'outils (dans l'ordre de [tools]). */
        fun pickTool(index: Int)
        /** Le micro, à droite de la barre de suggestions. */
        fun openDictation()
        /** Bandeau de traduction : la paire de langues, ou ✕. */
        fun bandLanguages()
        fun swapBand()
        fun closeBand()
        /** Une pastille du bandeau ([Band.chips]). */
        fun bandChip(index: Int) {}
        /** La flèche de retour, à gauche de [stripTitle]. */
        fun stripBack() {}
        /** La croix de [Band.pill]. */
        fun bandPill() {}
        /** Saisie gestuelle possible ici (champ de texte qui n'est pas un mot de passe). */
        val gesturesAllowed: Boolean
        /** Un geste commence (le doigt a parcouru une touche). */
        fun gestureStart()
        /** Le tracé avance (le service décide quand calculer l'aperçu). */
        fun gestureMove(path: GesturePath)
        /** Le doigt s'est levé : [path] est une copie, à lui. */
        fun gestureEnd(path: GesturePath)
        fun gestureCancel()
    }

    /** Le bandeau de traduction : la paire (« FR → EN »), le texte tapé, et peut-être un texte copié traduit. */
    /** [languages] : la paire se choisit (▾) et s'inverse (⇄) ; faux pour une consigne ou une recherche. */
    /** [chips] : une rangée de pastilles en bas (Aide IA : les consignes récentes), après [chipsLabel]. */
    /** [pill] : à la place de [pair], une pastille avec une croix (Aide IA : le texte dont on parle) ; [tall] : une rangée de tête plus haute. */
    class Band(val pair: String, val hint: String, val text: String, val cursor: Int, val compStart: Int, val compEnd: Int, val note: String?, val card: String?, val cardLabel: String?, val languages: Boolean = true,
               val chips: List<String>? = null, val chipsLabel: String = "", val pill: String? = null, val tall: Boolean = false) {
        /** Hauteur de la rangée de tête (dp). */
        val head get() = if (tall) 44f else 32f
    }

    private enum class Mode { IDLE, PRESS, POPUP, CURSOR, DELETE_SELECT, GESTURE, DONE }

    private class Ptr {
        var id = -1
        var key = -1
        var downX = 0f
        var downY = 0f
        var x = 0f
        var y = 0f
        var mode = Mode.IDLE
        var steps = 0
        var repeated = false
    }

    // --- Réglages appliqués par le service ---------------------------------------------------
    private var theme = KeyboardTheme.DARK
    private var keyHeightDp = 52
    private var vibrate = true
    private var sound = false
    private var showPreview = true

    /** Saisie gestuelle : permise, tracé dessiné. */
    private var gestures = true
    private var showTrace = true

    /** Le mot deviné pendant le geste, montré au-dessus du doigt ; null : rien. */
    var gestureWord: String? = null
        set(v) { if (field != v) { field = v; invalidate() } }

    /** Le tracé du geste en cours, ou du dernier, qui s'efface. */
    private val path = GesturePath()
    private var gesturePtr: Ptr? = null
    /** Le doigt s'est levé à ce moment : le tracé s'efface ; 0 = pas d'effacement en cours. */
    private var fadeFrom = 0L

    var enterIcon: Path = Icons.enter
        set(v) { field = v; invalidate() }

    // --- Agencement --------------------------------------------------------------------------
    private var layout: LayoutSpec? = null
    private var geometry: Geometry? = null
    private var lettersLayout = true
    private var lower = emptyArray<String>()
    private var upper = emptyArray<String>()
    private var popupLower = emptyArray<Array<String>>()
    private var popupUpper = emptyArray<Array<String>>()

    /** Hauteur de la réserve transparente au-dessus du clavier, en pixels. */
    var headroom = 0
        private set
    /** Barre de suggestions, entre la réserve et les touches. */
    private val stripH by lazy { dp(44f) }  // après `density`, déclarée plus bas
    private val keysTop get() = headroom + bandH + stripH
    private val stripTop get() = headroom + bandH

    /** Outils de la barre d'outils (pictogramme, nom, nouveauté) ; null : barre de suggestions. */
    var tools: List<Triple<Path, String, Boolean>>? = null
        set(v) { field = v; invalidate() }
    /** Micro à droite des suggestions. */
    var micVisible = false
        set(v) { if (field != v) { field = v; invalidate() } }

    var band: Band? = null
        set(v) {
            val relayout = (field == null) != (v == null) || (field?.card == null) != (v?.card == null) || (field?.chips == null) != (v?.chips == null) || field?.tall != v?.tall
            field = v
            if (relayout) requestLayout() else { bandLayout = null; invalidate() }
            bandLayout = null
        }
    private var bandLayout: android.text.StaticLayout? = null
    private val bandH: Float get() = band?.let { b -> dp((if (b.card != null) 150f else 92f) + b.head - 32f + (if (b.tall) 12f else 0f) + (if (b.chips != null) CHIPS_H else 0f)) } ?: 0f
    /** Les pastilles du bandeau : bords gauche et droit, mesurés au dessin. */
    private val chipLeft = FloatArray(8)
    private val chipRight = FloatArray(8)
    private var pillRight = -1f
    /** L'Aide IA est ouverte : son titre à la place des suggestions, et une croix ; null : la barre ordinaire. */
    var stripTitle: String? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    var stripBack = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Hauteur du clavier sans bandeau ni [panelExtra], en pixels. */
    val baseHeight get() = stripH.toInt() + keysHeight + bottomInset
    val keysHeight get() = geometry?.height?.toInt() ?: 0
    private val strip = arrayOfNulls<String>(3)
    private val stripImages = arrayOfNulls<android.graphics.Bitmap>(3)
    private var stripBold = -1

    /** Barre d'outils ouverte (grille en couleur). */
    var toolsOpen = false
        set(v) { field = v; invalidate() }
    /** Un panneau (emoji, presse-papiers, GIF) recouvre les touches. */
    var panelOpen = false
        set(v) { field = v; cancelAll(); invalidate() }
    /** Recherche d'emoji : la barre montre la recherche et les résultats. */
    private var search: String? = null
    private var searchResults: List<String> = emptyList()
    /** Appelé quand la zone des touches change : (hauteur, marge du bas) en pixels. */
    var onKeysArea: ((Int, Int) -> Unit)? = null
    /** Hauteur ajoutée au-dessus des touches quand un panneau en demande plus (GIF), en pixels. */
    var panelExtra = 0
        set(v) { if (field != v) { field = v; relayoutAll() } }
    private var lastArea = 0L
    private var stripPressed = -1
    /** La pastille ⇄ du bandeau (x), mesurée au dessin ; -1 sans pastille. */
    private var swapLeft = -1f
    private var swapRight = -1f
    private var stripPtrId = -1
    /**
     * Marge du bas (barre ⌄/⌨). Une vue neuve part de la dernière valeur connue : partir de 0
     * fait mesurer le clavier trop court, et la fenêtre peut rester à cette hauteur même quand
     * la vraie marge arrive juste après (vu sur le Pixel : vue 848 px dans une fenêtre de 740).
     */
    private var bottomInset = knownBottomInset.takeIf { it > 0 }
        ?: context.getSharedPreferences(GEOM, Context.MODE_PRIVATE).getInt(GEOM_BOTTOM, 0)
    private var lastMeasuredH = -1

    // --- Pointeurs ---------------------------------------------------------------------------
    private val ptrs = Array(10) { Ptr() }
    private var longPressPtr: Ptr? = null
    private var repeatPtr: Ptr? = null
    private var popupPtr: Ptr? = null
    private var popupSel = 0
    private val popupRect = RectF()
    private var popupItemW = 0f

    private val longPress = Bench.named("appui long") { onLongPress() }
    private val vsyncProbe: Any? = if (Build.VERSION.SDK_INT >= 33) Choreographer.VsyncCallback { data ->
        val t = data.frameTimelines
        if (t.size >= 2) Bench.touchPeriod(t[1].expectedPresentationTimeNanos - t[0].expectedPresentationTimeNanos)
    } else null
    private val stripLongPress = Bench.named("appui long sur la barre") {
        val s = stripPressed
        if (s in 0..2) {
            stripPressed = -1   // le relâchement ne validera pas la suggestion
            if (vibrate) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            host.forgetSuggestion(s)
            invalidate()
        }
    }
    private val repeat = object : Runnable {
        override fun run() {
            val p = repeatPtr ?: return
            if (p.id == -1 || p.mode != Mode.PRESS) return
            p.repeated = true
            host.delete()
            feedback(KeyType.DELETE)
            postDelayed(this, REPEAT_INTERVAL_MS)
        }
        override fun toString() = "⌫ répété"
    }

    // --- Peinture (allouée une fois) ----------------------------------------------------------
    private val density = resources.displayMetrics.density
    private val scaled = resources.displayMetrics.scaledDensity
    private val atkinson: Typeface = resources.getFont(R.font.atkinson_next)
    private var font: Typeface = atkinson
    /** Toutes les peintures de texte : elles changent de police ensemble. */
    private val textPaints = ArrayList<Paint>()
    private val bg = Paint()
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letterPaint = textPaint(22f, 400)
    private val modPaint = textPaint(15f, 500)
    private val hintPaint = textPaint(10f, 400)
    private val spacePaint = textPaint(12.5f, 400)
    /** Sur l'espace : les langues de la prédiction, chacune dans sa langue (« Français · English »). */
    private val spaceLabel = com.didyme.touche.predict.Engine.LANGS.joinToString(" · ") { LANG_NAMES[it] ?: it.uppercase() }
    private val bubbleText = textPaint(30f, 400)
    private val popupText = textPaint(22f, 400)
    private val stripText = textPaint(16f, 400)
    private val stripBoldText = textPaint(16f, 700)
    private val iconStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.7f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val iconFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE; strokeWidth = 1.7f; strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun textPaint(sp: Float, weight: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = font
        textSize = sp * scaled
        textAlign = Paint.Align.CENTER
        fontVariationSettings = "'wght' $weight"
        textPaints += this
    }

    // --- Apparence ---------------------------------------------------------------------------
    private var keyStyle = Prefs.STYLE_FILLED
    private var keyRadiusDp = 8f
    private var showDigits = true
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** Style et rayon des touches, police, taille des lettres (0 petite, 1 normale, 2 grande), chiffres. */
    fun configureLook(style: String, radiusDp: Int, fontName: String, letterSize: Int, digits: Boolean) {
        keyStyle = style
        keyRadiusDp = radiusDp.toFloat()
        showDigits = digits
        val tf = when (fontName) {
            "inter" -> resources.getFont(R.font.inter_var)
            "nunito" -> resources.getFont(R.font.nunito_var)
            "mono" -> resources.getFont(R.font.jetbrains_mono_var)
            "roboto" -> Typeface.SANS_SERIF
            else -> atkinson
        }
        if (tf !== font) {
            font = tf
            for (p in textPaints) {
                val v = p.fontVariationSettings
                p.typeface = tf
                // Remis à zéro d'abord : Paint ignore un réglage identique au précédent, même après un changement de police.
                p.fontVariationSettings = null
                if (v != null) p.fontVariationSettings = v
            }
        }
        // Chasse fixe : un peu plus petite, ses lettres sont plus larges.
        val scale = floatArrayOf(0.86f, 1f, 1.14f)[letterSize.coerceIn(0, 2)] * (if (fontName == "mono") 0.92f else 1f)
        letterPaint.textSize = 22f * scaled * scale
        invalidate()
    }

    private fun dp(v: Float) = v * density

    // --- Configuration -----------------------------------------------------------------------

    init {
        // Android 15+ : chaque image du clavier demande la fréquence haute de l'écran.
        if (Build.VERSION.SDK_INT >= 35) requestedFrameRate = REQUESTED_FRAME_RATE_CATEGORY_HIGH
    }

    fun configure(theme: KeyboardTheme, keyHeightDp: Int, vibrate: Boolean, sound: Boolean, preview: Boolean) {
        val resize = keyHeightDp != this.keyHeightDp
        this.theme = theme
        this.keyHeightDp = keyHeightDp
        this.vibrate = vibrate
        this.sound = sound
        this.showPreview = preview
        keyPaint.color = theme.key
        shadowPaint.color = theme.shadow
        if (resize) { geometry = null; requestLayout() }
        invalidate()
    }

    fun configureGestures(enabled: Boolean, trace: Boolean) {
        gestures = enabled
        showTrace = trace
    }

    fun setLayout(spec: LayoutSpec, letters: Boolean) {
        if (spec === layout) return
        cancelAll()
        layout = spec
        lettersLayout = letters
        val keys = spec.rows.flatten()
        lower = Array(keys.size) { keys[it].text }
        upper = Array(keys.size) { upperOf(keys[it].text) }
        popupLower = Array(keys.size) { i -> keys[i].popups.map { it.text }.toTypedArray() }
        popupUpper = Array(keys.size) { i -> keys[i].popups.map { upperOf(it.text) }.toTypedArray() }
        geometry = null
        requestLayout()
        invalidate()
    }

    /** « ß » reste « ß » : une majuscule qui changerait la longueur n'est pas une touche. */
    private fun upperOf(s: String): String {
        val u = s.uppercase()
        return if (u.length == s.length) u else s
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val b = if (Build.VERSION.SDK_INT >= 30) {
            // La barre de navigation du clavier (⌄ et changement de clavier) compte dans systemBars,
            // pas dans navigationBars, qui ne couvre que la poignée des gestes.
            insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.tappableElement()).bottom
        } else {
            @Suppress("DEPRECATION") insets.systemWindowInsetBottom
        }
        if (b != bottomInset) {
            android.util.Log.i("Touche", "hauteur : marge du bas $bottomInset → $b px (visible=$isShown)")
            bottomInset = b
            knownBottomInset = b
            if (b > 0) context.getSharedPreferences(GEOM, Context.MODE_PRIVATE).edit().putInt(GEOM_BOTTOM, b).apply()
            requestLayout()
            // Arrivée pendant un passage de mise en page, la demande peut se perdre pour la racine
            // et la fenêtre : on la renouvelle au tour suivant.
            post { relayoutAll() }
        }
        return insets
    }

    private fun metrics(width: Int) = Metrics(
        width = width.toFloat(),
        keyHeight = dp(keyHeightDp.toFloat()),
        gapH = dp(6f),
        gapV = dp(9f),
        padSide = dp(3f),
        padTop = dp(8f),
        padBottom = dp(6f),
    )

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val spec = layout
        if (spec == null || w == 0) { setMeasuredDimension(w, 0); return }
        val g = geometry?.takeIf { it.m.width == w.toFloat() } ?: Geometry(spec, metrics(w)).also { geometry = it }
        // Les aperçus de la 1re rangée débordent au-dessus de la barre de suggestions.
        headroom = max(0f, g.m.keyHeight * 1.35f + dp(10f) - stripH).toInt()
        val area = g.height.toInt() + panelExtra
        val h = headroom + bandH.toInt() + stripH.toInt() + area + bottomInset
        if (h != lastMeasuredH) {
            android.util.Log.i("Touche", "hauteur : mesurée $lastMeasuredH → $h px (touches ${g.height.toInt()}, bandeau ${bandH.toInt()}, marge $bottomInset, visible=$isShown)")
            lastMeasuredH = h
        }
        setMeasuredDimension(w, h)
        val key = (area.toLong() shl 32) or bottomInset.toLong()
        if (key != lastArea) { lastArea = key; onKeysArea?.invoke(area, bottomInset) }
    }

    // --- Dessin ------------------------------------------------------------------------------

    /** Capture pour les réglages : ne compte pas dans le banc. */
    var shot = false
    /** Captures : haut de la barre de suggestions, haut et bas des touches (px). */
    val shotStripTop get() = stripTop
    val shotKeysTop get() = keysTop
    val shotBottom get() = height - bottomInset

    override fun onDraw(c: Canvas) {
        if (!shot) {
            val now = System.nanoTime()
            Bench.drawing(now)
            Bench.drawn(now, scene())
        }
        val g = geometry ?: return
        bg.color = theme.background
        c.drawRect(0f, headroom.toFloat(), width.toFloat(), height.toFloat(), bg)
        band?.let { drawBand(c, it) }
        drawStrip(c)
        if (panelOpen) return
        val top = keysTop
        for (i in g.keys.indices) drawKey(c, g, i, top)
        drawTrace(c, top)
        drawGestureWord(c)
        drawPreview(c, g, top)
        drawPopup(c, g, top)
    }

    /** Ce que montre ce dessin, pour le journal des incidents du banc. */
    private fun scene(): Int {
        var s = 0
        if (gesturePtr != null) { s = s or Bench.SCENE_GESTURE; if (gestureWord != null) s = s or Bench.SCENE_GESTURE_WORD }
        else if (fadeFrom != 0L) s = s or Bench.SCENE_TRACE_FADE
        if (popupPtr != null) s = s or Bench.SCENE_POPUP
        if (panelOpen) s = s or Bench.SCENE_PANEL
        if (band != null) s = s or Bench.SCENE_BAND
        if (showPreview) for (q in ptrs) if (q.id != -1 && q.mode == Mode.PRESS) { s = s or Bench.SCENE_PREVIEW; break }
        return s
    }

    /** Un dessin a été demandé depuis le dernier toucher (sinon, rien à mesurer). */
    private var redrawAsked = false
    override fun invalidate() { redrawAsked = true; super.invalidate() }
    override fun postInvalidateOnAnimation() { redrawAsked = true; super.postInvalidateOnAnimation() }

    // --- Barre de suggestions ------------------------------------------------------------------

    /** Trois suggestions (gauche, centre, droite) ; [bold] = celle que l'espace validera. */
    fun setSuggestions(texts: Array<String?>, bold: Int, images: Array<android.graphics.Bitmap?>? = null) {
        var changed = bold != stripBold
        for (i in 0..2) if (strip[i] != texts[i]) { strip[i] = texts[i]; changed = true }
        for (i in 0..2) { val b = images?.get(i); if (stripImages[i] !== b) { stripImages[i] = b; changed = true } }
        stripBold = bold
        if (changed) invalidate()
    }

    /** Passe la barre en recherche d'emoji ([query] null : retour aux suggestions). */
    fun setSearch(query: String?, results: List<String>) {
        search = query
        searchResults = results
        invalidate()
    }

    private val searchCell get() = dp(46f)
    private val searchQueryW get() = width * 0.32f

    /** Case de résultat touchée en mode recherche (100 + index), outils, ou -1. */
    private fun searchHit(x: Float): Int {
        if (x < dp(48f)) return SLOT_TOOLS
        val start = dp(48f) + searchQueryW
        if (x < start) return -1
        val i = ((x - start) / searchCell).toInt()
        return if (i < searchResults.size) 100 + i else -1
    }

    /** Largeur réservée au micro à droite de la barre (0 s'il est caché). */
    private val micW get() = if (micVisible && tools == null) dp(46f) else 0f
    private val slotsW get() = width - dp(48f) - dp(8f) - micW

    private fun slotLeft(i: Int): Float = dp(48f) + i * slotsW / 3f

    private fun slotAt(x: Float): Int {
        if (x < dp(48f)) return SLOT_TOOLS
        tools?.let { t -> return 200 + ((x - dp(48f)) / ((width - dp(52f)) / t.size)).toInt().coerceIn(0, t.size - 1) }
        if (micW > 0f && x > width - micW - dp(4f)) return SLOT_MIC
        return ((x - dp(48f)) / (slotsW / 3f)).toInt().coerceIn(0, 2)
    }

    private fun drawStrip(c: Canvas) {
        val top = stripTop
        val cy = top + stripH / 2
        stripTitle?.let { t ->
            val p = stripBoldText
            p.textAlign = Paint.Align.LEFT; p.color = theme.legend; p.textSize = 18f * scaled
            val shown = android.text.TextUtils.ellipsize(t, android.text.TextPaint(p), width - dp(if (stripBack) 106f else 72f), android.text.TextUtils.TruncateAt.END).toString()
            c.drawText(shown, dp(if (stripBack) 50f else 16f), baseline(p, cy), p)
            if (stripBack) icon(c, Icons.back, dp(26f), cy, theme.legendMuted, false)
            p.textAlign = Paint.Align.CENTER
            icon(c, Icons.close, width - dp(28f), cy, theme.legendMuted, false)
            return
        }
        if (stripPressed == SLOT_TOOLS || toolsOpen || search != null) {
            keyPaint.color = theme.accentSoft
            rect.set(dp(6f), top + dp(5f), dp(44f), top + stripH - dp(5f))
            c.drawRoundRect(rect, dp(10f), dp(10f), keyPaint)
        }
        val q = search
        if (q != null) { drawSearch(c, q, top, cy); return }
        icon(c, Icons.tools, dp(25f), cy, if (toolsOpen) theme.accent else theme.legendMuted, false)
        tools?.let { drawTools(c, it, top, cy); return }
        if (micW > 0f) {
            val mx = width - dp(4f) - micW / 2
            if (stripPressed == SLOT_MIC) {
                keyPaint.color = theme.keyMod
                rect.set(mx - dp(19f), top + dp(5f), mx + dp(19f), top + stripH - dp(5f))
                c.drawRoundRect(rect, dp(10f), dp(10f), keyPaint)
            }
            icon(c, Icons.mic, mx, cy, theme.accent, false)
        }
        val slotW = slotsW / 3f
        for (i in 0..2) {
            val l = slotLeft(i)
            if (i > 0 && (strip[i - 1] != null || strip[i] != null)) {
                keyPaint.color = theme.keyMod
                c.drawRect(l - dp(0.5f), top + dp(13f), l + dp(0.5f), top + stripH - dp(13f), keyPaint)
            }
            if (stripPressed == i) {
                keyPaint.color = theme.keyMod
                rect.set(l + dp(3f), top + dp(5f), l + slotW - dp(3f), top + stripH - dp(5f))
                c.drawRoundRect(rect, dp(10f), dp(10f), keyPaint)
            }
            val t = strip[i] ?: continue
            val paint = if (i == stripBold) stripBoldText else stripText
            paint.color = theme.legend
            // Un mot trop long est réduit, puis coupé.
            paint.textSize = 16f * scaled
            var avail = slotW - dp(10f)
            var textCx = l + slotW / 2
            val img = stripImages[i]
            if (img != null) {
                // Vignette d'un GIF ou d'un sticker, seule et centrée (ou à gauche d'un texte).
                val s = stripH - dp(14f)
                val x0 = if (t.isEmpty()) l + (slotW - s * 1.25f) / 2 else l + dp(6f)
                rect.set(x0, cy - s / 2, x0 + s * 1.25f, cy + s / 2)
                c.save()
                clipPath.reset(); clipPath.addRoundRect(rect, dp(6f), dp(6f), Path.Direction.CW)
                c.clipPath(clipPath)
                c.drawBitmap(img, null, rect, null)
                c.restore()
                avail -= s * 1.25f + dp(6f)
                textCx = rect.right + (l + slotW - rect.right) / 2
            }
            val w = paint.measureText(t)
            if (w > avail) paint.textSize = max(11f * scaled, paint.textSize * avail / w)
            val shown = if (paint.measureText(t) > avail) {
                val n = paint.breakText(t, true, avail - paint.measureText("…"), null)
                t.substring(0, n) + "…"
            } else t
            c.drawText(shown, textCx, baseline(paint, cy), paint)
        }
    }

    /** La barre d'outils ouverte : un pictogramme et son nom par outil ; les nouveautés en couleur. */
    private fun drawTools(c: Canvas, t: List<Triple<Path, String, Boolean>>, top: Float, cy: Float) {
        val cell = (width - dp(52f)) / t.size
        stripText.textSize = 10.5f * scaled
        // Huit outils : les noms les plus longs ne doivent pas se toucher.
        val widest = t.maxOf { stripText.measureText(it.second) }
        if (widest > cell - dp(6f)) stripText.textSize *= (cell - dp(6f)) / widest
        t.forEachIndexed { i, (path, label, fresh) ->
            val l = dp(48f) + i * cell
            if (stripPressed == 200 + i || fresh) {
                keyPaint.color = if (fresh && stripPressed != 200 + i) theme.accentSoft else theme.keyMod
                rect.set(l + dp(2f), top + dp(3f), l + cell - dp(2f), top + stripH - dp(3f))
                c.drawRoundRect(rect, dp(9f), dp(9f), keyPaint)
            }
            val cx = l + cell / 2
            val color = if (fresh) theme.accent else theme.legend
            val s = dp(18f) / 24f
            iconStroke.color = color
            c.save(); c.translate(cx - 12f * s, cy - dp(7f) - 12f * s); c.scale(s, s); c.drawPath(path, iconStroke); c.restore()
            stripText.color = if (fresh) theme.accent else theme.legendMuted
            c.drawText(label, cx, cy + dp(13f), stripText)
        }
    }

    /** Le bandeau de traduction, entre la réserve des aperçus et la barre de suggestions. */
    private fun drawBand(c: Canvas, b: Band) {
        val top = headroom.toFloat() + dp(4f)
        val bottom = top + bandH - dp(6f)
        keyPaint.color = theme.accentSoft
        rect.set(dp(4f), top, width - dp(4f), bottom)
        c.drawRoundRect(rect, dp(12f), dp(12f), keyPaint)
        // Paire de langues (touchable) et ✕.
        stripBoldText.textAlign = Paint.Align.LEFT
        stripBoldText.textSize = 13f * scaled
        stripBoldText.color = theme.accent
        val pairY = top + dp(if (b.tall) 22f else 17f)
        // « ▾ » : la paire de langues se choisit ; pas pour une consigne.
        val canSwap = b.languages
        val pair = if (canSwap) b.pair + "  ▾" else b.pair
        var noteX: Float
        pillRight = -1f
        if (b.pill != null) {
            val lp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f * scaled; typeface = stripText.typeface; color = theme.legend }
            pillRight = dp(10f) + dp(14f) + lp.measureText(b.pill) + dp(36f)
            keyPaint.color = if (stripPressed == BAND_PILL) theme.keyPressed else theme.key
            rect.set(dp(10f), pairY - dp(16f), pillRight, pairY + dp(16f))
            c.drawRoundRect(rect, dp(16f), dp(16f), keyPaint)
            c.drawText(b.pill, dp(24f), baseline(lp, pairY), lp)
            icon(c, Icons.close, pillRight - dp(20f), pairY, theme.legendMuted, false)
            noteX = pillRight + dp(12f)
        } else {
            c.drawText(pair, dp(14f), baseline(stripBoldText, pairY), stripBoldText)
            noteX = dp(14f) + stripBoldText.measureText(pair) + dp(12f)
        }
        // ⇄ : inverser le sens, dans une pastille.
        if (canSwap) {
            swapLeft = noteX - dp(4f); swapRight = swapLeft + dp(40f)
            keyPaint.color = if (stripPressed == BAND_SWAP) theme.keyPressed else theme.key
            rect.set(swapLeft, pairY - dp(12f), swapRight, pairY + dp(12f))
            c.drawRoundRect(rect, dp(12f), dp(12f), keyPaint)
            val s = dp(18f) / 24f
            iconStroke.color = theme.accent
            c.save(); c.translate((swapLeft + swapRight) / 2 - 12f * s, pairY - 12f * s); c.scale(s, s); c.drawPath(Icons.swap, iconStroke); c.restore()
            noteX = swapRight + dp(10f)
        } else { swapLeft = -1f; swapRight = -1f }
        b.note?.let {
            stripText.textAlign = Paint.Align.LEFT; stripText.textSize = 11f * scaled; stripText.color = theme.legendMuted
            c.drawText(it, noteX, baseline(stripText, pairY), stripText)
            stripText.textAlign = Paint.Align.CENTER
        }
        stripBoldText.textAlign = Paint.Align.CENTER
        icon(c, Icons.close, width - dp(24f), pairY, theme.legendMuted, false)
        var y = top + dp(b.head)
        // Texte copié traduit (pour vous seul).
        if (b.card != null) {
            keyPaint.color = theme.key
            rect.set(dp(10f), y, width - dp(10f), y + dp(54f))
            c.drawRoundRect(rect, dp(9f), dp(9f), keyPaint)
            val lp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f * scaled; color = theme.legendMuted; typeface = stripText.typeface }
            c.drawText((b.cardLabel ?: "").uppercase(), dp(18f), y + dp(14f), lp)
            lp.textSize = 13f * scaled; lp.color = theme.legend
            val sl = android.text.StaticLayout.Builder.obtain(b.card, 0, b.card.length, lp, (width - dp(36f)).toInt()).setMaxLines(2).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            c.save(); c.translate(dp(18f), y + dp(19f)); sl.draw(c); c.restore()
            y += dp(60f)
        }
        // Pastilles, en bas du bandeau.
        val textBottom = if (b.chips != null) bottom - dp(CHIPS_H) else bottom
        b.chips?.let { chips ->
            val cy = textBottom + dp(CHIPS_H) / 2 - dp(3f)
            val lp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * scaled; typeface = stripText.typeface }
            lp.color = theme.legendMuted
            c.drawText(b.chipsLabel, dp(14f), baseline(lp, cy), lp)
            var x = dp(14f) + lp.measureText(b.chipsLabel) + dp(8f)
            chipLeft.fill(-1f); chipRight.fill(-1f)
            for ((i, t) in chips.withIndex()) {
                val w = lp.measureText(t) + dp(22f)
                // Ce qui ne tient pas dans la largeur n'est pas montré.
                if (i >= chipLeft.size || x + w > width - dp(10f)) break
                rect.set(x, cy - dp(14f), x + w, cy + dp(14f))
                chipLeft[i] = x; chipRight[i] = x + w
                chipStroke.color = theme.legendMuted; chipStroke.alpha = 150
                c.drawRoundRect(rect, dp(14f), dp(14f), chipStroke)
                lp.color = theme.legend; lp.textAlign = Paint.Align.CENTER
                c.drawText(t, x + w / 2, baseline(lp, cy), lp)
                lp.textAlign = Paint.Align.LEFT
                x += w + dp(6f)
            }
        }
        // Texte tapé, avec le mot en cours souligné et le curseur ; on montre la fin s'il est long.
        keyPaint.color = theme.key
        rect.set(dp(10f), y, width - dp(10f), textBottom - dp(6f))
        c.drawRoundRect(rect, dp(9f), dp(9f), keyPaint)
        val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = (if (b.tall) 16f else 14.5f) * scaled; color = theme.legend; typeface = stripText.typeface }
        val shown: CharSequence = if (b.text.isEmpty()) b.hint else android.text.SpannableString(b.text).apply {
            if (b.compStart in 0 until b.compEnd && b.compEnd <= b.text.length) setSpan(android.text.style.UnderlineSpan(), b.compStart, b.compEnd, 0)
        }
        if (b.text.isEmpty()) tp.color = theme.legendMuted
        val w = (width - dp(36f)).toInt()
        val layout = bandLayout ?: android.text.StaticLayout.Builder.obtain(shown, 0, shown.length, tp, w).build().also { bandLayout = it }
        val boxH = rect.height() - dp(12f)
        val lineH = layout.height.toFloat() / layout.lineCount.coerceAtLeast(1)
        val visible = maxOf(1, (boxH / lineH).toInt())
        val first = maxOf(0, layout.lineCount - visible)
        c.save()
        c.clipRect(rect.left, rect.top + dp(4f), rect.right, rect.bottom - dp(4f))
        c.translate(dp(18f), rect.top + dp(6f) - layout.getLineTop(first))
        layout.draw(c)
        if (b.text.isNotEmpty()) {
            val pos = b.cursor.coerceIn(0, b.text.length)
            val line = layout.getLineForOffset(pos)
            val cx = layout.getPrimaryHorizontal(pos)
            keyPaint.color = theme.accent
            c.drawRect(cx, layout.getLineTop(line).toFloat() + dp(2f), cx + dp(1.5f), layout.getLineBottom(line).toFloat() - dp(2f), keyPaint)
        }
        c.restore()
    }

    private val chipStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val clipPath = Path()
    private val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    private fun drawSearch(c: Canvas, q: String, top: Float, cy: Float) {
        icon(c, Icons.search, dp(25f), cy, theme.accent, false)
        stripBoldText.color = theme.legend
        stripBoldText.textSize = 16f * scaled
        stripBoldText.textAlign = Paint.Align.LEFT
        val shown = if (q.isEmpty()) L("Rechercher…", "Search…") else q
        if (q.isEmpty()) stripBoldText.color = theme.legendMuted
        val w = searchQueryW - dp(12f)
        val n = stripBoldText.breakText(shown, false, w, null)
        val visible = shown.substring(shown.length - n)
        c.drawText(visible, dp(52f), baseline(stripBoldText, cy), stripBoldText)
        if (q.isNotEmpty()) {
            keyPaint.color = theme.accent
            val x = dp(53f) + stripBoldText.measureText(visible)
            c.drawRect(x, cy - dp(10f), x + dp(1.5f), cy + dp(10f), keyPaint)
        }
        stripBoldText.textAlign = Paint.Align.CENTER
        emojiPaint.textSize = 24f * scaled
        var x = dp(48f) + searchQueryW
        for (e in searchResults) {
            if (x + searchCell > width) break
            c.drawText(e, x + searchCell / 2, baseline(emojiPaint, cy), emojiPaint)
            x += searchCell
        }
        if (searchResults.isEmpty() && q.isNotEmpty()) {
            stripText.color = theme.legendMuted
            stripText.textSize = 14f * scaled
            c.drawText(L("Aucun emoji", "No emoji"), dp(48f) + searchQueryW + dp(60f), baseline(stripText, cy), stripText)
        }
    }

    private fun isPressed(i: Int): Boolean {
        for (p in ptrs) if (p.id != -1 && p.key == i && p.mode != Mode.DONE && p.mode != Mode.POPUP && p.mode != Mode.GESTURE) return true
        return false
    }

    private fun drawKey(c: Canvas, g: Geometry, i: Int, top: Float) {
        val k = g.keys[i]
        val type = k.spec.type
        val lastRow = k.row == g.layout.rows.size - 1
        val mod = (type != KeyType.CHAR && type != KeyType.SPACE) || (type == KeyType.CHAR && lastRow)
        val pressed = isPressed(i)
        val shift = host.shift.state
        val color = when {
            type == KeyType.ENTER -> theme.accent
            type == KeyType.SHIFT && shift == Shift.State.LOCKED -> theme.accentSoft
            pressed -> if (mod) theme.keyModPressed else theme.keyPressed
            mod -> theme.keyMod
            else -> theme.key
        }
        val r = dp(keyRadiusDp)
        // Contour et Sans bord : seule la touche pressée, ↵ et ⇧ verrouillé gardent un fond ;
        // Sans bord garde aussi l'espace, pour qu'on la voie.
        val strong = type == KeyType.ENTER || pressed || (type == KeyType.SHIFT && shift == Shift.State.LOCKED)
        val filled = keyStyle == Prefs.STYLE_FILLED || theme.bordered || strong ||
            (keyStyle == Prefs.STYLE_FLAT && type == KeyType.SPACE)
        if (keyStyle == Prefs.STYLE_FILLED && !theme.bordered && theme.shadow != 0) {
            rect.set(k.left, top + k.top + dp(1f), k.right, top + k.bottom + dp(1f))
            c.drawRoundRect(rect, r, r, shadowPaint)
        }
        rect.set(k.left, top + k.top, k.right, top + k.bottom)
        if (filled) {
            keyPaint.color = if (keyStyle == Prefs.STYLE_FLAT && type == KeyType.SPACE && !pressed) theme.keyMod else color
            val rr = if (keyStyle == Prefs.STYLE_FLAT && type == KeyType.SPACE) rect.height() / 2 else r
            c.drawRoundRect(rect, rr, rr, keyPaint)
        }
        if ((theme.bordered || keyStyle == Prefs.STYLE_OUTLINE) && type != KeyType.ENTER) {
            outlinePaint.color = if (theme.bordered) theme.line else theme.line
            outlinePaint.strokeWidth = if (theme.bordered) dp(2f) else dp(1.5f)
            val h = outlinePaint.strokeWidth / 2
            rect.inset(h, h)
            c.drawRoundRect(rect, r, r, outlinePaint)
            rect.inset(-h, -h)
        }
        if (type == KeyType.ENTER && pressed) {
            keyPaint.color = 0x33000000
            c.drawRoundRect(rect, r, r, keyPaint)
        }
        val cx = rect.centerX()
        val cy = rect.centerY()
        when (type) {
            KeyType.CHAR -> {
                val label = if (lettersLayout && host.shift.isUpper) upper[i] else lower[i]
                letterPaint.color = theme.legend
                c.drawText(label, cx, baseline(letterPaint, cy), letterPaint)
                val hint = k.spec.hint?.takeIf { showDigits || !it.all(Char::isDigit) }
                if (hint != null) {
                    hintPaint.color = theme.legendMuted
                    hintPaint.textAlign = Paint.Align.RIGHT
                    c.drawText(hint, rect.right - dp(4f), rect.top + dp(3f) - hintPaint.ascent(), hintPaint)
                }
            }
            KeyType.SPACE -> {
                spacePaint.color = theme.legendMuted
                c.drawText(spaceLabel, cx, baseline(spacePaint, cy), spacePaint)
            }
            KeyType.SHIFT -> {
                val col = if (shift == Shift.State.LOCKED) theme.accent else theme.legend
                if (shift == Shift.State.OFF) icon(c, Icons.shift, cx, cy, col, false)
                else icon(c, Icons.shift, cx, cy, col, true)
                if (shift == Shift.State.LOCKED) icon(c, Icons.shiftLock, cx, cy, col, false)
            }
            KeyType.DELETE -> icon(c, Icons.delete, cx, cy, theme.legend, false)
            KeyType.ENTER -> icon(c, enterIcon, cx, cy, theme.accentInk, false)
            KeyType.SYMBOLS -> modLabel(c, "?123", cx, cy)
            KeyType.SYMBOLS2 -> modLabel(c, "=\\<", cx, cy)
            KeyType.LETTERS -> modLabel(c, "ABC", cx, cy)
            KeyType.SETTINGS -> icon(c, Icons.settings, cx, cy, theme.legend, false)
            KeyType.EMOJI -> icon(c, Icons.smile, cx, cy, theme.legend, false)
        }
    }

    private fun modLabel(c: Canvas, s: String, cx: Float, cy: Float) {
        modPaint.color = theme.legend
        c.drawText(s, cx, baseline(modPaint, cy), modPaint)
    }

    private fun baseline(p: Paint, cy: Float) = cy - (p.ascent() + p.descent()) / 2

    private fun icon(c: Canvas, path: Path, cx: Float, cy: Float, color: Int, filled: Boolean) {
        val s = dp(22f) / 24f
        val paint = if (filled) iconFill else iconStroke
        paint.color = color
        c.save()
        c.translate(cx - 12f * s, cy - 12f * s)
        c.scale(s, s)
        c.drawPath(path, paint)
        c.restore()
    }

    private val tracePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val tracePath = Path()
    private val gestureText = textPaint(16f, 700)

    /** Le tracé : plus fin et plus pâle vers le départ ; après le lever, il s'efface en [TRACE_FADE_MS]. */
    private fun drawTrace(c: Canvas, top: Float) {
        val n = path.size
        if (!showTrace || n < 2) return
        var fade = 1f
        if (gesturePtr == null) {
            if (fadeFrom == 0L) return
            fade = 1f - (android.os.SystemClock.uptimeMillis() - fadeFrom) / TRACE_FADE_MS.toFloat()
            if (fade <= 0f) { fadeFrom = 0L; path.clear(); return }
            postInvalidateOnAnimation()
        }
        val xs = path.xs; val ys = path.ys
        val color = theme.accent and 0xFFFFFF
        // Quelques tronçons seulement (un chemin chacun), du plus ancien, fin et pâle, au plus récent.
        val parts = TRACE_PARTS
        for (k in 0 until parts) {
            val from = (n - 1) * k / parts
            val to = (n - 1) * (k + 1) / parts
            if (to <= from) continue
            val f = (k + 1) / parts.toFloat()
            tracePath.rewind()
            tracePath.moveTo(xs[from], ys[from] + top)
            for (i in from + 1..to) tracePath.lineTo(xs[i], ys[i] + top)
            tracePaint.strokeWidth = dp(2f + 3.5f * f)
            tracePaint.color = color or ((255 * fade * (0.12f + 0.88f * f)).toInt() shl 24)
            c.drawPath(tracePath, tracePaint)
        }
    }

    /** Le mot deviné, dans une pastille au-dessus de la barre, à l'aplomb du doigt. */
    private fun drawGestureWord(c: Canvas) {
        val w = gestureWord ?: return
        val p = gesturePtr ?: return
        val tw = gestureText.measureText(w) + dp(26f)
        val h = dp(30f)
        val bottom = headroom - dp(3f)
        if (bottom - h < 0f) return
        var left = p.x - tw / 2
        left = left.coerceIn(dp(4f), width - tw - dp(4f))
        rect.set(left, bottom - h, left + tw, bottom)
        drawShadow(c, rect, h / 2)
        bubblePaint.color = theme.accent
        c.drawRoundRect(rect, h / 2, h / 2, bubblePaint)
        gestureText.color = theme.accentInk
        c.drawText(w, rect.centerX(), baseline(gestureText, rect.centerY()), gestureText)
    }

    private fun bubbleColor() = if (theme.dark) theme.keyMod else theme.key

    private fun drawPreview(c: Canvas, g: Geometry, top: Float) {
        if (!showPreview) return
        // L'aperçu suit le dernier doigt posé sur une lettre.
        var p: Ptr? = null
        for (q in ptrs) if (q.id != -1 && q.mode == Mode.PRESS && g.keys[q.key].spec.type == KeyType.CHAR) p = q
        p ?: return
        val k = g.keys[p.key]
        val w = max(k.width * 1.3f, dp(46f))
        val h = k.height * 1.3f
        val bottom = top + k.top - dp(2f)
        rect.set(k.centerX - w / 2, bottom - h, k.centerX + w / 2, bottom)
        if (rect.left < 0) rect.offset(-rect.left, 0f)
        if (rect.right > width) rect.offset(width - rect.right, 0f)
        bubble(c, rect)
        val label = if (lettersLayout && host.shift.isUpper) upper[p.key] else lower[p.key]
        bubbleText.color = theme.legend
        c.drawText(label, rect.centerX(), baseline(bubbleText, rect.centerY()), bubbleText)
    }

    private fun bubble(c: Canvas, r: RectF) {
        val radius = dp(10f)
        drawShadow(c, r, radius)
        bubblePaint.color = bubbleColor()
        c.drawRoundRect(r, radius, radius, bubblePaint)
    }

    /**
     * L'ombre floue des bulles, dessinée une fois par taille dans une image. Avec setShadowLayer,
     * le GPU refaisait le flou à chaque image : 10 à 14 ms sur le Pixel pour l'aperçu de touche
     * (rapport 0.10.1), quand une image en a 8.
     */
    private fun drawShadow(c: Canvas, r: RectF, radius: Float) {
        val w = r.width().toInt().coerceAtLeast(1)
        val h = r.height().toInt().coerceAtLeast(1)
        val key = (w.toLong() shl 40) or (h.toLong() shl 20) or radius.toLong()
        val pad = shadowPad
        val bmp = shadowCache.getOrPut(key) {
            if (shadowCache.size >= 24) shadowCache.clear()
            android.graphics.Bitmap.createBitmap(w + 2 * pad, h + 2 * pad, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x59000000
                    maskFilter = android.graphics.BlurMaskFilter(dp(8f), android.graphics.BlurMaskFilter.Blur.NORMAL)
                }
                Canvas(b).drawRoundRect(RectF(pad.toFloat(), pad.toFloat(), (pad + w).toFloat(), (pad + h).toFloat()), radius, radius, p)
            }
        }
        c.drawBitmap(bmp, r.left - pad, r.top - pad + dp(3f), null)
    }

    private val shadowPad by lazy { kotlin.math.ceil(dp(8f) * 1.6f).toInt() }
    private val shadowCache = HashMap<Long, android.graphics.Bitmap>()

    private fun drawPopup(c: Canvas, g: Geometry, top: Float) {
        val p = popupPtr ?: return
        val items = popupItems(p.key)
        bubble(c, popupRect)
        val k = g.keys[p.key]
        for (i in items.indices) {
            val l = popupRect.left + dp(4f) + i * popupItemW
            rect.set(l, popupRect.top + dp(4f), l + popupItemW, popupRect.bottom - dp(4f))
            val selected = i == popupSel
            if (selected) {
                keyPaint.color = theme.accent
                c.drawRoundRect(rect, dp(7f), dp(7f), keyPaint)
            }
            val color = if (selected) theme.accentInk else theme.legend
            val spec = k.spec.popups[i]
            if (spec.type == KeyType.SETTINGS) {
                icon(c, Icons.settings, rect.centerX(), rect.centerY(), color, false)
            } else {
                popupText.color = color
                c.drawText(items[i], rect.centerX(), baseline(popupText, rect.centerY()), popupText)
            }
        }
    }

    private fun popupItems(key: Int) = if (lettersLayout && host.shift.isUpper) popupUpper[key] else popupLower[key]

    // --- Toucher -----------------------------------------------------------------------------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val t0 = System.nanoTime()
        val off = keysTop
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                Bench.touched(if (Build.VERSION.SDK_INT >= 34) e.eventTimeNanos else e.eventTime * 1_000_000, t0)
                // Fréquence réelle de l'écran à cet instant : écart entre deux images prévues.
                if (Build.VERSION.SDK_INT >= 33) Choreographer.getInstance().postVsyncCallback(vsyncProbe as Choreographer.VsyncCallback)
                redrawAsked = false
                host.typing()
                down(e.getPointerId(i), e.getX(i), e.getY(i) - off)
                if (!redrawAsked) Bench.noRedraw()
            }
            MotionEvent.ACTION_MOVE -> {
                // Les points intermédiaires comptent pour le tracé d'un geste.
                if (gesturePtr != null) for (h in 0 until e.historySize) for (i in 0 until e.pointerCount) {
                    if (e.getPointerId(i) == gesturePtr?.id) gestureMove(e.getHistoricalX(i, h), e.getHistoricalY(i, h) - off)
                }
                for (i in 0 until e.pointerCount) move(e.getPointerId(i), e.getX(i), e.getY(i) - off)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                // Le point du lever compte pour le tracé (le doigt a pu bouger depuis le dernier MOVE).
                gesturePtr?.let { g -> if (g.id == e.getPointerId(i) && (e.getX(i) != g.x || e.getY(i) - off != g.y)) gestureMove(e.getX(i), e.getY(i) - off) }
                up(e.getPointerId(i))
            }
            MotionEvent.ACTION_CANCEL -> cancelAll()
        }
        Bench.touchHandling.add(System.nanoTime() - t0)
        return true
    }

    private fun find(id: Int): Ptr? {
        for (p in ptrs) if (p.id == id) return p
        return null
    }

    private fun typeOf(key: Int) = geometry!!.keys[key].spec.type

    private fun down(id: Int, x: Float, y: Float) {
        val g = geometry ?: return
        if (y < 0f) {
            // Bandeau de traduction : la paire de langues ou ✕.
            if (y < -stripH && band != null && y >= -stripH - bandH && y < -stripH - bandH + dp(4f + band!!.head)) {
                stripPtrId = id
                stripPressed = when {
                    x > width - dp(48f) -> BAND_CLOSE
                    band!!.pill != null -> if (x <= pillRight + dp(6f)) BAND_PILL else -1
                    x >= swapLeft - dp(6f) && x <= swapRight + dp(6f) -> BAND_SWAP
                    x < swapLeft - dp(6f) || (swapLeft < 0f && x < width * 0.6f) -> BAND_PAIR
                    else -> -1
                }
                if (stripPressed == BAND_SWAP) { feedback(KeyType.CHAR); invalidate() }
                return
            }
            // Pastilles du bandeau (en bas de celui-ci).
            val chips = band?.chips
            if (chips != null && y < -stripH && y >= -stripH - dp(CHIPS_H + 4f)) {
                val i = chips.indices.firstOrNull { it < chipLeft.size && chipRight[it] > 0f && x >= chipLeft[it] - dp(3f) && x <= chipRight[it] + dp(3f) }
                if (i != null) { stripPtrId = id; stripPressed = BAND_CHIP + i; feedback(KeyType.CHAR) }
                return
            }
            // Barre de suggestions (y < 0 : au-dessus des touches).
            if (y >= -stripH) {
                stripPtrId = id
                stripPressed = if (stripTitle != null) (if (x > width - dp(56f)) SLOT_TOOLS else if (stripBack) SLOT_BACK else -1) else if (search != null) searchHit(x) else slotAt(x)
                if (stripPressed in 0..2 && strip[stripPressed] == null) stripPressed = -1
                if (stripPressed != -1) feedback(KeyType.CHAR)
                if (stripPressed in 0..2) postDelayed(stripLongPress, STRIP_LONG_PRESS_MS)
                invalidate()
            }
            return
        }
        if (panelOpen) return
        // Un deuxième doigt pendant un geste : le geste est annulé, ce doigt ne tape rien.
        gesturePtr?.let { gp -> gp.mode = Mode.DONE; endGesture(); host.gestureCancel(); return }
        val k = g.hit(x, y)
        if (k < 0) return
        // Frappe roulée : un nouveau doigt valide les lettres encore tenues, dans l'ordre.
        for (q in ptrs) {
            if (q.id != -1 && q.mode == Mode.PRESS && typeOf(q.key) == KeyType.CHAR) {
                commitKey(q)
                q.mode = Mode.DONE
            }
        }
        val p = ptrs.firstOrNull { it.id == -1 } ?: return
        p.id = id; p.key = k; p.downX = x; p.downY = y; p.x = x; p.y = y; p.mode = Mode.PRESS; p.steps = 0; p.repeated = false
        val type = g.keys[k].spec.type
        feedback(type)
        removeCallbacks(longPress)
        longPressPtr = null
        when (type) {
            KeyType.SHIFT -> host.shiftDown()
            KeyType.DELETE -> { repeatPtr = p; removeCallbacks(repeat); postDelayed(repeat, REPEAT_START_MS) }
            KeyType.SPACE -> scheduleLongPress(p)
            KeyType.CHAR -> if (g.keys[k].spec.popups.isNotEmpty()) scheduleLongPress(p)
            else -> {}
        }
        invalidate()
    }

    private fun scheduleLongPress(p: Ptr) {
        removeCallbacks(longPress)
        longPressPtr = p
        postDelayed(longPress, LONG_PRESS_MS)
    }

    private fun move(id: Int, x: Float, y: Float) {
        if (id == stripPtrId) {
            if (stripPressed == BAND_PAIR || stripPressed == BAND_CLOSE || stripPressed == BAND_SWAP || stripPressed >= BAND_CHIP) return
            val s = if (y < 0f && y >= -stripH) (if (search != null) searchHit(x) else slotAt(x)) else -1
            if (s != stripPressed) { stripPressed = -1; removeCallbacks(stripLongPress); invalidate() }
            return
        }
        val p = find(id) ?: return
        val g = geometry ?: return
        p.x = x
        p.y = y
        val unit = (g.m.width - 2 * g.m.padSide) / g.layout.units
        val slop = dp(10f)
        when (p.mode) {
            Mode.PRESS -> when (typeOf(p.key)) {
                KeyType.SPACE -> if (abs(x - p.downX) > slop) {
                    p.mode = Mode.CURSOR
                    p.downX = x
                    removeCallbacks(longPress)
                }
                KeyType.DELETE -> if (!p.repeated && p.downX - x > slop) {
                    p.mode = Mode.DELETE_SELECT
                    removeCallbacks(repeat)
                }
                KeyType.CHAR -> {
                    // Une touche entière parcourue, un seul doigt : c'est un geste.
                    if (gestures && lettersLayout && host.gesturesAllowed && soleFinger(p) &&
                        kotlin.math.hypot(x - p.downX, y - p.downY) >= g.keys[p.key].width * GESTURE_START) {
                        startGesture(p, x, y)
                        return
                    }
                    // Le doigt glisse sur une autre lettre avant de se lever : c'est elle qui compte.
                    val k = g.hit(x, y)
                    if (k >= 0 && k != p.key && typeOf(k) == KeyType.CHAR) {
                        p.key = k
                        if (g.keys[k].spec.popups.isNotEmpty()) scheduleLongPress(p) else removeCallbacks(longPress)
                        invalidate()
                    }
                }
                else -> {}
            }
            Mode.CURSOR -> {
                val s = ((x - p.downX) / (unit * CURSOR_STEP)).toInt()
                if (s != p.steps) {
                    host.moveCursor(s - p.steps)
                    p.steps = s
                    tick()
                }
            }
            Mode.DELETE_SELECT -> {
                val dist = p.downX - x - slop
                val words = if (dist < 0) 0 else 1 + (dist / (unit * WORD_STEP)).toInt()
                if (words != p.steps) {
                    host.selectWordsBefore(words)
                    p.steps = words
                    tick()
                }
            }
            Mode.GESTURE -> gestureMove(x, y)
            Mode.POPUP -> {
                val n = popupItems(p.key).size
                val sel = ((x - popupRect.left - dp(4f)) / popupItemW).toInt().coerceIn(0, n - 1)
                if (sel != popupSel) { popupSel = sel; invalidate() }
            }
            else -> {}
        }
    }

    private fun up(id: Int) {
        if (id == stripPtrId) {
            removeCallbacks(stripLongPress)
            val s = stripPressed
            stripPtrId = -1
            stripPressed = -1
            invalidate()
            when {
                s == SLOT_TOOLS && search != null -> host.exitSearch()
                s == SLOT_TOOLS -> host.toggleTools()
                s == SLOT_MIC -> host.openDictation()
                s == SLOT_BACK -> host.stripBack()
                s == BAND_PAIR -> host.bandLanguages()
                s == BAND_CLOSE -> host.closeBand()
                s == BAND_SWAP -> host.swapBand()
                s == BAND_PILL -> host.bandPill()
                s >= BAND_CHIP -> host.bandChip(s - BAND_CHIP)
                s >= 200 -> host.pickTool(s - 200)
                s >= 100 -> host.pickSearchResult(s - 100)
                s >= 0 -> host.pickSuggestion(s)
            }
            return
        }
        val p = find(id) ?: return
        if (longPressPtr === p) { removeCallbacks(longPress); longPressPtr = null }
        if (repeatPtr === p) { removeCallbacks(repeat); repeatPtr = null }
        val type = typeOf(p.key)
        when (p.mode) {
            Mode.PRESS -> when (type) {
                KeyType.CHAR -> commitKey(p)
                KeyType.SPACE -> host.onSpace(p.x, p.y)
                KeyType.DELETE -> if (!p.repeated) host.delete()
                KeyType.ENTER -> host.enter()
                KeyType.SYMBOLS, KeyType.SYMBOLS2, KeyType.LETTERS -> host.switchTo(type)
                KeyType.EMOJI -> host.openEmoji()
                else -> {}
            }
            Mode.POPUP -> {
                val item: PopupItem = geometry!!.keys[p.key].spec.popups[popupSel]
                if (item.type == KeyType.SETTINGS) host.openSettings()
                else host.onChar(popupItems(p.key)[popupSel], Float.NaN, Float.NaN)
                popupPtr = null
            }
            Mode.DELETE_SELECT -> host.deleteSelectedWords(p.steps)
            Mode.GESTURE -> { val copy = path.copy(); endGesture(); host.gestureEnd(copy) }
            else -> {}
        }
        if (type == KeyType.SHIFT) host.shiftUp()
        p.id = -1
        p.mode = Mode.IDLE
        invalidate()
    }

    private fun soleFinger(p: Ptr): Boolean {
        for (q in ptrs) if (q !== p && q.id != -1 && q.mode != Mode.DONE) return false
        return true
    }

    private fun startGesture(p: Ptr, x: Float, y: Float) {
        p.mode = Mode.GESTURE
        gesturePtr = p
        removeCallbacks(longPress)
        longPressPtr = null
        fadeFrom = 0L
        path.clear()
        path.add(p.downX, p.downY)
        host.gestureStart()
        gestureMove(x, y)
    }

    private fun gestureMove(x: Float, y: Float) {
        val p = gesturePtr ?: return
        p.x = x; p.y = y
        path.add(x, y)
        host.gestureMove(path)
        invalidate()
    }

    /** Fin du geste (levé ou annulé) : le tracé commence à s'effacer. */
    private fun endGesture() {
        gesturePtr = null
        gestureWord = null
        fadeFrom = android.os.SystemClock.uptimeMillis()
        invalidate()
    }

    private fun commitKey(p: Ptr) {
        val key = p.key
        host.onChar(if (lettersLayout && host.shift.isUpper) upper[key] else lower[key], p.x, p.y)
    }

    private var proxCache: com.didyme.touche.predict.Proximity? = null
    private var proxFor: Geometry? = null

    /** Centres des touches de lettres (en minuscules), dans le repère de la zone des touches. */
    fun proximity(): com.didyme.touche.predict.Proximity? {
        val g = geometry ?: return null
        if (!lettersLayout) return null
        if (proxFor === g) return proxCache
        proxFor = g
        proxCache = buildProximity(g)
        return proxCache
    }

    private fun buildProximity(g: Geometry): com.didyme.touche.predict.Proximity? {
        val keys = g.keys.filter { it.spec.type == KeyType.CHAR && it.spec.text.length == 1 && it.spec.text[0].isLetter() }
        if (keys.isEmpty()) return null
        return com.didyme.touche.predict.Proximity(
            CharArray(keys.size) { keys[it].spec.text[0].lowercaseChar() },
            FloatArray(keys.size) { keys[it].centerX },
            FloatArray(keys.size) { (keys[it].top + keys[it].bottom) / 2 },
            keys.first().width + g.m.gapH,
            g.m.keyHeight + g.m.gapV,
        ).apply {
            g.keys.firstOrNull { it.spec.type == KeyType.CHAR && (it.spec.text == "'" || it.spec.text == "’") }?.let {
                aposX = it.centerX; aposY = (it.top + it.bottom) / 2
            }
        }
    }

    private fun onLongPress() {
        val p = longPressPtr ?: return
        longPressPtr = null
        if (p.id == -1 || p.mode != Mode.PRESS) return
        val g = geometry ?: return
        val k = g.keys[p.key]
        when (k.spec.type) {
            KeyType.SPACE -> { p.mode = Mode.DONE; host.pickInputMethod() }
            KeyType.CHAR -> {
                val n = k.spec.popups.size
                if (n == 0) return
                p.mode = Mode.POPUP
                popupPtr = p
                popupSel = 0
                popupItemW = max(k.width, dp(34f))
                val pad = dp(4f)
                val w = n * popupItemW + 2 * pad
                val h = k.height + 2 * pad
                var left = k.centerX - popupItemW / 2 - pad
                left = left.coerceIn(dp(2f), width - w - dp(2f))
                val bottom = keysTop + k.top - dp(2f)
                popupRect.set(left, bottom - h, left + w, bottom)
                if (vibrate) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                invalidate()
            }
            else -> {}
        }
    }

    fun cancelAll() {
        if (gesturePtr != null) { endGesture(); host.gestureCancel() }
        fadeFrom = 0L
        path.clear()
        removeCallbacks(longPress)
        removeCallbacks(repeat)
        removeCallbacks(stripLongPress)
        longPressPtr = null
        repeatPtr = null
        popupPtr = null
        stripPtrId = -1
        stripPressed = -1
        for (p in ptrs) { p.id = -1; p.mode = Mode.IDLE }
        invalidate()
    }

    // --- Retour au toucher ---------------------------------------------------------------------

    private fun feedback(type: KeyType) {
        if (vibrate) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (sound) {
            val fx = when (type) {
                KeyType.DELETE -> AudioManager.FX_KEYPRESS_DELETE
                KeyType.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
                KeyType.ENTER -> AudioManager.FX_KEYPRESS_RETURN
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }
            audio.playSoundEffect(fx, -1f)
        }
    }

    private fun tick() {
        if (vibrate) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** Redemande la mise en page jusqu'à la fenêtre (racine du clavier comprise). */
    fun relayoutAll() {
        requestLayout()
        (parent as? View)?.requestLayout()
        rootView?.requestLayout()
    }

    private companion object {
        /** Dernière marge du bas vue, gardée d'une vue du clavier à la suivante. */
        @Volatile var knownBottomInset = 0
        const val GEOM = "geometrie"
        const val GEOM_BOTTOM = "marge_bas"

        private val LANG_NAMES = mapOf("fr" to "Français", "en" to "English")
        const val SLOT_TOOLS = 3
        const val SLOT_MIC = 4
        const val BAND_PAIR = 5
        const val BAND_CLOSE = 6
        const val BAND_SWAP = 7
        const val SLOT_BACK = 8
        const val BAND_CHIP = 300
        const val BAND_PILL = 400
        /** Hauteur de la rangée de pastilles du bandeau (dp). */
        const val CHIPS_H = 40f
        const val STRIP_LONG_PRESS_MS = 500L
        const val LONG_PRESS_MS = 300L
        const val REPEAT_START_MS = 400L
        const val REPEAT_INTERVAL_MS = 50L
        /** Un cran de curseur tous les 0,4 largeur de touche. */
        const val CURSOR_STEP = 0.4f
        /** Un mot de plus à effacer tous les 0,9 largeur de touche. */
        const val WORD_STEP = 0.9f
        /** Un geste commence après une largeur de touche parcourue. */
        const val GESTURE_START = 1f
        const val TRACE_FADE_MS = 300L
        const val TRACE_PARTS = 8
    }
}
