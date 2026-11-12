package com.didyme.touche.ime

import android.content.Context
import android.content.res.Configuration

/** Couleurs du clavier, reprises de la maquette validée (accent unique cobalt). */
class KeyboardTheme(
    val background: Int,
    val key: Int,
    val keyMod: Int,
    val keyPressed: Int,
    val keyModPressed: Int,
    val legend: Int,
    val legendMuted: Int,
    val accent: Int,
    val accentInk: Int,
    val accentSoft: Int,
    val shadow: Int,
) {
    companion object {
        val DARK = KeyboardTheme(
            background = 0xFF15171C.toInt(),
            key = 0xFF2A2D35.toInt(),
            keyMod = 0xFF3A3E49.toInt(),
            keyPressed = 0xFF3A3E49.toInt(),
            keyModPressed = 0xFF4A4F5C.toInt(),
            legend = 0xFFF0F2F6.toInt(),
            legendMuted = 0xFF9EA5B3.toInt(),
            accent = 0xFF7F9CFF.toInt(),
            accentInk = 0xFF0B1020.toInt(),
            accentSoft = 0xFF222A45.toInt(),
            shadow = 0x59000000,
        )
        val LIGHT = KeyboardTheme(
            background = 0xFFE4E6EB.toInt(),
            key = 0xFFFFFFFF.toInt(),
            keyMod = 0xFFC8CCD5.toInt(),
            keyPressed = 0xFFC8CCD5.toInt(),
            keyModPressed = 0xFFB0B5C0.toInt(),
            legend = 0xFF16191F.toInt(),
            legendMuted = 0xFF5E6574.toInt(),
            accent = 0xFF2C55E0.toInt(),
            accentInk = 0xFFFFFFFF.toInt(),
            accentSoft = 0xFFDCE4FB.toInt(),
            shadow = 0x33000000,
        )

        fun resolve(context: Context, choice: String): KeyboardTheme = when (choice) {
            Prefs.THEME_LIGHT -> LIGHT
            Prefs.THEME_DARK -> DARK
            else -> {
                val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                if (night == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
            }
        }
    }
}
