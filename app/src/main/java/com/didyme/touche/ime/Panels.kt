package com.didyme.touche.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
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
    fun startEmojiSearch()
    fun openGifs()
    fun openEmojiPanel()
    fun pasteClip(text: String)
    fun pinClip(text: String)
    fun clearClips()
    fun sendGif(g: MyGif)
    fun manageGifs()
    fun thumbnail(g: MyGif): Bitmap?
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
) : Panel(context, theme, host) {

    private var group = 0          // 0 = récents
    private var items: List<String> = emptyList()
    private val tabs = ArrayList<TextView>()
    private val grid = GridView(context)

    // Déclaré avant init, qui s'en sert.
    private val adapter: BaseAdapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val t = (convert as? TextView) ?: TextView(context).apply {
                textSize = 26f
                gravity = Gravity.CENTER
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f))
                setOnClickListener { host.commitEmoji(tag as String) }
            }
            t.text = items[p]
            t.tag = items[p]
            return t
        }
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
            barKey("Rechercher", 4f) { host.startEmojiSearch() },
            barKey("Mes GIF", 2f) { host.openGifs() },
            barKey("⌫", 1.5f) { host.panelDelete() },
        ))
        select(if (recents().isEmpty()) 1 else 0)
    }

    fun select(g: Int) {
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
            addView(label("Presse-papiers", 15f, true).apply { gravity = Gravity.START }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(label("Tout effacer", 13f).apply {
                setTextColor(theme.accent)
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                setOnClickListener { host.clearClips() }
            })
        }
        addView(head, LayoutParams(LayoutParams.MATCH_PARENT, dp(40f)))
        if (clips.isEmpty()) {
            addView(label("Copiez un texte : il apparaîtra ici pendant une heure.\nAppui long pour l'épingler et le garder.", 14f).apply {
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

/** « Mes GIF » : mots clés en pastilles, grille de vignettes ; toucher envoie. */
@SuppressLint("ViewConstructor")
class GifPanel(
    context: Context, theme: KeyboardTheme, host: PanelHost,
    private val all: List<MyGif>, keywords: List<String>, private val filter: (String?) -> List<MyGif>,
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
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(84f))
                background = rounded(theme.key, 10f)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, o: Outline) = o.setRoundRect(0, 0, view.width, view.height, 10 * density)
                }
                addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                addView(label("", 10f).apply {
                    setTextColor(0xFFFFFFFF.toInt())
                    setShadowLayer(3f, 0f, 1f, 0xAA000000.toInt())
                    gravity = Gravity.START or Gravity.BOTTOM
                    setPadding(dp(6f), 0, dp(6f), dp(4f))
                }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
            (v.getChildAt(0) as ImageView).setImageBitmap(host.thumbnail(g))
            (v.getChildAt(1) as TextView).text = g.keywords.joinToString(" · ")
            v.setOnClickListener { host.sendGif(g) }
            return v
        }
    }

    init {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; setPadding(dp(6f), dp(6f), dp(6f), dp(6f)) }
        (listOf<String?>(null) + keywords.take(20)).forEach { k ->
            val chip = label(k ?: "Tous", 13f).apply {
                setPadding(dp(12f), 0, dp(12f), 0)
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { marginEnd = dp(6f) }
                setOnClickListener { choose(k, this) }
            }
            chips += chip
            row.addView(chip)
        }
        addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(44f)))
        if (all.isEmpty()) {
            addView(label("Aucun GIF pour l'instant.\nDepuis n'importe quelle app : Partager → Touche.", 14f).apply {
                setTextColor(theme.legendMuted)
            }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            grid.numColumns = 3
            grid.horizontalSpacing = dp(5f)
            grid.verticalSpacing = dp(5f)
            grid.setPadding(dp(6f), 0, dp(6f), 0)
            grid.selector = rounded(0)
            grid.adapter = adapter
            addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        addView(bottomBar(
            barKey("ABC", 1.5f) { host.panelBack() },
            barKey("Emoji", 2f) { host.openEmojiPanel() },
            barKey("Gérer mes GIF", 4f) { host.manageGifs() },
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
