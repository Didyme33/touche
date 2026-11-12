package com.didyme.touche.ui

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
import com.didyme.touche.R
import com.didyme.touche.gif.Media
import com.didyme.touche.gif.MyGif
import com.didyme.touche.gif.MyGifs

/** « Mes GIF » : la liste, ajouter (sélecteur de fichiers), toucher pour modifier ou supprimer. */
class GifsActivity : Activity() {
    private var items: List<MyGif> = emptyList()
    private lateinit var grid: GridView
    private lateinit var empty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gifs)
        grid = findViewById(R.id.grid)
        empty = findViewById(R.id.empty)
        grid.adapter = adapter
        findViewById<TextView>(R.id.add).setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, MyGifs.MIMES)
                addCategory(Intent.CATEGORY_OPENABLE)
            }, PICK)
        }
    }

    override fun onResume() {
        super.onResume()
        items = Media.gifs(this).all()
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    @Deprecated("API Activity simple, sans AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode == PICK && resultCode == RESULT_OK) {
            // setDataAndType : setType seul effacerait l'adresse du fichier.
            startActivity(Intent(this, AddGifActivity::class.java)
                .setDataAndType(uri, contentResolver.getType(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val g = items[p]
            val v = (convert as? LinearLayout) ?: layoutInflater.inflate(R.layout.item_gif, parent, false) as LinearLayout
            val img = v.findViewById<ImageView>(R.id.thumb)
            img.setImageBitmap(Media.thumbnail(this@GifsActivity, g, 240) { runOnUiThread { notifyDataSetChanged() } })
            v.findViewById<TextView>(R.id.words).text = g.keywords.joinToString(" · ")
            v.setOnClickListener {
                startActivity(Intent(this@GifsActivity, AddGifActivity::class.java).putExtra(AddGifActivity.EXTRA_ID, g.id))
            }
            return v
        }
    }

    private companion object { const val PICK = 1 }
}
