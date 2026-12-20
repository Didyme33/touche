package com.didyme.touche.ime

import android.content.Context
import android.content.SharedPreferences

/** Réglages du clavier, partagés entre le service et l'écran des réglages (même processus). */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.getSharedPreferences("touche", Context.MODE_PRIVATE)

    /** Langue de l'interface : « auto » (celle du téléphone), « fr » ou « en ». */
    var uiLang: String
        get() = sp.getString("uiLang", "auto") ?: "auto"
        set(v) { sp.edit().putString("uiLang", v).apply(); com.didyme.touche.Lang.set(com.didyme.touche.Lang.parse(v)) }

    var vibrate: Boolean
        get() = sp.getBoolean(KEY_VIBRATE, true)
        set(v) = sp.edit().putBoolean(KEY_VIBRATE, v).apply()

    var sound: Boolean
        get() = sp.getBoolean(KEY_SOUND, false)
        set(v) = sp.edit().putBoolean(KEY_SOUND, v).apply()

    var autoCaps: Boolean
        get() = sp.getBoolean(KEY_AUTO_CAPS, true)
        set(v) = sp.edit().putBoolean(KEY_AUTO_CAPS, v).apply()

    var preview: Boolean
        get() = sp.getBoolean(KEY_PREVIEW, true)
        set(v) = sp.edit().putBoolean(KEY_PREVIEW, v).apply()

    var suggestions: Boolean
        get() = sp.getBoolean(KEY_SUGGESTIONS, true)
        set(v) = sp.edit().putBoolean(KEY_SUGGESTIONS, v).apply()

    var autoCorrect: Boolean
        get() = sp.getBoolean(KEY_AUTO_CORRECT, true)
        set(v) = sp.edit().putBoolean(KEY_AUTO_CORRECT, v).apply()

    var learn: Boolean
        get() = sp.getBoolean(KEY_LEARN, true)
        set(v) = sp.edit().putBoolean(KEY_LEARN, v).apply()

    var doubleSpacePeriod: Boolean
        get() = sp.getBoolean(KEY_DOUBLE_SPACE, true)
        set(v) = sp.edit().putBoolean(KEY_DOUBLE_SPACE, v).apply()

    /** Carnet des ratés : noter les corrections annulées, mots retapés, espaces effacées. */
    var missLog: Boolean
        get() = sp.getBoolean(KEY_MISS_LOG, false)
        set(v) = sp.edit().putBoolean(KEY_MISS_LOG, v).apply()

    /** Carnet : noter aussi où le doigt a touché chaque lettre du mot en cause. */
    var missTouches: Boolean
        get() = sp.getBoolean(KEY_MISS_TOUCHES, true)
        set(v) = sp.edit().putBoolean(KEY_MISS_TOUCHES, v).apply()

    /** Saisie gestuelle : glisser sur les lettres écrit un mot. */
    var gestures: Boolean
        get() = sp.getBoolean(KEY_GESTURES, true)
        set(v) = sp.edit().putBoolean(KEY_GESTURES, v).apply()

    var gestureTrace: Boolean
        get() = sp.getBoolean(KEY_GESTURE_TRACE, true)
        set(v) = sp.edit().putBoolean(KEY_GESTURE_TRACE, v).apply()

    /** Le mot deviné, au-dessus du doigt, pendant le geste. */
    var gesturePreview: Boolean
        get() = sp.getBoolean(KEY_GESTURE_PREVIEW, true)
        set(v) = sp.edit().putBoolean(KEY_GESTURE_PREVIEW, v).apply()

    /** ⌫ juste après un geste enlève tout le mot tracé. */
    var gestureDeleteWord: Boolean
        get() = sp.getBoolean(KEY_GESTURE_DELETE, true)
        set(v) = sp.edit().putBoolean(KEY_GESTURE_DELETE, v).apply()

    /** Écran à sa fréquence la plus haute (120 Hz) pendant la frappe. */
    var fastScreen: Boolean
        get() = sp.getBoolean(KEY_FAST_SCREEN, true)
        set(v) = sp.edit().putBoolean(KEY_FAST_SCREEN, v).apply()

    var clipHistory: Boolean
        get() = sp.getBoolean(KEY_CLIP_HISTORY, true)
        set(v) = sp.edit().putBoolean(KEY_CLIP_HISTORY, v).apply()

    /** Mes GIF : proposer seulement après « : » (« :bravo »). */
    var gifColonOnly: Boolean
        get() = sp.getBoolean(KEY_GIF_COLON, false)
        set(v) = sp.edit().putBoolean(KEY_GIF_COLON, v).apply()

    var emojiRecents: List<String>
        get() = sp.getString(KEY_EMOJI_RECENTS, "")!!.split(' ').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString(KEY_EMOJI_RECENTS, v.joinToString(" ")).apply()

    /** Couleur de peau choisie pour chaque emoji : emoji de base → variante. */
    var emojiTones: Map<String, String>
        get() = sp.getString(KEY_EMOJI_TONES, "")!!.split(' ').mapNotNull {
            val i = it.indexOf('=')
            if (i > 0) it.substring(0, i) to it.substring(i + 1) else null
        }.toMap()
        set(v) = sp.edit().putString(KEY_EMOJI_TONES, v.entries.joinToString(" ") { "${it.key}=${it.value}" }).apply()

    /** Micro à droite de la barre de suggestions. */
    var micInStrip: Boolean
        get() = sp.getBoolean("mic_in_strip", true)
        set(v) = sp.edit().putBoolean("mic_in_strip", v).apply()

    /** Dernière dictée (ms) : si elle est récente, Kroko se prépare dès l'ouverture du clavier. */
    var lastDictation: Long
        get() = sp.getLong("last_dictation", 0L)
        set(v) = sp.edit().putLong("last_dictation", v).apply()

    /**
     * Dictée toujours prête : Kroko (le direct) reste en mémoire tant que le clavier est actif
     * (≈ 120 Mo), au lieu de 2 à 5 s de chargement quand on touche le micro.
     */
    /** Diagnostic de la dictée : les moteurs en direct sous le micro. */
    var dictationDiag: Boolean
        get() = sp.getBoolean(KEY_DICTATION_DIAG, false)
        set(v) = sp.edit().putBoolean(KEY_DICTATION_DIAG, v).apply()

    var dictationReady: Boolean
        get() = sp.getBoolean(KEY_DICTATION_READY, true)
        set(v) = sp.edit().putBoolean(KEY_DICTATION_READY, v).apply()

    /** Le bandeau traduit avec Gemma, au ↵ (sinon Bergamot, en direct pendant la frappe). */
    var translateGemma: Boolean
        get() = sp.getBoolean("translate_gemma", true)
        set(v) = sp.edit().putBoolean("translate_gemma", v).apply()

    /** Reformulation sur le GPU (sinon le CPU, par défaut : aussi rapide sur des messages). */
    var rewriteGpu: Boolean
        get() = sp.getBoolean("rewrite_gpu", false)
        set(v) = sp.edit().putBoolean("rewrite_gpu", v).apply()

    /** Demander à Gemma : réponses détaillées (sinon brèves, par défaut). */
    var askDetailed: Boolean
        get() = sp.getBoolean("ask_detailed", false)
        set(v) = sp.edit().putBoolean("ask_detailed", v).apply()

    /** Demander à Gemma : la date du jour lui est donnée (rien d'autre). */
    var askDate: Boolean
        get() = sp.getBoolean("ask_date", true)
        set(v) = sp.edit().putBoolean("ask_date", v).apply()

    /** Les 5 dernières consignes libres de la reformulation, la plus récente d'abord. */
    var rewriteRecent: List<String>
        get() = sp.getString("rewrite_recent", "")!!.split('\n').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("rewrite_recent", v.take(5).joinToString("\n")).apply()

    /** Langue de la dictée. */
    var dictationLang: String
        get() = sp.getString("dictation_lang", "fr") ?: "fr"
        set(v) = sp.edit().putString("dictation_lang", v).apply()

    /** Langue de traduction retenue pour chaque app : paquet → code. */
    var translateTo: Map<String, String>
        get() = sp.getString("translate_to", "")!!.split(' ').mapNotNull {
            val i = it.indexOf('=')
            if (i > 0) it.substring(0, i) to it.substring(i + 1) else null
        }.toMap()
        set(v) = sp.edit().putString("translate_to", v.entries.joinToString(" ") { "${it.key}=${it.value}" }).apply()

    /** Hauteur des touches en dp, de [KEY_HEIGHT_MIN] à [KEY_HEIGHT_MAX]. */
    var keyHeightDp: Int
        get() = sp.getInt(KEY_HEIGHT, 52).coerceIn(KEY_HEIGHT_MIN, KEY_HEIGHT_MAX)
        set(v) = sp.edit().putInt(KEY_HEIGHT, v.coerceIn(KEY_HEIGHT_MIN, KEY_HEIGHT_MAX)).apply()

    var theme: String
        get() = sp.getString(KEY_THEME, THEME_SYSTEM) ?: THEME_SYSTEM
        set(v) = sp.edit().putString(KEY_THEME, v).apply()

    // Apparence (maquette validée le 03/12/2026). `theme` ci-dessus reste le mode Système / Clair / Sombre.
    var palette: String
        get() = sp.getString("palette", KeyboardTheme.COBALT) ?: KeyboardTheme.COBALT
        set(v) = sp.edit().putString("palette", v).apply()
    /** « auto » : l'accent du thème ; sinon un de [KeyboardTheme.ACCENTS]. */
    var accent: String
        get() = sp.getString("accent", "auto") ?: "auto"
        set(v) = sp.edit().putString("accent", v).apply()
    /** Style des touches : [STYLE_FILLED], [STYLE_OUTLINE] ou [STYLE_FLAT]. */
    var keyStyle: String
        get() = sp.getString("key_style", STYLE_FILLED) ?: STYLE_FILLED
        set(v) = sp.edit().putString("key_style", v).apply()
    /** Rayon des coins des touches, en dp : 3, 8 (défaut) ou 14. */
    var keyRadius: Int
        get() = sp.getInt("key_radius", 8)
        set(v) = sp.edit().putInt("key_radius", v).apply()
    /** Police des touches : atkinson, inter, roboto, nunito, mono. */
    var keyFont: String
        get() = sp.getString("key_font", "atkinson") ?: "atkinson"
        set(v) = sp.edit().putString("key_font", v).apply()
    /** Taille des lettres : 0 petite, 1 normale, 2 grande. */
    var letterSize: Int
        get() = sp.getInt("letter_size", 1)
        set(v) = sp.edit().putInt("letter_size", v).apply()
    /** Chiffres en petit sur la première rangée. */
    var digits: Boolean
        get() = sp.getBoolean("digits", true)
        set(v) = sp.edit().putBoolean("digits", v).apply()

    companion object {
        const val KEY_VIBRATE = "vibrate"
        const val KEY_SOUND = "sound"
        const val KEY_AUTO_CAPS = "auto_caps"
        const val KEY_PREVIEW = "preview"
        const val KEY_HEIGHT = "key_height"
        const val KEY_MISS_LOG = "miss_log"
        const val KEY_MISS_TOUCHES = "miss_touches"
        const val KEY_THEME = "theme"
        const val KEY_SUGGESTIONS = "suggestions"
        const val KEY_AUTO_CORRECT = "auto_correct"
        const val KEY_LEARN = "learn"
        const val KEY_DOUBLE_SPACE = "double_space"
        const val KEY_CLIP_HISTORY = "clip_history"
        const val KEY_GESTURES = "gestures"
        const val KEY_GESTURE_TRACE = "gesture_trace"
        const val KEY_GESTURE_PREVIEW = "gesture_preview"
        const val KEY_GESTURE_DELETE = "gesture_delete"
        const val KEY_FAST_SCREEN = "fast_screen"
        const val KEY_GIF_COLON = "gif_colon"
        const val KEY_EMOJI_RECENTS = "emoji_recents"
        const val KEY_EMOJI_TONES = "emoji_tones"
        const val KEY_DICTATION_READY = "dictation_ready"
        const val KEY_DICTATION_DIAG = "dictation_diag"
        const val KEY_HEIGHT_MIN = 44
        const val KEY_HEIGHT_MAX = 64
        const val STYLE_FILLED = "filled"
        const val STYLE_OUTLINE = "outline"
        const val STYLE_FLAT = "flat"
        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
    }
}
