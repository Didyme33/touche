package com.didyme.touche.ime

import com.didyme.touche.L
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Une langue proposée : code, nom, état (« prêt », ou la taille à installer). */
class LangItem(val code: String, val name: String, val status: String, val selected: Boolean)

/** Choix d'une langue (traduction ou dictée) : grille de deux colonnes, la langue choisie en couleur. */
@SuppressLint("ViewConstructor")
class LangPanel(
    context: Context, theme: KeyboardTheme, host: PanelHost,
    title: String, meta: String, items: List<LangItem>, foot: String?, onPick: (String) -> Unit,
) : Panel(context, theme, host) {
    init {
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), 0, dp(14f), 0)
            addView(label(title, 15f, true).apply { gravity = Gravity.START }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(label(meta.uppercase(), 10.5f).apply { setTextColor(theme.legendMuted) })
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(40f)))
        val grid = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(8f), 0, dp(8f), 0) }
        items.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            pair.forEach { it ->
                val cell = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12f), 0, dp(12f), 0)
                    background = rounded(if (it.selected) theme.accent else theme.key, 10f)
                    addView(label(it.name, 14f, it.selected).apply {
                        gravity = Gravity.START
                        setTextColor(if (it.selected) theme.accentInk else theme.legend)
                    }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    addView(label(it.status, 11f).apply { setTextColor(if (it.selected) theme.accentInk else theme.legendMuted) })
                    setOnClickListener { _ -> onPick(it.code) }
                }
                row.addView(cell, LayoutParams(0, dp(42f), 1f).apply { setMargins(dp(3f), dp(3f), dp(3f), dp(3f)) })
            }
            if (pair.size == 1) row.addView(View(context), LayoutParams(0, dp(42f), 1f))
            grid.addView(row)
        }
        addView(android.widget.ScrollView(context).apply { addView(grid) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        if (foot != null) addView(label(foot.uppercase(), 10f).apply { setTextColor(theme.legendMuted); setPadding(0, dp(4f), 0, 0) })
        addView(bottomBar(barKey("ABC", 1.5f) { host.panelBack() }, View(context).apply { layoutParams = LayoutParams(0, 1, 6f) }))
    }
}

/** Ce que le panneau de dictée demande au clavier. */
interface DictationHost {
    fun dictationMic()
    fun dictationLanguages()
    fun dictationDeleteWord()
    fun dictationEnter()
    fun dictationBack()
}

/**
 * La dictée : forme d'onde réelle (crêtes du micro), grand bouton micro, état ; ou, s'il manque
 * quelque chose (modèles, micro), une carte qui explique et un bouton pour y remédier.
 */
