package com.didyme.touche.moteurs

import com.didyme.touche.ime.Aid
import com.didyme.touche.ime.Aid.Source.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AidTest {
    private val min = 60_000L

    @Test fun startsFromTheTextFound() {
        assertEquals(SELECTION, Aid.source(setOf(SELECTION, FIELD, COPY), 0))
        assertEquals(FIELD, Aid.source(setOf(FIELD, COPY), 0))
        assertEquals(COPY, Aid.source(setOf(COPY), 10 * min))
        // Une vieille copie n'est plus proposée d'office.
        assertEquals(NONE, Aid.source(setOf(COPY), 10 * min + 1))
        assertEquals(NONE, Aid.source(emptySet(), Long.MAX_VALUE))
    }

    @Test fun translatesBothWays() {
        assertEquals("fr" to "en", Aid.languages(true, "fr", null))
        assertEquals("fr" to "es", Aid.languages(true, "fr", "es"))
        assertEquals("de" to "fr", Aid.languages(true, "de", "es"))
        assertEquals(null to "fr", Aid.languages(true, null, "es"))
        assertEquals("en" to "fr", Aid.languages(false, "en", "es"))
        assertEquals("fr" to "en", Aid.languages(false, "fr", "es"))
    }

    @Test fun recognizesTranslationRequests() {
        for ((t, l) in listOf("en anglais" to "en", "En anglais." to "en", "traduis-le en espagnol" to "es", "Traduis ce message en allemand" to "de",
            "vers l’italien" to "it", "into French" to "fr", "translate it to Spanish" to "es"))
            assertEquals(t, l, Aid.translationTo(t))
        for (t in listOf("plus poli et en anglais", "ajoute merci", "moins anglais", "en français facile")) assertEquals(t, null, Aid.translationTo(t))
        assertTrue(Aid.namesLanguage("plus poli et en anglais"))
        assertTrue(Aid.namesLanguage("traduis pour mon voisin"))
        assertFalse(Aid.namesLanguage("plus poli, sans anglaisisme"))
    }

    @Test fun namesTheLanguageOfForeignTexts() {
        assertEquals("Consigne : Plus court.\n\nTexte :\nBonjour", Rewriter.message("Bonjour", "Plus court."))
        assertTrue(Rewriter.message("Hello", "Plus court.", "anglais").endsWith("Texte en anglais :\nHello\n\nTexte réécrit en anglais :"))
    }

    /** Les textes de la mesure sur Gemma, et des messages courts. */
    @Test fun recognizesLanguages() {
        val l = com.didyme.touche.predict.TextLanguage(java.io.File("src/main/assets/langid.txt").readText())
        for ((t, w) in listOf("Can you send me the report before friday, its urgent" to "en", "thanks for the help with the move" to "en", "hey, are you free tomorrow?" to "en",
            "hola, no puedo ir mañana a la cena porque tengo que trabajar hasta tarde." to "es", "kannst du mir morgen dein auto leihen?" to "de",
            "scusa il ritardo, il treno era fermo a Bologna per un guasto" to "it", "je serais en retard demain matin a cause des train" to "fr",
            "on se voit demain a 15 heure pour le dossier" to "fr", "你好，明天下午见" to "zh", "Привіт, ти де?" to "uk"))
            assertEquals(t, w, l.guess(t))
    }

    @Test fun tellsQuestionsFromInstructions() {
        for (q in listOf("C'est trop long ?", "Est-ce poli ?", "est-ce que c’est clair", "Pourquoi ce ton", "Que penses-tu de ce message ?", "Is it polite?", "what does it mean"))
            assertTrue(q, Aid.isQuestion(q))
        for (o in listOf("en anglais", "Plus poli", "ajoute merci à la fin", "Peux-tu ajouter merci ?", "tu peux raccourcir ?", "Est-ce que tu peux le traduire ?", "Quelque chose de plus gai", "Could you make it shorter?", "isole la date", "whole text in capitals"))
            assertFalse(o, Aid.isQuestion(o))
    }

    @Test fun translationWithoutKnownLanguage() {
        val m = Rewriter.translation("Hola", null, "français")
        assertTrue(m, m.startsWith("Consigne : Traduis ce message vers le français. "))
        assertTrue(m, m.endsWith("\n\nTexte :\nHola\n\nTraduction en français :"))
    }
}
