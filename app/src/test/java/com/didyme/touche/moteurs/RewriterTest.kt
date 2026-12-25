package com.didyme.touche.moteurs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RewriterTest {
    @Test fun answersLoseMarkdown() {
        assertEquals("Un œuf dur : 9 minutes.", Rewriter.plain("**Un œuf dur** : 9 minutes."))
        assertEquals("Cuisson\n- mollet : 6 min\n- dur : 9 min", Rewriter.plain("## Cuisson\n* mollet : 6 min\n* dur : 9 min"))
        // Une multiplication n'est pas du gras.
        assertEquals("2 * 3 = 6", Rewriter.plain("2 * 3 = 6"))
    }

    @Test fun translationEndsWithTheTargetLanguage() {
        val m = Rewriter.translation("Hola", "espagnol", "français")
        assertTrue(m.startsWith("Consigne : Traduis ce message de l’espagnol vers le français. "))
        assertTrue(m.endsWith("\n\nTexte en espagnol :\nHola\n\nTraduction en français :"))
        assertTrue(Rewriter.translation("Salut", "français", "anglais").startsWith("Consigne : Traduis ce message du français vers l’anglais. "))
    }

    @Test fun cleanKeepsInnerQuotes() {
        assertEquals("Il a dit « oui » hier.", Rewriter.clean("Il a dit « oui » hier."))
        assertEquals("Bonjour", Rewriter.clean("« Bonjour »"))
    }

    @Test fun bergamotKeepsWhatItDoesBetter() {
        for ((a, b) in listOf("fr" to "cs", "cs" to "fr", "fr" to "uk")) org.junit.Assert.assertFalse("$a → $b", Rewriter.suits(a, b))
        for ((a, b) in listOf("uk" to "fr", "fr" to "en", "es" to "fr")) org.junit.Assert.assertTrue("$a → $b", Rewriter.suits(a, b))
    }
}
