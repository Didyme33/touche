package com.didyme.touche.ui

import com.didyme.touche.L
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.didyme.touche.R
import com.didyme.touche.gif.Media
import com.didyme.touche.gif.StarterPack
import com.didyme.touche.gif.MyGif
import com.didyme.touche.gif.MyGifs

/**
 * « Mes GIF », ou « Mes stickers » avec [EXTRA_STICKERS] : la liste, ajouter (sélecteur de
 * fichiers, plusieurs à la fois), toucher pour modifier ou supprimer.
 */
class GifsActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        com.didyme.touche.Lang.override()?.let { applyOverrideConfiguration(it) }
    }

    private var stickers = false
    private var items: List<MyGif> = emptyList()
    private lateinit var grid: GridView
    private lateinit var empty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gifs)
        stickers = intent.getBooleanExtra(EXTRA_STICKERS, false)
        if (stickers) {
            title = L("Mes stickers", "My stickers")
            findViewById<TextView>(R.id.title).text = L("Mes stickers", "My stickers")
            findViewById<TextView>(R.id.help).text = L("Depuis n'importe quelle app : Partager → Ajouter à Touche. Ou ajoutez des fichiers ici (PNG ou WebP). Toucher un sticker pour changer ses mots clés.", "From any app: Share → Add to Touche. Or add files here (PNG or WebP). Tap a sticker to change its keywords.")
        }
        grid = findViewById(R.id.grid)
        empty = findViewById(R.id.empty)
        grid.adapter = adapter
        findViewById<TextView>(R.id.add).setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, if (stickers) MyGifs.STICKER_MIMES else MyGifs.MIMES)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addCategory(Intent.CATEGORY_OPENABLE)
            }, PICK)
        }
        findViewById<TextView>(R.id.restore).setOnClickListener { v ->
            v.isEnabled = false
            Thread {
                val n = StarterPack.restore(this)
                runOnUiThread {
                    v.isEnabled = true
                    Toast.makeText(this, if (n > 1) L("$n stickers remis", "$n stickers restored") else if (n == 1) L("1 sticker remis", "1 sticker restored") else L("Rien à remettre", "Nothing to restore"), Toast.LENGTH_SHORT).show()
                    onResume()
                }
            }.start()
        }
        // Au premier lancement, le paquet de départ peut être encore en cours d'ajout.
        if (stickers) Thread { StarterPack.ensure(this); runOnUiThread { if (!isDestroyed) onResume() } }.start()
    }

    override fun onResume() {
        super.onResume()
        items = store().all()
        empty.text = if (stickers) L("Aucun sticker pour l'instant.", "No stickers yet.") else L("Aucun GIF pour l'instant.", "No GIFs yet.")
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        if (stickers) {
            val restore = findViewById<TextView>(R.id.restore)
            Thread {
                val missing = StarterPack.missing(this)
                runOnUiThread { restore.visibility = if (missing > 0) View.VISIBLE else View.GONE }
            }.start()
        }
    }

    @Deprecated("API Activity simple, sans AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK || resultCode != RESULT_OK || data == null) return
        val clip = data.clipData
        val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        if (uris.isEmpty()) return
        // Même chemin que « Partager » : un fichier, ou plusieurs.
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]).setType(contentResolver.getType(uris[0]))
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)).setType("image/*")
        i.clipData = android.content.ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
        startActivity(i.setClass(this, AddGifActivity::class.java).putExtra(AddGifActivity.EXTRA_STICKER, stickers)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val g = items[p]
            val v = (convert as? LinearLayout) ?: layoutInflater.inflate(R.layout.item_gif, parent, false) as LinearLayout
            val img = v.findViewById<ImageView>(R.id.thumb)
            img.setImageBitmap(Media.thumbnail(this@GifsActivity, g, 240, store()) { runOnUiThread { notifyDataSetChanged() } })
            if (stickers) img.scaleType = ImageView.ScaleType.FIT_CENTER
            v.findViewById<TextView>(R.id.words).text = g.keywords.joinToString(" · ")
            v.setOnClickListener {
                startActivity(Intent(this@GifsActivity, AddGifActivity::class.java).putExtra(AddGifActivity.EXTRA_ID, g.id)
                    .putExtra(AddGifActivity.EXTRA_STICKER, stickers))
            }
            return v
        }
    }

    private fun store() = if (stickers) Media.stickers(this) else Media.gifs(this)

    companion object {
        const val EXTRA_STICKERS = "stickers"
        private const val PICK = 1
    }
}
