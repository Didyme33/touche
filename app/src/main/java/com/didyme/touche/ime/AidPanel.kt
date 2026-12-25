package com.didyme.touche.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.didyme.touche.L

/** Ce que l'Aide IA demande au clavier. */
interface AidHost {
    fun aidAction(a: Aid.Action)
    fun aidStart(s: Aid.Start)
    /** « Changer » : les textes que l'on peut prendre. */
    fun aidChange()
    fun aidTake(s: Aid.Source)
    /** Le champ libre, au clavier ou à la voix. */
    fun aidWrite(dictate: Boolean)
    fun aidRetouch(r: Aid.Retouch)
    /** Le bouton principal : remplacer son texte, ou écrire dans le champ. */
    fun aidApply()
    fun aidCopy()
}

/**
 * L'Aide IA, à la place des touches ; son titre et sa croix sont dans la barre du clavier. Trois écrans : quoi
 * faire (d'un texte, ou sans texte), quel texte prendre, et la réponse. Le champ de l'app ne change qu'au
 * toucher du bouton principal. [compact] : peu de hauteur (écran couché), tout défile d'un bloc.
 */
@SuppressLint("ViewConstructor")
class AidPanel(context: Context, theme: KeyboardTheme, host: PanelHost, private val a: AidHost, private val mic: Boolean, private val compact: Boolean) : Panel(context, theme, host) {
    private val column = LinearLayout(context).apply { orientation = VERTICAL }
    /** Sous la partie qui défile : boutons, champ libre, mention. */
    private val fixed = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(if (compact) LinearLayout(context).apply { orientation = VERTICAL; addView(column); addView(fixed) } else column)
    }
    private var last: TextView? = null
    private var buttons: List<View> = emptyList()
    private var foot: TextView? = null
    private var ask: View? = null

    init {
        setPadding(dp(12f), dp(2f), dp(12f), dp(8f))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        if (!compact) addView(fixed, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun clear() { column.removeAllViews(); fixed.removeAllViews(); last = null; buttons = emptyList(); foot = null; scroll.scrollTo(0, 0) }

    private fun row(gap: Float = 0f) = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(gap) }

    private fun text(t: CharSequence, sp: Float, bold: Boolean = false, color: Int = theme.legend) =
        label(t.toString(), sp, bold).apply { gravity = Gravity.START; setTextColor(color) }

    /** Un bouton à pictogramme. */
    private fun button(icon: Path, t: String, onClick: () -> Unit) = text(t, 14.5f).apply {
        background = rounded(theme.key, 14f)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(48f)
        setPadding(dp(12f), dp(4f), dp(8f), dp(4f))
        compoundDrawablePadding = dp(10f)
        setCompoundDrawablesRelativeWithIntrinsicBounds(PathDrawable(icon, theme.accent, dp(20f)), null, null, null)
        setOnClickListener { onClick() }
    }

    /** Quoi faire de ce texte : la carte du texte ([who], [text]), puis les actions, deux par rangée. */
    fun showText(who: String, text: String, tooLong: String?, actions: List<Pair<Aid.Action, String>>, hint: String) {
        clear()
        column.addView(card(who, text) { a.aidChange() }, row())
        if (tooLong != null) column.addView(text(tooLong, 14.5f).apply { setPadding(dp(4f), dp(12f), dp(4f), 0) }, row())
        else actions.chunked(2).forEach { two ->
            column.addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                two.forEachIndexed { i, (act, name) ->
                    addView(button(act.icon, name) { a.aidAction(act) }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = dp(8f) })
                }
            }, row(8f))
        }
        if (tooLong == null) field(hint)
        mention(false)
    }

    /** Sans texte : trois exemples ; [offer] : prendre quand même un texte (null : il n'y en a pas). */
    fun showStarts(offer: String?) {
        clear()
        Aid.Start.entries.forEachIndexed { i, s ->
            column.addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(theme.key, 14f)
                minimumHeight = dp(56f)
                setPadding(dp(14f), dp(6f), dp(12f), dp(6f))
                addView(View(context).apply { background = PathDrawable(s.icon, theme.accent, dp(22f)) }, LayoutParams(dp(22f), dp(22f)))
                addView(LinearLayout(context).apply {
                    orientation = VERTICAL
                    addView(text(s.label, 15.5f, true))
                    addView(text(s.example, 13.5f, color = theme.legendMuted))
                }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14f) })
                contentDescription = s.label
                setOnClickListener { a.aidStart(s) }
            }, row(if (i == 0) 0f else 8f))
        }
        field(L("Ou demandez autre chose…", "Or ask something else…"))
        if (offer != null) fixed.addView(link(offer) { a.aidChange() }.apply { gravity = Gravity.CENTER }, row())
        else fixed.addView(text(L("Pour travailler un texte, copiez-le ou sélectionnez-le avant d'ouvrir l'aide.", "To work on a text, copy or select it before opening this help."), 13f, color = theme.legendMuted)
            .apply { gravity = Gravity.CENTER; setPadding(0, dp(8f), 0, 0) }, row())
    }

    /** « Changer » : un texte par ligne. */
    fun showChoices(items: List<Triple<Aid.Source, String, String>>, current: Aid.Source) {
        clear()
        items.forEachIndexed { i, (s, name, text) ->
            column.addView(LinearLayout(context).apply {
                orientation = VERTICAL
                background = rounded(if (s == current) theme.accentSoft else theme.key, 14f)
                minimumHeight = dp(52f)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
                addView(text(name, 14f, true, if (s == current) theme.accent else theme.legend))
                addView(text(text, 14f, color = theme.legendMuted).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                setOnClickListener { a.aidTake(s) }
            }, row(if (i == 0) 0f else 8f))
        }
    }

    /**
     * La réponse. [earlier] : les demandes et réponses d'avant, en gris ; [request] : la demande de cette
     * réponse, si ce n'est pas la première ; [apply] : le nom du bouton principal.
     */
    fun showAnswer(earlier: List<Pair<String?, String>>, request: String?, apply: String, hint: String) {
        clear()
        earlier.forEach { (q, r) ->
            if (q != null) bubble(q)
            column.addView(answerBox(r).apply { setTextColor(theme.legendMuted) }, row(if (column.childCount == 0) 0f else 6f))
        }
        if (request != null) bubble(request)
        last = answerBox("").also { column.addView(it, row(if (column.childCount == 0) 0f else 6f)) }
        val main = label(apply, 15f, true).apply {
            background = rounded(theme.accent, 14f); setTextColor(theme.accentInk); setOnClickListener { a.aidApply() }
            setAutoSizeTextTypeUniformWithConfiguration(11, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP); maxLines = 1; setPadding(dp(8f), 0, dp(8f), 0)
        }
        val copy = label(L("Copier", "Copy"), 14.5f, true).apply {
            background = rounded(theme.keyMod, 14f); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14f), 0, dp(14f), 0); compoundDrawablePadding = dp(8f)
            setCompoundDrawablesRelativeWithIntrinsicBounds(PathDrawable(Icons.copy, theme.legend, dp(18f)), null, null, null)
            setOnClickListener { a.aidCopy(); (it as TextView).text = L("Copié", "Copied") }
        }
        fixed.addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(main, LayoutParams(0, dp(50f), 1f))
            addView(copy, LayoutParams(LayoutParams.WRAP_CONTENT, dp(50f)).apply { marginStart = dp(8f) })
        }, row(8f))
        fixed.addView(text(L("Pas tout à fait ça ?", "Not quite right?"), 13.5f, color = theme.legendMuted).apply { setPadding(dp(4f), dp(8f), 0, dp(6f)) }, row())
        val chips = Aid.Retouch.entries.map { r ->
            label(r.label, 13.5f).apply {
                background = outline(20f); setPadding(dp(13f), 0, dp(13f), 0)
                if (r == Aid.Retouch.AGAIN) { compoundDrawablePadding = dp(6f); setCompoundDrawablesRelativeWithIntrinsicBounds(PathDrawable(Icons.again, theme.legend, dp(16f)), null, null, null) }
                setOnClickListener { a.aidRetouch(r) }
            }
        }
        fixed.addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            chips.forEachIndexed { i, v -> addView(v, LayoutParams(LayoutParams.WRAP_CONTENT, dp(40f)).apply { if (i > 0) marginStart = dp(8f) }) }
        }, row())
        field(hint)
        mention(false)
        buttons = listOf<View>(main, copy) + chips
        enable(false)
    }

    /** La réponse en attente, ou une erreur ; les boutons attendent. */
    fun showWaiting(t: String) { last?.apply { text = t; setTextColor(theme.legendMuted) }; enable(false) }

    fun showError(t: String) { last?.apply { text = t; setTextColor(theme.legend) }; enable(false); askable(true) }

    /** La réponse, partielle puis complète ; [chip] : par le Tensor G6. */
    fun showResult(t: String, done: Boolean, chip: Boolean) {
        last?.apply { text = if (done) t else "$t ▍"; setTextColor(theme.legend) }
        if (done) { enable(t.isNotBlank()); foot?.text = mentionText(chip) }
        // On suit le texte qui s'écrit ; fini, on revient au début de la réponse si elle dépasse.
        scroll.post { if (!done) { if (!compact) scroll.fullScroll(View.FOCUS_DOWN) } else last?.let { scroll.scrollTo(0, it.top) } }
    }

    /** Il manque Gemma : à quoi il sert, et le bouton. */
    fun showNeed(title: String, body: String, sizes: String, action: String, onAction: () -> Unit) {
        clear()
        column.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            background = rounded(theme.key, 14f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            addView(text(L("Corriger, réécrire, traduire, résumer, répondre : un modèle s'en charge sur le téléphone, sans Internet.",
                "Fixing, rewriting, translating, summarizing, answering: a model does it on the phone, without Internet."), 14.5f))
            addView(text(title, 14.5f, true).apply { setPadding(0, dp(10f), 0, 0) })
            addView(text(body, 13.5f).apply { setPadding(0, dp(3f), 0, 0) })
            addView(text(sizes, 13f, color = theme.legendMuted).apply { setPadding(0, dp(4f), 0, 0) })
        }, row())
        fixed.addView(label(action, 15f, true).apply {
            background = rounded(theme.accent, 14f); setTextColor(theme.accentInk); minHeight = dp(50f); setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            setOnClickListener { onAction() }
        }, row(8f))
    }

    private fun enable(on: Boolean) { buttons.forEach { it.isEnabled = on; it.alpha = if (on) 1f else 0.4f }; askable(on) }

    /** Le champ libre attend la fin de la réponse. */
    private fun askable(on: Boolean) { ask?.alpha = if (on) 1f else 0.4f }

    private fun card(who: String, t: String, onChange: () -> Unit) = LinearLayout(context).apply {
        orientation = VERTICAL
        background = rounded(theme.accentSoft, 14f)
        setPadding(dp(14f), 0, dp(4f), dp(10f))
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text(who, 13.5f, true, theme.accent), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(link(L("Changer", "Change"), onChange).apply { setPadding(dp(12f), 0, dp(10f), 0) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(38f)))
        })
        addView(text(t, 14.5f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, 0, dp(10f), 0) })
    }

    private fun link(t: String, onClick: () -> Unit) = text(t, 14f, true, theme.accent).apply {
        gravity = Gravity.CENTER_VERTICAL; minHeight = dp(38f); setOnClickListener { onClick() }
    }

    private fun bubble(q: String) = column.addView(text(q, 13.5f).apply {
        background = rounded(theme.accentSoft, 12f)
        setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
    }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END; topMargin = dp(8f); marginStart = dp(48f) })

    private fun answerBox(t: String) = text(t, 15.5f).apply {
        background = rounded(theme.key, 14f)
        setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
    }

    /** Le champ libre : un toucher ouvre le bandeau, où l'on écrit avec les touches. */
    private fun field(hint: String) = fixed.addView(LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = outline(25f)
        addView(text(hint, 15.5f, color = theme.legendMuted).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18f), 0, 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setOnClickListener { a.aidWrite(false) }
        }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        if (mic) addView(View(context).apply {
            background = android.graphics.drawable.InsetDrawable(PathDrawable(Icons.mic, theme.accent, dp(22f)), dp(13f))
            contentDescription = L("Dicter la demande", "Dictate the request")
            setOnClickListener { a.aidWrite(true) }
        }, LayoutParams(dp(48f), dp(48f)))
    }.also { ask = it }, LayoutParams(LayoutParams.MATCH_PARENT, dp(50f)).apply { topMargin = dp(10f) })

    private fun mentionText(chip: Boolean) = if (chip) L("Gemma, sur le Tensor G6, hors ligne. Il peut se tromper.", "Gemma, on the Tensor G6, offline. It can be wrong.")
        else L("Gemma, sur le téléphone, hors ligne. Il peut se tromper.", "Gemma, on the phone, offline. It can be wrong.")

    private fun mention(chip: Boolean) {
        foot = text(mentionText(chip), 12.5f, color = theme.legendMuted).apply { gravity = Gravity.CENTER; setPadding(0, dp(8f), 0, 0) }
        fixed.addView(foot, row())
    }

    private fun outline(radius: Float) = GradientDrawable().apply { setStroke(dp(1f).coerceAtLeast(1), theme.legendMuted); cornerRadius = radius * density }

    /** Un pictogramme de [Icons] (24 × 24, au trait) à la taille voulue. */
    private class PathDrawable(private val path: Path, color: Int, private val size: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; this.color = color }
        override fun getIntrinsicWidth() = size
        override fun getIntrinsicHeight() = size
        override fun draw(c: Canvas) {
            val s = minOf(bounds.width(), bounds.height()) / 24f
            c.save(); c.translate(bounds.left.toFloat(), bounds.top.toFloat()); c.scale(s, s); c.drawPath(path, paint); c.restore()
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(f: ColorFilter?) { paint.colorFilter = f }
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
