package com.didyme.touche.ui

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import com.didyme.touche.R

/**
 * Le champ d'essai du banc, dans son propre processus (`:essai`) : comme dans une vraie app, le
 * travail du champ de texte (mise en page, correcteur du système) ne tourne pas sur le fil du
 * clavier et ne fausse pas ses mesures.
 */
class TryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_try)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        findViewById<android.view.View>(R.id.tryField).requestFocus()
    }
}
