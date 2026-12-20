package com.didyme.touche

import android.content.res.Configuration
import java.util.Locale

/**
 * La langue de l'interface : français si le téléphone est en français, anglais sinon. Le choix
 * peut être forcé dans les réglages (comme Glyphe et Verbatim).
 *
 * Les textes du code (clavier, messages) sont écrits sur place, dans les deux langues, par [L].
 * Ceux des écrans en XML sont dans `values` (anglais) et `values-fr` : chaque activité passe par
 * [wrap], qui impose la langue choisie à ses ressources. La langue de frappe (dictionnaires,
 * AZERTY) n'a rien à voir : elle ne change pas.
 */
object Lang {
    /** Ce que l'utilisateur a choisi : suivre le système, ou forcer une langue. */
    enum class Choice(val code: String) { AUTO("auto"), FR("fr"), EN("en") }

    @Volatile var choice = Choice.AUTO
        private set

    /** La langue effective : « fr » ou « en ». */
    val current: String get() = when (choice) {
        Choice.FR -> "fr"
        Choice.EN -> "en"
        Choice.AUTO -> system()
    }

    val french: Boolean get() = current == "fr"

    fun set(c: Choice) { choice = c }

    fun system(): String = if (Locale.getDefault().language == "fr") "fr" else "en"

    /** La locale des nombres (« 1,5 Go » ou « 1.5 GB »). */
    val locale: Locale get() = if (french) Locale.FRANCE else Locale.US

    fun parse(code: String?): Choice = Choice.entries.firstOrNull { it.code == code } ?: Choice.AUTO

    /**
     * La configuration à imposer à une activité (`applyOverrideConfiguration`, juste après
     * `attachBaseContext`) : seulement la langue, rien si l'on suit le système. Un contexte créé par
     * `createConfigurationContext` ne suffit pas : Android rebâtit ensuite les ressources de
     * l'activité et la langue imposée se perd.
     */
    fun override(): Configuration? =
        if (choice == Choice.AUTO) null else Configuration().apply { setLocale(this@Lang.locale) }
}

/** Le texte dans la langue de l'interface. */
fun L(fr: String, en: String): String = if (Lang.french) fr else en

/** Une taille de fichier : « 1,5 Go », « 740 Mo » / « 1.5 GB », « 740 MB ». */
fun sizeLabel(b: Long): String =
    if (b >= 1e9) String.format(Lang.locale, "%.1f %s", b / 1e9, L("Go", "GB"))
    else String.format(Lang.locale, "%d %s", (b + 500_000) / 1_000_000, L("Mo", "MB"))
