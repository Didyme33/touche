package com.didyme.touche.ime

import com.didyme.touche.L
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.didyme.touche.R
import com.didyme.touche.clip.Clip
import com.didyme.touche.emoji.Emoji
import com.didyme.touche.emoji.Emojis
import com.didyme.touche.gif.MyGif

/** Ce que les panneaux demandent au clavier. */
interface PanelHost {
    fun panelBack()
    fun panelDelete()
    fun commitEmoji(text: String)
    /** Retient la couleur de peau choisie pour [base] (la [variant], ou [base] lui-même). */
    fun setTone(base: String, variant: String)
    fun startEmojiSearch()
    fun openGifs()
    fun openEmojiPanel()
    fun pasteClip(text: String)
    fun pinClip(text: String)
    fun clearClips()
    fun sendGif(g: MyGif)
    fun manageGifs()
    fun openStickers()
    fun sendSticker(g: MyGif)
    fun manageStickers()
    fun thumbnail(g: MyGif): Bitmap?
    fun openKlipy()
}

/** Briques communes : couleurs du thème, police, barre du bas. */
abstract class Panel(context: Context, protected val theme: KeyboardTheme, protected val host: PanelHost) :
    LinearLayout(context) {
    protected val density = resources.displayMetrics.density
    protected val font: Typeface = resources.getFont(R.font.atkinson_next)
    protected fun dp(v: Float) = (v * density).toInt()

    init {
        orientation = VERTICAL
        setBackgroundColor(theme.background)
    }

    protected fun rounded(color: Int, radius: Float = 8f) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius * density
    }

    protected fun label(text: String, sp: Float = 14f, bold: Boolean = false) = TextView(context).apply {
        this.text = text
        textSize = sp
        typeface = Typeface.create(font, if (bold) Typeface.BOLD else Typeface.NORMAL)
        setTextColor(theme.legend)
        gravity = Gravity.CENTER
    }

    /** Une touche de la barre du bas (ABC, ⌫…), au style des touches de fonction. */
    protected fun barKey(text: String, weight: Float, accent: Boolean = false, onClick: () -> Unit) =
        label(text, 14f, accent).apply {
            background = rounded(if (accent) theme.accent else theme.keyMod)
            if (accent) setTextColor(theme.accentInk)
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, weight).apply { setMargins(dp(3f), 0, dp(3f), 0) }
            setOnClickListener { onClick() }
            isHapticFeedbackEnabled = true
        }

    /** Les onglets « Mes GIF | Klipy » : deux sources jamais mêlées (règle de Klipy). */
    protected fun gifTabs(klipy: Boolean) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        background = rounded(theme.key, 9f)
        setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
        listOf(L("Mes GIF", "My GIFs") to false, "Klipy" to true).forEach { (name, isKlipy) ->
            val on = isKlipy == klipy
            addView(label(name, 13f, on).apply {
                setPadding(dp(10f), 0, dp(10f), 0)
                background = if (on) rounded(theme.accentSoft, 7f) else null
                setTextColor(if (on) theme.accent else theme.legendMuted)
                if (!on) setOnClickListener { if (isKlipy) host.openKlipy() else host.openGifs() }
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
    }

    /** La ligne de tête des GIF : les onglets à gauche, [rest] (recherche ou mots clés) à droite. */
    protected fun gifHeader(klipy: Boolean, rest: View) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
        addView(gifTabs(klipy), LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { marginEnd = dp(6f) })
        addView(rest, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(50f))
    }

    /** Les onglets « Reformuler | Demander » en tête des deux panneaux de Gemma ; [onOther] : l'onglet d'en face. */
    protected fun gemmaTabs(ask: Boolean, otherOff: Boolean, onOther: () -> Unit) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        background = rounded(theme.key, 14f)
        setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
        listOf(L("Reformuler", "Rewrite") to false, L("Demander", "Ask") to true).forEach { (name, isAsk) ->
            val on = isAsk == ask
            addView(label(name, 12.5f, on).apply {
                setPadding(dp(11f), 0, dp(11f), 0)
                background = if (on) rounded(theme.accent, 12f) else null
                setTextColor(if (on) theme.accentInk else theme.legendMuted)
                if (!on) { alpha = if (otherOff) 0.4f else 1f; setOnClickListener { onOther() } }
            }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(24f)))
        }
    }

    protected fun bottomBar(vararg keys: View) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        setPadding(dp(3f), dp(6f), dp(3f), dp(6f))
        keys.forEach { addView(it) }
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(52f))
    }
}

