package com.didyme.touche.keyboard

object Words {

    /**
     * Nombre de caractères à effacer, en partant de la fin de [before], pour retirer [count] mots
     * (avec les espaces qui les suivent). Un mot = lettres, chiffres, apostrophes et traits
     * d'union ; une suite de ponctuation compte comme un mot.
     */
    fun charsForWords(before: CharSequence, count: Int): Int {
        var i = before.length
        repeat(count) {
            while (i > 0 && before[i - 1].isWhitespace()) i--
            if (i == 0) return before.length
            if (isWordChar(before[i - 1])) {
                while (i > 0 && isWordChar(before[i - 1])) i--
            } else {
                while (i > 0 && !isWordChar(before[i - 1]) && !before[i - 1].isWhitespace()) i--
            }
        }
        return before.length - i
    }

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '\'' || c == '’' || c == '-' || c.isSurrogate()
}
