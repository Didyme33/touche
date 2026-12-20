package com.didyme.touche

import android.app.Application
import com.didyme.touche.ime.Prefs

/** Au démarrage de chaque processus (clavier, `:moteurs`, `:essai`) : la langue de l'interface. */
class ToucheApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Lang.set(Lang.parse(Prefs(this).uiLang))
    }
}