/** Les emoji : catégories, grille, récents ; recherche en français dans la barre. */
@SuppressLint("ViewConstructor")
class EmojiPanel(
    context: Context, theme: KeyboardTheme, host: PanelHost,
    private val emojis: Emojis, private val recents: () -> List<String>,
    /** L'emoji de base dans la couleur de peau retenue. */
    private val toned: (String) -> String,
) : Panel(context, theme, host) {

    private var group = 0          // 0 = récents
    private var items: List<String> = emptyList()
    private val tabs = ArrayList<TextView>()
    private val grid = GridView(context)
    private var popup: PopupWindow? = null

    /** Une case : l'emoji, et un petit coin si d'autres couleurs de peau existent. */
    private inner class Cell : TextView(context) {
        var hasTones = false
        private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.legendMuted }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!hasTones) return
            val s = 5 * density
            val r = width / 2f + 17 * density
            val b = height / 2f + 17 * density
            path.rewind()
            path.moveTo(r, b - s); path.lineTo(r, b); path.lineTo(r - s, b); path.close()
            canvas.drawPath(path, mark)
        }
    }

    // Déclaré avant init, qui s'en sert.
    private val adapter: BaseAdapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val t = (convert as? Cell) ?: Cell().apply {
                textSize = 26f
                gravity = Gravity.CENTER
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f))
                setOnClickListener { host.commitEmoji(text.toString()) }
                setOnLongClickListener { v -> showTones(v as Cell) }
            }
            val base = emojis.baseOf(items[p])
            t.text = if (group == 0) items[p] else toned(base)
            t.tag = base
            t.hasTones = emojis.tones(base).isNotEmpty()
            return t
        }
    }

    /** Appui long : les couleurs de peau au-dessus de l'emoji (au-dessous s'il est en haut). */
    private fun showTones(cell: Cell): Boolean {
        val base = cell.tag as String
        val tones = emojis.tones(base)
        if (tones.isEmpty()) return false
        popup?.dismiss()
        val size = dp(46f)
        val pad = dp(4f)
        val current = cell.text.toString()
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(pad, pad, pad, pad)
            background = rounded(theme.keyMod, 14f)
            elevation = 6 * density
        }
        for (v in listOf(base) + tones) {
            row.addView(TextView(context).apply {
                text = v
                textSize = 26f
                gravity = Gravity.CENTER
                if (v == current) background = rounded(theme.accentSoft, 10f)
                setOnClickListener {
                    popup?.dismiss()
                    host.setTone(base, v)
                    host.commitEmoji(v)
                    if (group != 0) adapter.notifyDataSetChanged()
                }
            }, LayoutParams(size, size))
        }
        val w = size * 6 + 2 * pad
        val h = size + 2 * pad
        val cellAt = IntArray(2).also { cell.getLocationInWindow(it) }
        val panelAt = IntArray(2).also { getLocationInWindow(it) }
        val x = (cellAt[0] + cell.width / 2 - w / 2).coerceIn(panelAt[0] + pad, panelAt[0] + width - w - pad)
        val above = cellAt[1] - h - pad
        val y = if (above >= panelAt[1]) above else cellAt[1] + cell.height + pad
        popup = PopupWindow(row, w, h, false).apply {
            isOutsideTouchable = true
            isClippingEnabled = false
            elevation = 6 * density
            showAtLocation(this@EmojiPanel, Gravity.NO_GRAVITY, x, y)
        }
        cell.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        return true
    }

    override fun onDetachedFromWindow() {
        popup?.dismiss()
        popup = null
        super.onDetachedFromWindow()
    }

    init {
        val bar = LinearLayout(context).apply { orientation = HORIZONTAL }
        val icons = listOf(0x1F552) + Emojis.GROUP_ICONS.toList()
        icons.forEachIndexed { i, cp ->
            val t = label(String(Character.toChars(cp)), 18f).apply {
                layoutParams = LayoutParams(0, dp(40f), 1f)
                setOnClickListener { select(i) }
            }
            tabs += t
            bar.addView(t)
        }
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(40f)))
        grid.numColumns = 8
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.adapter = adapter
        grid.isVerticalScrollBarEnabled = false
        grid.selector = rounded(0)
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(bottomBar(
            barKey("ABC", 1.5f) { host.panelBack() },
            barKey(L("Rechercher", "Search"), 3f) { host.startEmojiSearch() },
            barKey("Stickers", 2f) { host.openStickers() },
            barKey(L("Mes GIF", "My GIFs"), 2f) { host.openGifs() },
            barKey("⌫", 1.5f) { host.panelDelete() },
        ))
        select(if (recents().isEmpty()) 1 else 0)
    }

    fun select(g: Int) {
        popup?.dismiss()
        group = g
        items = if (g == 0) recents() else emojis.group(g).map { it.text }
        tabs.forEachIndexed { i, t -> t.background = if (i == g) rounded(theme.accentSoft, 10f) else null }
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
    }

}

