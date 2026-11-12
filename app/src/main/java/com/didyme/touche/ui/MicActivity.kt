package com.didyme.touche.ui

import android.Manifest
import android.app.Activity
import android.os.Bundle

/**
 * Demande l'accès au micro pour la dictée : un clavier ne peut pas le demander lui-même. Page
 * transparente, fermée dès la réponse ; on revient au champ.
 */
class MicActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        finish()
    }
}