@SuppressLint("ViewConstructor")
class DictationPanel(context: Context, theme: KeyboardTheme, host: PanelHost, private val d: DictationHost) : Panel(context, theme, host) {
    private val meta = label("", 10.5f).apply { setTextColor(theme.legendMuted) }
    private val middle = FrameLayout(context)
    private val wave = Wave(context, theme.accent)
    private val state = label("", 13f).apply { setTextColor(theme.legendMuted) }
    private val mic = MicButton(context, theme)
    private val lang = barKey("FR ▾", 1.3f) { d.dictationLanguages() }
    /** Diagnostic : une ligne par rôle (direct, parole, relecture), le moteur et ce qu'il fait. */
    private val diagView = label("", 10f).apply {
        // Taille fixe (dp, pas sp) : avec de grands caractères, quatre lignes déborderaient sous la barre.
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 9.5f)
        setTextColor(theme.legendMuted); typeface = android.graphics.Typeface.MONOSPACE; gravity = Gravity.START
        setPadding(dp(16f), 0, dp(16f), 0); visibility = GONE
    }
    private val diagLines = linkedMapOf("moteurs" to "", "direct" to "", "parole" to "", "relecture" to "")

    /** Le diagnostic s'affiche (réglage) : il prend la place de l'onde, au-dessus du micro. */
    private var diagOn = false
    fun showDiagnostic(on: Boolean) {
        diagOn = on
        diagView.visibility = if (on) VISIBLE else GONE
        wave.visibility = if (on) GONE else VISIBLE
    }

    fun diag(key: String, text: String) {
        if (key !in diagLines) return
        diagLines[key] = text
        diagView.text = diagLines.entries.filter { it.value.isNotEmpty() }.joinToString("\n") { (k, v) ->
            (when (k) { "moteurs" -> "moteurs   "; "direct" -> "direct    "; "parole" -> "parole    "; else -> "relecture " }) + v
        }
    }

    init {
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), 0, dp(14f), 0)
            addView(label(L("Dictée", "Dictation"), 15f, true).apply { gravity = Gravity.START }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(meta)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(40f)))
        addView(middle, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(bottomBar(
            barKey("ABC", 1.3f) { d.dictationBack() },
            lang,
            barKey(L("⌫ Mot", "⌫ Word"), 1.3f) { d.dictationDeleteWord() },
            barKey("⏎", 1.1f) { d.dictationEnter() }.apply { textSize = 20f },
        ))
        mic.setOnClickListener { d.dictationMic() }
    }

    fun setLanguage(code: String, name: String, live: Boolean) {
        lang.text = code.uppercase() + " ▾"
        meta.text = (name + if (live) L(" · en direct", " · live") else L(" · à chaque pause", " · at each pause")).uppercase()
    }

    /** Écoute (ou prête à écouter) : onde, micro, état. */
    fun showMic(listening: Boolean, text: String) {
        if (wave.parent == null || middle.getChildAt(0) !== wave.parent) {
            (wave.parent as? android.view.ViewGroup)?.removeAllViews()
            middle.removeAllViews()
            middle.addView(LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                addView(wave, LayoutParams(LayoutParams.MATCH_PARENT, dp(56f)).apply { }.also { wave.visibility = if (diagOn) GONE else VISIBLE })
                // Le diagnostic prend la place de l'onde (même hauteur au plus : il ne déborde pas sous la barre).
                (diagView.parent as? android.view.ViewGroup)?.removeView(diagView)
                addView(diagView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                val m = dp(if (diagOn) 52f else 64f)
                addView(mic, LayoutParams(m, m).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(2f) })
                addView(state, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(if (diagOn) 2f else 6f) })
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        mic.listening = listening
        if (!listening) wave.clear()
        state.text = text
    }

    fun peak(v: Float) = wave.push(v)

    /** Il manque quelque chose : explication et bouton. */
    fun showNeed(title: String, body: String, sizes: String?, action: String, onAction: () -> Unit) {
        middle.removeAllViews()
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = rounded(theme.key, 12f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            addView(label(title, 14.5f, true).apply { gravity = Gravity.START })
            addView(label(body, 13f).apply { gravity = Gravity.START; setPadding(0, dp(4f), 0, 0) })
            if (sizes != null) addView(label(sizes, 11f).apply { gravity = Gravity.START; setTextColor(theme.legendMuted); setPadding(0, dp(4f), 0, 0) })
        }
        val btn = label(action, 14.5f, true).apply {
            background = rounded(theme.accent, 10f)
            setTextColor(theme.accentInk)
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            setOnClickListener { onAction() }
        }
        middle.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(10f), 0, dp(10f), 0)
            addView(card)
            addView(btn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) })
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
    }

    /** Les crêtes récentes du micro, en barres centrées (comme Verbatim). */
    private class Wave(context: Context, private val color: Int) : View(context) {
        private val peaks = FloatArray(40)
        private var n = 0
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        private val r = RectF()
        fun push(v: Float) { peaks[n % peaks.size] = v; n++; invalidate() }
        fun clear() { peaks.fill(0f); n = 0; invalidate() }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val bw = 4f * d; val gap = 3f * d
            val count = peaks.size
            val total = count * bw + (count - 1) * gap
            var x = (width - total) / 2
            for (i in 0 until count) {
                val v = peaks[(n + i) % count]
                // Échelle en dB : −50 dB → rien, 0 dB → pleine hauteur.
                val db = if (v > 0f) 20f * kotlin.math.log10(v) else -60f
                val h = (((db + 50f) / 50f).coerceIn(0.06f, 1f)) * height
                r.set(x, (height - h) / 2, x + bw, (height + h) / 2)
                c.drawRoundRect(r, bw / 2, bw / 2, paint)
                x += bw + gap
            }
        }
    }

    private class MicButton(context: Context, private val theme: KeyboardTheme) : View(context) {
        var listening = false
            set(v) { field = v; invalidate() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val path: Path = Icons.mic
        init { isClickable = true; contentDescription = L("Micro", "Microphone") }
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            val d = resources.displayMetrics.density
            if (listening) { paint.color = theme.accentSoft; c.drawCircle(cx, cy, minOf(cx, cy), paint) }
            paint.color = if (listening) theme.accent else theme.keyMod
            c.drawCircle(cx, cy, minOf(cx, cy) - 6f * d, paint)
            val s = 26f * d / 24f
            stroke.color = if (listening) theme.accentInk else theme.legend
            stroke.strokeWidth = 1.8f
            c.save(); c.translate(cx - 12f * s, cy - 12f * s); c.scale(s, s); c.drawPath(path, stroke); c.restore()
        }
    }
}