/** L'historique du presse-papiers : toucher colle, appui long épingle. */
@SuppressLint("ViewConstructor")
class ClipPanel(context: Context, theme: KeyboardTheme, host: PanelHost, clips: List<Clip>) : Panel(context, theme, host) {
    init {
        val head = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(12f), 0, dp(6f), 0)
            gravity = Gravity.CENTER_VERTICAL
            addView(label(L("Presse-papiers", "Clipboard"), 15f, true).apply { gravity = Gravity.START }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(label(L("Tout effacer", "Clear all"), 13f).apply {
                setTextColor(theme.accent)
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                setOnClickListener { host.clearClips() }
            })
        }
        addView(head, LayoutParams(LayoutParams.MATCH_PARENT, dp(40f)))
        if (clips.isEmpty()) {
            addView(label(L("Copiez un texte : il apparaîtra ici pendant une heure.\nAppui long pour l'épingler et le garder.", "Copy some text: it will appear here for an hour.\nLong-press to pin it and keep it."), 14f).apply {
                setTextColor(theme.legendMuted)
            }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            val grid = GridView(context)
            grid.numColumns = 2
            grid.horizontalSpacing = dp(6f)
            grid.verticalSpacing = dp(6f)
            grid.setPadding(dp(6f), 0, dp(6f), 0)
            grid.selector = rounded(0)
            grid.adapter = object : BaseAdapter() {
                override fun getCount() = clips.size
                override fun getItem(p: Int) = clips[p]
                override fun getItemId(p: Int) = p.toLong()
                override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
                    val c = clips[p]
                    return label((if (c.pinned) "📌 " else "") + c.text.trim(), 13f).apply {
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        maxLines = 3
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                        background = rounded(theme.key, 10f)
                        minHeight = dp(64f)
                        setOnClickListener { host.pasteClip(c.text) }
                        setOnLongClickListener { host.pinClip(c.text); true }
                    }
                }
            }
            addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        addView(bottomBar(barKey("ABC", 1.5f) { host.panelBack() }, View(context).apply {
            layoutParams = LayoutParams(0, 1, 6f)
        }))
    }
}

/**
 * « Mes GIF » : mots clés en pastilles, grille de vignettes ; toucher envoie. Sert aussi à
 * « Mes stickers » ([stickers]) : quatre par ligne, image entière, sans légende.
 */
