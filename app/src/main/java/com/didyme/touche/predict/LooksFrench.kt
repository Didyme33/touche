package com.didyme.touche.predict

/**
 * Le texte est-il déjà en français ? Plus de la moitié de ses mots doivent être connus du dictionnaire français.
 * Cela ne suffit pas : il connaît aussi beaucoup de mots anglais et espagnols. Les mots doivent donc être
 * courants en français, et davantage qu'en anglais. Mesuré sur 285 phrases FLEURS par langue : aucune phrase
 * française manquée ; 229 anglaises et 112 espagnoles passaient pour françaises.
 */
fun looksFrench(text: String, fr: Dictionary, en: Dictionary?): Boolean {
    val words = text.replace('’', '\'').split(Regex("[^\\p{L}']+")).filter { it.length > 1 }
    if (words.isEmpty()) return true
    // « l'accident » : le mot sans son article élidé.
    fun Dictionary.of(w: String): Int = find(w.lowercase()).takeIf { it >= 0 } ?: w.substringAfter('\'', "").takeIf { it.length > 1 }?.let { find(it.lowercase()) } ?: -1
    if (words.count { fr.of(it) >= 0 } * 2 <= words.size) return false
    fun Dictionary.total(): Double = words.sumOf { w -> of(w).let { if (it < 0) UNKNOWN else cost(it) }.toDouble() }
    val french = fr.total()
    if (french > words.size * (if (words.size < 8) 13.5 else 11.3)) return false
    return en == null || french <= en.total()
}

/** Plus rare que le plus rare des mots connus. */
private const val UNKNOWN = 20f
