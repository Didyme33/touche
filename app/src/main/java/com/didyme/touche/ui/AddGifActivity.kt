package com.didyme.touche.ui

import android.app.Activity
import android.content.Intent
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView
import android.widget.VideoView
import com.didyme.touche.R
import com.didyme.touche.gif.Media
import com.didyme.touche.gif.MyGifs

/**
 * « Ajouter à Mes GIF » : reçu par « Partager » depuis n'importe quelle app, ou choisi dans les
 * fichiers ; ou modification d'un GIF existant (extra [EXTRA_ID]). Le fichier est copié dans
 * l'espace privé du clavier, sans réseau.
 */
class AddGifActivity : Activity() {
    private var source: Uri? = null
    private var mime: String? = null
    private var editId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_add_gif)
        val gifs = Media.gifs(this)
        editId = intent.getStringExtra(EXTRA_ID)
        val keywords = findViewById<EditText>(R.id.keywords)
        val suggest = findViewById<Switch>(R.id.suggest)
        val info = findViewById<TextView>(R.id.info)
        val existing = editId?.let { gifs.get(it) }
        if (existing != null) {
            findViewById<TextView>(R.id.title).text = "Modifier le GIF"
            keywords.setText(existing.keywords.joinToString(", "))
            suggest.isChecked = existing.suggest
            show(Uri.fromFile(gifs.file(existing)), existing.mime)
            findViewById<TextView>(R.id.delete).apply {
                visibility = TextView.VISIBLE
                setOnClickListener { gifs.delete(existing.id); Media.forget(existing.id); finish() }
            }
        } else {
            source = if (intent.action == Intent.ACTION_SEND) {
                @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            } else intent.data
            mime = source?.let { contentResolver.getType(it) } ?: intent.type
            val src = source
            if (src == null || mime !in MyGifs.MIMES) {
                info.text = "Ce fichier n'est pas un GIF, un WebP animé ou une vidéo MP4."
                findViewById<TextView>(R.id.save).isEnabled = false
            } else {
                show(src, mime!!)
                suggest.isChecked = true
            }
        }
        findViewById<TextView>(R.id.cancel).setOnClickListener { finish() }
        findViewById<TextView>(R.id.save).setOnClickListener {
            val words = keywords.text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (words.isEmpty()) { info.text = "Ajoutez au moins un mot clé (« bravo », « bonne nuit »…)."; return@setOnClickListener }
            if (existing != null) {
                gifs.update(existing.id, words, suggest.isChecked)
            } else {
                // L'app d'origine peut avoir retiré l'accès entre-temps : refus, pas plantage.
                val ok = try {
                    contentResolver.openInputStream(source!!)?.let {
                        gifs.add(it, mime!!, words, suggest.isChecked, System.currentTimeMillis())
                    }
                } catch (_: Exception) { null }
                if (ok == null) { info.text = "Fichier refusé (plus de 15 Mo, ou illisible)."; return@setOnClickListener }
                Media.prepareGif(this, ok)
            }
            finish()
        }
    }

    private fun show(uri: Uri, mime: String) {
        val image = findViewById<ImageView>(R.id.preview)
        val video = findViewById<VideoView>(R.id.previewVideo)
        if (mime.startsWith("video/")) {
            image.visibility = ImageView.GONE
            video.visibility = VideoView.VISIBLE
            video.setVideoURI(uri)
            video.setOnPreparedListener { it.isLooping = true; it.setVolume(0f, 0f); video.start() }
        } else {
            try {
                val d = ImageDecoder.decodeDrawable(
                    if (uri.scheme == "file") ImageDecoder.createSource(java.io.File(uri.path!!))
                    else ImageDecoder.createSource(contentResolver, uri)
                )
                image.setImageDrawable(d)
                (d as? AnimatedImageDrawable)?.start()
            } catch (_: Exception) {}
        }
    }

    companion object {
        const val EXTRA_ID = "id"
    }
}
