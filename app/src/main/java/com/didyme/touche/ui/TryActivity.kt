package com.didyme.touche.ui

import com.didyme.touche.L
import android.app.Activity
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import com.didyme.touche.R

/**
 * Le champ d'essai du banc, dans son propre processus (`:essai`) : comme dans une vraie app, le
 * travail du champ de texte (mise en page, correcteur du système) ne tourne pas sur le fil du
 * clavier et ne fausse pas ses mesures.
 *
 * Il accepte aussi les images comme Signal (GIF, PNG, JPEG, WebP), et montre ce qu'il reçoit :
 * de quoi vérifier qu'un GIF de « Mes GIF » arrive bien animé.
 */
class TryActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        com.didyme.touche.Lang.override()?.let { applyOverrideConfiguration(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_try)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        val field = findViewById<View>(R.id.tryField)
        field.setOnReceiveContentListener(arrayOf("image/gif", "image/png", "image/jpeg", "image/webp")) { _, payload ->
            val clip = payload.clip
            val uri = clip.getItemAt(0).uri ?: return@setOnReceiveContentListener payload
            show(uri, clip.description.getMimeType(0))
            null
        }
        field.requestFocus()
    }

    private fun show(uri: android.net.Uri, mime: String) {
        val image = findViewById<ImageView>(R.id.receivedImage)
        val info = findViewById<TextView>(R.id.receivedInfo)
        findViewById<View>(R.id.received).visibility = View.VISIBLE
        try {
            val size = contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0
            var w = 0
            var h = 0
            val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(contentResolver, uri)) { _, i, _ ->
                w = i.size.width; h = i.size.height
            }
            image.setImageDrawable(d)
            val animated = d is AnimatedImageDrawable
            (d as? AnimatedImageDrawable)?.start()
            info.text = L("Reçu : ", "Received: ") + "$mime · $w × $h · ${size / 1024} " + L("Ko · ", "KB · ") + if (animated) L("animé ✓", "animated ✓") else L("image fixe", "still image")
        } catch (e: Exception) {
            info.text = L("Reçu : ", "Received: ") + "$mime · " + L("illisible", "unreadable") + " (${e.javaClass.simpleName})"
        }
    }
}