/** Ce que le panneau Reformuler demande au clavier. */
interface RewriteHost {
    /** Un style ([key] = son nom), ou une consigne récente. */
    fun rewriteWith(key: String, instruction: String)
    fun rewriteConsigne()
    fun rewriteAgain()
    fun rewriteReplace()
    fun rewriteInsert()
    fun rewriteCopy()
    fun rewriteBack()
    /** L'onglet Demander. */
    fun rewriteToAsk()
}

/**
 * Reformuler : les styles (et les consignes récentes), la proposition au fil de l'eau, puis
 * Remplacer, Insérer ou Copier. Le champ de l'app n'est touché qu'au toucher de ces boutons.
 */
@SuppressLint("ViewConstructor")
class RewritePanel(
    context: Context, theme: KeyboardTheme, host: PanelHost, private val r: RewriteHost,
    styles: List<Pair<String, String>>, recent: List<String>,
) : Panel(context, theme, host) {
    private val meta = label("", 10.5f).apply { setTextColor(theme.legendMuted) }
    /** Deux rangées : les quatre premiers styles, puis le reste (Résumer, Consigne…, consignes récentes) qui défile. */
    private val chips = LinearLayout(context).apply { orientation = HORIZONTAL; setPadding(dp(8f), 0, dp(8f), 0) }
    private val chips2 = LinearLayout(context).apply { orientation = HORIZONTAL; setPadding(dp(8f), 0, dp(8f), 0) }
    private val scroll2 = android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(chips2) }
    private val chipViews = HashMap<String, TextView>()
    private val middle = FrameLayout(context)
    private val result = label("", 14.5f).apply { gravity = Gravity.START; setTextIsSelectable(false) }
    private val resultBox = android.widget.ScrollView(context)
    private val foot = label("", 10.5f).apply { setTextColor(theme.legendMuted); gravity = Gravity.START or Gravity.CENTER_VERTICAL }
    private val again = label(L("↺ Autre version", "↺ Another version"), 12f, true).apply { setTextColor(theme.accent); setPadding(dp(10f), 0, dp(4f), 0) }
    private val actions = listOf(
        barKey(L("Copier", "Copy"), 1.2f) { r.rewriteCopy() },
        barKey(L("Insérer", "Insert"), 1.2f) { r.rewriteInsert() },
        barKey(L("Remplacer", "Replace"), 1.6f, accent = true) { r.rewriteReplace() },
    )

    init {
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), 0, dp(14f), 0)
            addView(gemmaTabs(ask = false, otherOff = false) { r.rewriteToAsk() })
            addView(View(context), LayoutParams(0, 1, 1f))
            addView(meta)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(30f)))
        styles.forEach { (k, instr) -> chip(k, k) { r.rewriteWith(k, instr) } }
        chip(L("Consigne…", "Instruction…"), "") { r.rewriteConsigne() }
        recent.forEach { c -> chip(L("« ", "“") + c.take(22) + (if (c.length > 22) "…" else "") + L(" »", "”"), c) { r.rewriteWith(c, c) } }
        addView(chips, LayoutParams(LayoutParams.MATCH_PARENT, dp(36f)))
        addView(scroll2, LayoutParams(LayoutParams.MATCH_PARENT, dp(36f)))
        resultBox.addView(result)
        resultBox.background = rounded(theme.key, 12f)
        resultBox.setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
        middle.addView(resultBox, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(middle, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(dp(10f), dp(2f), dp(10f), 0) })
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), 0, dp(10f), 0)
            addView(foot, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            addView(again, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(26f)))
        again.setOnClickListener { r.rewriteAgain() }
        addView(bottomBar(barKey("ABC", 1f) { r.rewriteBack() }, *actions.toTypedArray()))
        showIdle()
    }

    /** Une pastille ; [key] : ce qui la désigne dans [select]. */
    private fun chip(text: String, key: String, onClick: () -> Unit) {
        val v = label(text, 13f).apply {
            setPadding(dp(12f), 0, dp(12f), 0)
            setOnClickListener { onClick() }
        }
        chipViews[key] = v
        val row = if (chips.childCount < 4) chips else chips2
        v.maxLines = 1
        if (row === chips) v.setPadding(dp(4f), 0, dp(4f), 0)
        row.addView(v, if (row === chips) LayoutParams(0, dp(30f), 1f).apply { setMargins(dp(3f), dp(3f), dp(3f), dp(3f)) }
            else LayoutParams(LayoutParams.WRAP_CONTENT, dp(30f)).apply { setMargins(dp(3f), dp(3f), dp(3f), dp(3f)) })
        select(null)
    }

    /** Le style choisi, en couleur (null : aucun). */
    fun select(key: String?) {
        for ((k, v) in chipViews) {
            val on = k == key
            v.background = if (on) rounded(theme.accent, 16f) else GradientDrawableStroke(theme.legendMuted, 16f * density)
            v.setTextColor(if (on) theme.accentInk else theme.legend)
            v.typeface = android.graphics.Typeface.create(font, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            if (on && v.parent === chips2) scroll2.post { scroll2.smoothScrollTo((v.left - dp(8f)).coerceAtLeast(0), 0) }
        }
    }

    fun setMeta(text: String) { meta.text = text.uppercase() }

    private fun enableActions(on: Boolean) {
        actions.forEach { it.isEnabled = on; it.alpha = if (on) 1f else 0.4f }
        again.isEnabled = on; again.alpha = if (on) 1f else 0.4f
    }

    /** Rien de choisi encore. */
    fun showIdle() {
        showResultBox()
        result.text = L("Choisissez un style. Le champ ne change qu'au toucher de « Remplacer ».", "Choose a style. The field only changes when you tap “Replace”.")
        result.setTextColor(theme.legendMuted)
        foot.text = ""
        enableActions(false)
        again.visibility = View.INVISIBLE
    }

    /** En attente (préparation de Gemma, ou lecture du texte). */
    fun showWaiting(text: String) {
        showResultBox()
        result.text = text
        result.setTextColor(theme.legendMuted)
        enableActions(false)
        again.visibility = View.INVISIBLE
    }

    /** La proposition, partielle puis complète ([footText] : unité et durée). */
    fun showResult(text: String, done: Boolean, footText: String) {
        showResultBox()
        result.text = if (done) text else "$text ▍"
        result.setTextColor(theme.legend)
        foot.text = footText
        enableActions(done && text.isNotBlank())
        again.visibility = if (done) View.VISIBLE else View.INVISIBLE
        if (!done) resultBox.post { resultBox.fullScroll(View.FOCUS_DOWN) }
    }

    fun showError(text: String) {
        showResultBox()
        result.text = text
        result.setTextColor(theme.legend)
        foot.text = ""
        enableActions(false)
        again.visibility = View.INVISIBLE
    }

    private fun showResultBox() {
        if (middle.getChildAt(0) !== resultBox) { middle.removeAllViews(); middle.addView(resultBox) }
        chips.alpha = 1f; chips2.alpha = 1f
    }

    /** Il manque Gemma : explication et bouton. */
    fun showNeed(title: String, body: String, sizes: String, action: String, onAction: () -> Unit) {
        middle.removeAllViews()
        chips.alpha = 0.4f; chips2.alpha = 0.4f
        enableActions(false)
        again.visibility = View.INVISIBLE
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = rounded(theme.key, 12f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            addView(label(title, 14.5f, true).apply { gravity = Gravity.START })
            addView(label(body, 13f).apply { gravity = Gravity.START; setPadding(0, dp(4f), 0, 0) })
            addView(label(sizes, 11f).apply { gravity = Gravity.START; setTextColor(theme.legendMuted); setPadding(0, dp(4f), 0, 0) })
        }
        val btn = label(action, 14.5f, true).apply {
            background = rounded(theme.accent, 10f)
            setTextColor(theme.accentInk)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            setOnClickListener { onAction() }
        }
        middle.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(card)
            addView(btn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) })
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    /** Pastille au contour fin (style non choisi). */
    private class GradientDrawableStroke(color: Int, radius: Float) : android.graphics.drawable.GradientDrawable() {
        init { setStroke(2, color); cornerRadius = radius }
    }
}

