package com.didyme.touche.ui

import com.didyme.touche.L
import android.app.Activity
import android.content.Intent
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.VideoView
import com.didyme.touche.R
import com.didyme.touche.gif.Media
import com.didyme.touche.gif.MyGifs
import com.didyme.touche.gif.StickerMaker
import com.didyme.touche.gif.WebpAnim

/**
 * « Ajouter à Touche » : un ou plusieurs fichiers reçus par « Partager » depuis n'importe quelle
 * app, ou choisis dans les fichiers, rangés dans Mes GIF ou dans Mes stickers ; ou modification
 * d'un GIF ou d'un sticker existant (extra [EXTRA_ID], et [EXTRA_STICKER]). Les fichiers sont
 * copiés dans l'espace privé du clavier, sans réseau.
 */
class AddGifActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        com.didyme.touche.Lang.override()?.let { applyOverrideConfiguration(it) }
    }

    private var sources: List<Pair<Uri, String>> = emptyList()
    private var sticker = false
    private val density get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_add_gif)
        sticker = intent.getBooleanExtra(EXTRA_STICKER, false)
        val editId = intent.getStringExtra(EXTRA_ID)
        val keywords = findViewById<EditText>(R.id.keywords)
        val suggest = findViewById<Switch>(R.id.suggest)
        val info = findViewById<TextView>(R.id.info)
        val save = findViewById<TextView>(R.id.save)
        val store = if (sticker) Media.stickers(this) else Media.gifs(this)
        val existing = editId?.let { store.get(it) }
        if (existing != null) {
            findViewById<TextView>(R.id.title).text = if (sticker) L("Modifier le sticker", "Edit the sticker") else L("Modifier le GIF", "Edit the GIF")
            keywords.setText(existing.keywords.joinToString(", "))
            suggest.isChecked = existing.suggest
            show(Uri.fromFile(store.file(existing)), existing.mime)
            findViewById<TextView>(R.id.delete).apply {
                visibility = TextView.VISIBLE
                setOnClickListener { store.delete(existing.id); Media.forget(existing.id); finish() }
            }
        } else {
            sources = received().mapNotNull { u -> (contentResolver.getType(u) ?: intent.type)?.let { u to it } }
                .filter { it.second in MyGifs.MIMES }
            when {
                sources.isEmpty() -> {
                    info.text = L("Ce fichier n'est ni un GIF, ni une image PNG ou WebP, ni une vidéo MP4.", "This file is not a GIF, a PNG or WebP image, or an MP4 video.")
                    save.isEnabled = false
                }
                else -> {
                    // Stickers possibles si tout est PNG ou WebP ; choisis d'office pour une image fixe.
                    val canSticker = sources.all { it.second in MyGifs.STICKER_MIMES }
                    if (!canSticker) sticker = false
                    else if (!intent.hasExtra(EXTRA_STICKER)) sticker = !animated(sources[0])
                    if (canSticker) findViewById<LinearLayout>(R.id.kindRow).visibility = LinearLayout.VISIBLE
                    findViewById<TextView>(R.id.kindSticker).setOnClickListener { setKind(true) }
                    findViewById<TextView>(R.id.kindGif).setOnClickListener { setKind(false) }
                    setKind(sticker)
                    if (sources.size == 1) show(sources[0].first, sources[0].second) else showBatch()
                    suggest.isChecked = true
                }
            }
        }
        findViewById<TextView>(R.id.cancel).setOnClickListener { finish() }
        save.setOnClickListener {
            val words = keywords.text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (words.isEmpty()) { info.text = L("Ajoutez au moins un mot clé (« bravo », « bonne nuit »…).", "Add at least one keyword (“bravo”, “good night”…)."); return@setOnClickListener }
            if (existing != null) { store.update(existing.id, words, suggest.isChecked); finish(); return@setOnClickListener }
            save.isEnabled = false
            info.text = L("Ajout…", "Adding…")
            val asSticker = sticker
            val on = suggest.isChecked
            Thread {
                val failed = sources.count { (uri, mime) -> !add(uri, mime, asSticker, words, on) }
                runOnUiThread {
                    if (failed == 0) { finish(); return@runOnUiThread }
                    save.isEnabled = true
                    info.text = if (failed == sources.size) L("Fichier refusé (plus de 15 Mo, ou illisible).", "File refused (over 15 MB, or unreadable).")
                        else L("${sources.size - failed} ajoutés ; $failed refusés (plus de 15 Mo, ou illisibles).", "${sources.size - failed} added; $failed refused (over 15 MB, or unreadable).")
                    sources = emptyList()
                }
            }.start()
        }
    }

    /** Les fichiers reçus : « Partager » (un ou plusieurs), ou une adresse (ancien sélecteur). */
    private fun received(): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(@Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        Intent.ACTION_SEND_MULTIPLE -> @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: emptyList()
        else -> listOfNotNull(intent.data)
    }

    private fun setKind(s: Boolean) {
        sticker = s
        val st = findViewById<TextView>(R.id.kindSticker)
        val gif = findViewById<TextView>(R.id.kindGif)
        for ((v, on) in listOf(st to s, gif to !s)) {
            v.setBackgroundResource(if (on) R.drawable.button else R.drawable.button_outline)
            v.setTextColor(getColor(if (on) R.color.accent_ink else R.color.ink))
        }
        val n = sources.size
        findViewById<TextView>(R.id.title).text = when {
            n > 1 && s -> "$n stickers"
            n > 1 -> L("$n GIF", "$n GIFs")
            else -> L("Ajouter à Touche", "Add to Touche")
        }
        findViewById<TextView>(R.id.info).text = if (s)
            L("Les bords transparents sont rognés et l'image mise à 512 × 512 px (un WebP animé est gardé tel quel). Copiée dans l'espace privé de Touche ; rien ne part sur le réseau.", "Transparent edges are trimmed and the image resized to 512 × 512 px (an animated WebP is kept as is). Copied into Touche's private storage; nothing goes over the network.")
            else L("Le fichier est copié dans l'espace privé de Touche. Rien ne part sur le réseau.", "The file is copied into Touche's private storage. Nothing goes over the network.")
    }

    /** Un WebP animé (sa place naturelle est Mes GIF). */
    private fun animated(src: Pair<Uri, String>): Boolean = src.second == "image/webp" && try {
        contentResolver.openInputStream(src.first)?.use { WebpAnim.parse(it.readBytes()) != null } ?: false
    } catch (_: Exception) { false }

    /** Copie (et prépare, pour un sticker) un fichier ; false s'il est refusé. */
    private fun add(uri: Uri, mime: String, asSticker: Boolean, words: List<String>, suggest: Boolean): Boolean = try {
        val now = System.currentTimeMillis()
        if (asSticker) {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            val made = bytes?.takeIf { it.size <= MyGifs.MAX_BYTES }?.let { StickerMaker.make(it) }
            made != null && Media.stickers(this).add(made.inputStream(), "image/webp", words, suggest, now) != null
        } else {
            val g = contentResolver.openInputStream(uri)?.let { Media.gifs(this).add(it, mime, words, suggest, now) }
            g?.let { Media.prepareGif(this, it) }
            g != null
        }
    } catch (_: Exception) { false }

    /** Plusieurs fichiers : leurs vignettes, quatre par ligne. */
    private fun showBatch() {
        findViewById<ImageView>(R.id.preview).visibility = ImageView.GONE
        val box = findViewById<LinearLayout>(R.id.batch).apply { visibility = LinearLayout.VISIBLE }
        val side = ((resources.displayMetrics.widthPixels - 32 * density - 3 * 6 * density) / 4).toInt()
        var row: LinearLayout? = null
        sources.take(24).forEachIndexed { i, (uri, _) ->
            if (i % 4 == 0) row = LinearLayout(this).also {
                box.addView(it, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = (6 * density).toInt() })
            }
            val img = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundResource(R.drawable.field) }
            row!!.addView(img, LinearLayout.LayoutParams(side, side).apply { if (i % 4 > 0) marginStart = (6 * density).toInt() })
            Thread {
                val b = try {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, inf, _ ->
                        d.setTargetSampleSize(maxOf(1, minOf(inf.size.width, inf.size.height) / side))
                    }
                } catch (_: Exception) { null }
                if (b != null) runOnUiThread { img.setImageBitmap(b) }
            }.start()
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
        /** Mes stickers plutôt que Mes GIF. */
        const val EXTRA_STICKER = "sticker"
    }
}