@SuppressLint("ViewConstructor")
class GifPanel(
    context: Context, theme: KeyboardTheme, host: PanelHost,
    private val all: List<MyGif>, keywords: List<String>, private val stickers: Boolean = false,
    private val filter: (String?) -> List<MyGif>,
) : Panel(context, theme, host) {
    private var shown = all
    private val chips = ArrayList<TextView>()
    private val grid = GridView(context)

    // Déclaré avant init, qui s'en sert.
    private val adapter: BaseAdapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(p: Int) = shown[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val g = shown[p]
            val v = (convert as? FrameLayout) ?: FrameLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (stickers) 80f else 84f))
                background = rounded(theme.key, 10f).apply { if (stickers) alpha = 120 }
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, o: Outline) = o.setRoundRect(0, 0, view.width, view.height, 10 * density)
                }
                addView(ImageView(context).apply {
                    scaleType = if (stickers) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
                    if (stickers) setPadding(dp(5f), dp(5f), dp(5f), dp(5f))
                }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                addView(label("", 10f).apply {
                    setTextColor(0xFFFFFFFF.toInt())
                    setShadowLayer(3f, 0f, 1f, 0xAA000000.toInt())
                    gravity = Gravity.START or Gravity.BOTTOM
                    setPadding(dp(6f), 0, dp(6f), dp(4f))
                }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
            (v.getChildAt(0) as ImageView).setImageBitmap(host.thumbnail(g))
            (v.getChildAt(1) as TextView).text = if (stickers) "" else g.keywords.joinToString(" · ")
            v.contentDescription = g.keywords.joinToString(", ")
            v.setOnClickListener { if (stickers) host.sendSticker(g) else host.sendGif(g) }
            return v
        }
    }

    init {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; setPadding(if (stickers) dp(6f) else 0, dp(6f), dp(6f), dp(6f)) }
        (listOf<String?>(null) + keywords.take(20)).forEach { k ->
            val chip = label(k ?: L("Tous", "All"), 13f).apply {
                setPadding(dp(12f), 0, dp(12f), 0)
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { marginEnd = dp(6f) }
                setOnClickListener { choose(k, this) }
            }
            chips += chip
            row.addView(chip)
        }
        val chipsView = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        if (stickers) addView(chipsView, LayoutParams(LayoutParams.MATCH_PARENT, dp(44f)))
        else {
            row.setPadding(0, 0, 0, 0)
            addView(gifHeader(klipy = false, chipsView))
        }
        if (all.isEmpty()) {
            addView(label((if (stickers) L("Aucun sticker pour l'instant.", "No stickers yet.") else L("Aucun GIF pour l'instant.", "No GIFs yet.")) +
                L("\nDepuis n'importe quelle app : Partager → Ajouter à Touche.", "\nFrom any app: Share → Add to Touche."), 14f).apply {
                setTextColor(theme.legendMuted)
            }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            grid.numColumns = if (stickers) 4 else 3
            grid.horizontalSpacing = dp(5f)
            grid.verticalSpacing = dp(5f)
            grid.setPadding(dp(6f), 0, dp(6f), 0)
            grid.selector = rounded(0)
            grid.adapter = adapter
            addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        addView(if (stickers) bottomBar(
            barKey("ABC", 1.5f) { host.panelBack() },
            barKey("Emoji", 2f) { host.openEmojiPanel() },
            barKey(L("Mes GIF", "My GIFs"), 2f) { host.openGifs() },
            barKey(L("Gérer", "Manage"), 2.5f) { host.manageStickers() },
        ) else bottomBar(
            barKey("ABC", 1.5f) { host.panelBack() },
            barKey("Emoji", 2f) { host.openEmojiPanel() },
            barKey(L("Gérer mes GIF", "Manage my GIFs"), 4f) { host.manageGifs() },
        ))
        chips.firstOrNull()?.let { choose(null, it) }
    }

    fun invalidateViews() = grid.invalidateViews()

    private fun choose(k: String?, chip: TextView) {
        shown = filter(k)
        chips.forEach {
            val on = it === chip
            it.background = rounded(if (on) theme.accent else theme.key, 99f)
            it.setTextColor(if (on) theme.accentInk else theme.legend)
        }
        adapter.notifyDataSetChanged()
    }

}