/** Ce que le panneau Demander demande au clavier. */
interface AskHost {
    fun askInsert()
    fun askCopy()
    fun askFollowUp()
    fun askBack()
    /** L'onglet Reformuler. */
    fun askToRewrite()
}

/**
 * Demander : l'échange avec Gemma (questions à droite, réponses à gauche, la dernière au fil de
 * l'eau), puis Insérer, Copier ou une question de suite. Rien n'est gardé à la fermeture.
 */
@SuppressLint("ViewConstructor")
class AskPanel(context: Context, theme: KeyboardTheme, host: PanelHost, private val a: AskHost, rewriteOff: Boolean) : Panel(context, theme, host) {
    private val tabs = gemmaTabs(ask = true, otherOff = rewriteOff) { a.askToRewrite() }
    private val meta = label("", 10.5f).apply { setTextColor(theme.legendMuted) }
    private val middle = FrameLayout(context)
    private val thread = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = android.widget.ScrollView(context).apply { addView(thread) }
    private val foot = label("", 10.5f).apply { setTextColor(theme.legendMuted) }
    private val actions = listOf(
        barKey(L("Copier", "Copy"), 1.2f) { a.askCopy() },
        barKey(L("Suite…", "Follow up…"), 1.2f) { a.askFollowUp() },
        barKey(L("Insérer", "Insert"), 1.5f, accent = true) { a.askInsert() },
    )
    private var last: TextView? = null

