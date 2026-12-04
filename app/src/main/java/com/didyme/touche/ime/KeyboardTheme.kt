package com.didyme.touche.ime

import android.content.Context
import android.content.res.Configuration
import android.os.Build

/**
 * Couleurs du clavier. Six thèmes (maquette « Apparence » validée le 03/12/2026), chacun en clair
 * et en sombre ; l'accent se choisit à part, sauf pour les thèmes qui ont le leur.
 */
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
    /** Trait des touches en contour, et séparateurs. */
    val line: Int = keyMod,
    /** Contraste élevé : chaque touche est cerclée. */
    val bordered: Boolean = false,
    val dark: Boolean = true,
    /** Le thème impose son accent (Graphite, Contraste, Fond d'écran). */
    val fixedAccent: Boolean = false,
) {
    companion object {
        val DARK = KeyboardTheme(
            background = 0xFF15171C.toInt(), key = 0xFF2A2D35.toInt(), keyMod = 0xFF3A3E49.toInt(),
            keyPressed = 0xFF3A3E49.toInt(), keyModPressed = 0xFF4A4F5C.toInt(),
            legend = 0xFFF0F2F6.toInt(), legendMuted = 0xFF9EA5B3.toInt(),
            accent = 0xFF7F9CFF.toInt(), accentInk = 0xFF0B1020.toInt(), accentSoft = 0xFF222A45.toInt(),
            shadow = 0x59000000,
        )
        val LIGHT = KeyboardTheme(
            background = 0xFFE4E6EB.toInt(), key = 0xFFFFFFFF.toInt(), keyMod = 0xFFC8CCD5.toInt(),
            keyPressed = 0xFFC8CCD5.toInt(), keyModPressed = 0xFFB0B5C0.toInt(),
            legend = 0xFF16191F.toInt(), legendMuted = 0xFF5E6574.toInt(),
            accent = 0xFF2C55E0.toInt(), accentInk = 0xFFFFFFFF.toInt(), accentSoft = 0xFFDCE4FB.toInt(),
            shadow = 0x33000000, dark = false,
        )

        const val COBALT = "cobalt"
        val PALETTES = listOf(COBALT, "graphite", "nuit", "papier", "contraste", "fond")
        val ACCENTS = listOf(COBALT, "vert", "corail", "violet", "ambre", "menthe")

        /** Accents : (sombre, encre sur sombre, clair, encre sur clair). */
        private val ACCENT = mapOf(
            COBALT to longArrayOf(0xFF7F9CFF, 0xFF0B1020, 0xFF2C55E0, 0xFFFFFFFF),
            "vert" to longArrayOf(0xFF62D394, 0xFF06210F, 0xFF1D7A45, 0xFFFFFFFF),
            "corail" to longArrayOf(0xFFFF8F7E, 0xFF2A0A05, 0xFFC2412B, 0xFFFFFFFF),
            "violet" to longArrayOf(0xFFB9A0FF, 0xFF170B33, 0xFF6A3FD6, 0xFFFFFFFF),
            "ambre" to longArrayOf(0xFFFFC45E, 0xFF2A1A00, 0xFF8A5400, 0xFFFFFFFF),
            "menthe" to longArrayOf(0xFF62E2D2, 0xFF03211E, 0xFF0B7468, 0xFFFFFFFF),
        )

        /** La pastille de l'accent dans les réglages (version claire, lisible sur fond blanc). */
        fun accentSwatch(name: String) = (ACCENT[name] ?: ACCENT.getValue(COBALT))[2].toInt()

        fun resolve(context: Context, choice: String): KeyboardTheme {
            val prefs = Prefs(context)
            return build(context, prefs.palette, isDark(context, choice), prefs.accent)
        }

        /** Le mode choisi (système, clair, sombre) donne-t-il le sombre ? */
        fun isDark(context: Context, choice: String) = when (choice) {
            Prefs.THEME_LIGHT -> false
            Prefs.THEME_DARK -> true
            else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }

        fun build(context: Context, palette: String, dark: Boolean, accent: String): KeyboardTheme {
            val base = palette(context, palette, dark)
            if (base.fixedAccent) return base
            val a = ACCENT[accent] ?: return base
            val d = base.dark
            val acc = (if (d) a[0] else a[2]).toInt()
            val ink = (if (d) a[1] else a[3]).toInt()
            return KeyboardTheme(
                base.background, base.key, base.keyMod, base.keyPressed, base.keyModPressed, base.legend, base.legendMuted,
                acc, ink, mix(acc, base.background, if (d) 0.22f else 0.16f), base.shadow, base.line, base.bordered, d, false,
            )
        }

        private fun c(v: Long) = v.toInt()

        private fun palette(context: Context, name: String, dark: Boolean): KeyboardTheme = when (name) {
            "graphite" -> if (dark) KeyboardTheme(
                c(0xFF18181A), c(0xFF2B2B2E), c(0xFF3A3A3E), c(0xFF3A3A3E), c(0xFF4A4A4F), c(0xFFF2F2F3), c(0xFFA1A1A6),
                c(0xFFF2F2F3), c(0xFF141416), c(0xFF3A3A3E), 0x59000000, fixedAccent = true,
            ) else KeyboardTheme(
                c(0xFFE6E6E7), c(0xFFFFFFFF), c(0xFFCDCDD0), c(0xFFCDCDD0), c(0xFFB5B5B9), c(0xFF161618), c(0xFF5D5D63),
                c(0xFF161618), c(0xFFFFFFFF), c(0xFFCDCDD0), 0x2E000000, dark = false, fixedAccent = true,
            )
            // Nuit reste noir en mode clair : c'est tout son intérêt.
            "nuit" -> KeyboardTheme(
                c(0xFF000000), c(0xFF0F0F12), c(0xFF19191D), c(0xFF26262B), c(0xFF303036), c(0xFFE6E6EA), c(0xFF8B8B93),
                c(0xFF7F9CFF), c(0xFF0B1020), c(0xFF1A2038), 0, line = c(0xFF26262B),
            )
            "papier" -> if (dark) KeyboardTheme(
                c(0xFF221D17), c(0xFF342D25), c(0xFF453B30), c(0xFF453B30), c(0xFF55493C), c(0xFFF1E8D8), c(0xFFB5A68E),
                c(0xFFE8A274), c(0xFF24170C), c(0xFF4A3424), 0x59000000,
            ) else KeyboardTheme(
                c(0xFFECE5D6), c(0xFFFBF8F1), c(0xFFDBD1BE), c(0xFFDBD1BE), c(0xFFC9BDA6), c(0xFF3A2E22), c(0xFF75654F),
                c(0xFFA84E22), c(0xFFFFF8EE), c(0xFFF0D9C8), 0x38503C1E, dark = false,
            )
            "contraste" -> if (dark) KeyboardTheme(
                c(0xFF000000), c(0xFF000000), c(0xFF000000), c(0xFF333333), c(0xFF333333), c(0xFFFFFFFF), c(0xFFFFFFFF),
                c(0xFFFFD400), c(0xFF000000), c(0xFF4D4000), 0, line = c(0xFFFFFFFF), bordered = true, fixedAccent = true,
            ) else KeyboardTheme(
                c(0xFFFFFFFF), c(0xFFFFFFFF), c(0xFFFFFFFF), c(0xFFDDDDDD), c(0xFFDDDDDD), c(0xFF000000), c(0xFF000000),
                c(0xFF0033CC), c(0xFFFFFFFF), c(0xFFCCD6F5), 0, line = c(0xFF000000), bordered = true, dark = false, fixedAccent = true,
            )
            "fond" -> wallpaper(context, dark) ?: palette(context, COBALT, dark)
            else -> if (dark) DARK else LIGHT
        }

        /** Les couleurs qu'Android tire du fond d'écran (Android 12 et plus). */
        private fun wallpaper(context: Context, dark: Boolean): KeyboardTheme? {
            if (Build.VERSION.SDK_INT < 31) return null
            fun s(id: Int) = context.getColor(id)
            return if (dark) KeyboardTheme(
                background = s(android.R.color.system_neutral1_900), key = s(android.R.color.system_neutral2_800),
                keyMod = s(android.R.color.system_neutral2_700), keyPressed = s(android.R.color.system_neutral2_700),
                keyModPressed = s(android.R.color.system_neutral2_600), legend = s(android.R.color.system_neutral1_50),
                legendMuted = s(android.R.color.system_neutral2_300), accent = s(android.R.color.system_accent1_200),
                accentInk = s(android.R.color.system_accent1_800), accentSoft = s(android.R.color.system_accent1_800),
                shadow = 0x59000000, line = s(android.R.color.system_neutral2_700), fixedAccent = true,
            ) else KeyboardTheme(
                background = s(android.R.color.system_neutral1_100), key = s(android.R.color.system_neutral1_10),
                keyMod = s(android.R.color.system_neutral2_200), keyPressed = s(android.R.color.system_neutral2_200),
                keyModPressed = s(android.R.color.system_neutral2_300), legend = s(android.R.color.system_neutral1_900),
                legendMuted = s(android.R.color.system_neutral2_600), accent = s(android.R.color.system_accent1_600),
                accentInk = s(android.R.color.system_accent1_0), accentSoft = s(android.R.color.system_accent1_100),
                shadow = 0x2E000000, line = s(android.R.color.system_neutral2_200), dark = false, fixedAccent = true,
            )
        }

        /** [a] mêlé à [b] : [t] = part de [a]. */
        private fun mix(a: Int, b: Int, t: Float): Int {
            fun ch(x: Int, s: Int) = (x shr s) and 0xFF
            fun m(s: Int) = (ch(a, s) * t + ch(b, s) * (1 - t)).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (m(16) shl 16) or (m(8) shl 8) or m(0)
        }
    }
}
