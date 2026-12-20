package com.didyme.touche.ime

import com.didyme.touche.L
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Outline
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.didyme.touche.gif.KlipyClient

/** Ce que l'onglet Klipy demande au clavier. */
interface KlipyHost {
    fun klipySearch()
    fun klipyMore()
    fun klipySend(item: KlipyClient.Item)
    fun klipyThumb(item: KlipyClient.Item): Drawable?
    fun klipyOpenApp()
}

/**
 * L'onglet Klipy : « Search KLIPY » (texte imposé par Klipy), puis les résultats dans l'ordre où
 * Klipy les renvoie, jamais mêlés à vos GIF. La recherche s'écrit dans le bandeau.
 */
@SuppressLint("ViewConstructor")
class KlipyPanel(context: Context, theme: KeyboardTheme, host: PanelHost, private val k: KlipyHost, query: String) :
    Panel(context, theme, host) {
    private var items: List<KlipyClient.Item> = emptyList()
    private var hasNext = false
    private var loading = false
    private val grid = GridView(context)
    private val note = label("", 13.5f).apply { setTextColor(theme.legendMuted); setPadding(dp(18f), 0, dp(18f), 0) }
    private val body = FrameLayout(context)
    private val searchText: TextView

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val it = items[p]
            val v = (convert as? ImageView) ?: ImageView(context).apply {
                layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(84f))
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(theme.key, 10f)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, o: Outline) = o.setRoundRect(0, 0, view.width, view.height, 10 * density)
                }
            }
            val d = k.klipyThumb(it)
            v.setImageDrawable(d)
            (d as? AnimatedImageDrawable)?.start()
            v.contentDescription = it.title
            v.setOnClickListener { _ -> k.klipySend(it) }
            return v
        }
    }

    init {
        val search = LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(theme.key, 9f)
            setPadding(dp(12f), 0, dp(12f), 0)
            setOnClickListener { k.klipySearch() }
        }
        searchText = label(query.ifEmpty { "Search KLIPY" }, 14f).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setTextColor(if (query.isEmpty()) theme.legendMuted else theme.legend)
        }
        search.addView(searchText, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        search.addView(label(if (query.isEmpty()) L("TENDANCES", "TRENDING") else L("RECHERCHE", "SEARCH"), 9.5f).apply { setTextColor(theme.legendMuted); letterSpacing = 0.06f })
        addView(gifHeader(klipy = true, search))

        grid.numColumns = 3
        grid.horizontalSpacing = dp(5f)
        grid.verticalSpacing = dp(5f)
        grid.setPadding(dp(6f), 0, dp(6f), 0)
        grid.clipToPadding = false
        grid.selector = rounded(0)
        grid.adapter = adapter
        grid.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) {}
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                if (hasNext && !loading && total > 0 && first + visible >= total - 6) { loading = true; k.klipyMore() }
            }
        })
        body.addView(grid, FrameLayout.LayoutParams(-1, -1))
        body.addView(note, FrameLayout.LayoutParams(-1, -1))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(bottomBar(
            barKey("ABC", 1.5f) { host.panelBack() },
            barKey("Emoji", 2f) { host.openEmojiPanel() },
            barKey("Touche GIF", 3f) { k.klipyOpenApp() },
            // Les résultats viennent de Klipy, par Touche GIF : dit en bas plutôt qu'en ligne à part.
            label("via KLIPY", 9.5f).apply {
                setTextColor(theme.legendMuted); letterSpacing = 0.06f
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1.3f)
            },
        ))
        showNote(L("Chargement…", "Loading…"))
    }

    private fun showNote(text: String) { note.text = text; note.visibility = View.VISIBLE; grid.visibility = View.INVISIBLE }

    /** Touche GIF manque, ou n'a pas encore de clé. */
    fun showNeed(missing: Boolean) {
        showNote(if (missing) L("Klipy passe par Touche GIF, une petite app à part : c'est elle qui a le réseau, le clavier n'en a pas.\n\nInstallez-la, puis collez-y votre clé Klipy.",
                "Klipy goes through Touche GIF, a small separate app: it has the network, the keyboard does not.\n\nInstall it, then paste your Klipy key into it.")
            else L("Touche GIF n'a pas encore de clé Klipy.\n\nTouchez « Touche GIF » en bas pour la coller.", "Touche GIF has no Klipy key yet.\n\nTap “Touche GIF” at the bottom to paste it."))
    }

    fun showError(message: String) { loading = false; if (items.isEmpty()) showNote(message) }

    fun setPage(page: List<KlipyClient.Item>, append: Boolean, more: Boolean) {
        items = if (append) items + page else page
        hasNext = more
        loading = false
        if (items.isEmpty()) showNote(L("Aucun GIF trouvé.", "No GIFs found."))
        else { note.visibility = View.GONE; grid.visibility = View.VISIBLE; adapter.notifyDataSetChanged() }
    }

    fun refresh() = grid.invalidateViews()
}