    init {
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), 0, dp(14f), 0)
            addView(tabs)
            addView(View(context), LayoutParams(0, 1, 1f))
            addView(meta)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(30f)))
        middle.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(middle, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(dp(10f), dp(2f), dp(10f), 0) })
        addView(foot, LayoutParams(LayoutParams.MATCH_PARENT, dp(24f)))
        addView(bottomBar(barKey("ABC", 1f) { a.askBack() }, *actions.toTypedArray()))
        enableActions(false)
    }

    /** Grisé tant qu'il n'y a rien à reformuler (le champ peut se remplir par « Insérer »). */
    fun setRewriteOff(off: Boolean) { tabs.getChildAt(0).alpha = if (off) 0.4f else 1f }

    fun setMeta(text: String) { meta.text = text.uppercase() }

    private fun enableActions(on: Boolean) = actions.forEach { it.isEnabled = on; it.alpha = if (on) 1f else 0.4f }

    /** Le texte joint, rappelé en tête (null : aucun). */
    fun setAttached(name: String?, text: String?) {
        if (name == null || text == null) return
        thread.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            background = rounded(theme.key, 10f)
            setPadding(dp(11f), dp(7f), dp(11f), dp(7f))
            addView(label(L("TEXTE JOINT · ", "ATTACHED TEXT · ") + name.uppercase(), 9.5f).apply { gravity = Gravity.START; setTextColor(theme.legendMuted); letterSpacing = 0.06f })
            addView(label(text, 12.5f).apply { gravity = Gravity.START; setTextColor(theme.legendMuted); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6f) })
    }

    /** Une question (à droite), et la place de sa réponse. */
    fun addQuestion(q: String) {
        last?.setTextColor(theme.legendMuted)
        thread.addView(label(q, 13f).apply {
            gravity = Gravity.START
            background = rounded(theme.accentSoft, 10f)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
        }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END; bottomMargin = dp(5f); marginStart = dp(40f) })
        val r = label("", 14.5f).apply {
            gravity = Gravity.START
            background = rounded(theme.key, 10f)
            setPadding(dp(11f), dp(8f), dp(11f), dp(8f))
        }
        thread.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6f) })
        last = r
        enableActions(false)
        bottom()
    }

    fun showWaiting(text: String) {
        last?.apply { this.text = text; setTextColor(theme.legendMuted) }
        enableActions(false)
    }

    /** La réponse, partielle puis complète ([footText] : unité et durée). */
    fun showAnswer(text: String, done: Boolean, footText: String) {
        last?.apply { this.text = if (done) text else "$text ▍"; setTextColor(theme.legend) }
        foot.text = footText
        enableActions(done && text.isNotBlank())
        bottom()
    }

    fun showError(text: String) {
        val v = last ?: label("", 13f).also { thread.addView(it); last = it }
        v.text = text; v.setTextColor(theme.legend)
        enableActions(false)
        actions[1].isEnabled = true; actions[1].alpha = 1f
    }

    private fun bottom() = scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }

    /** Il manque Gemma : explication et bouton. */
    fun showNeed(title: String, body: String, sizes: String, action: String, onAction: () -> Unit) {
        middle.removeAllViews()
        enableActions(false)
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = rounded(theme.key, 12f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            addView(label(title, 14.5f, true).apply { gravity = Gravity.START })
            addView(label(body, 13f).apply { gravity = Gravity.START; setPadding(0, dp(4f), 0, 0) })
            addView(label(sizes, 11f).apply { gravity = Gravity.START; setTextColor(theme.legendMuted); setPadding(0, dp(4f), 0, 0) })
        }
        val btn = label(action, 14.5f, true).apply {
            background = rounded(theme.accent, 10f)
            setTextColor(theme.accentInk)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            setOnClickListener { onAction() }
        }
        middle.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(card)
            addView(btn, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) })
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }
}
