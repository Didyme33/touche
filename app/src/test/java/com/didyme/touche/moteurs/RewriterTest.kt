package com.didyme.touche.moteurs

import org.junit.Assert.assertEquals
import org.junit.Test

class RewriterTest {
    @Test fun answersLoseMarkdown() {
        assertEquals("Un œuf dur : 9 minutes.", Rewriter.plain("**Un œuf dur** : 9 minutes."))
        assertEquals("Cuisson\n- mollet : 6 min\n- dur : 9 min", Rewriter.plain("## Cuisson\n* mollet : 6 min\n* dur : 9 min"))
        // Une multiplication n'est pas du gras.
        assertEquals("2 * 3 = 6", Rewriter.plain("2 * 3 = 6"))
    }

    @Test fun cleanKeepsInnerQuotes() {
        assertEquals("Il a dit « oui » hier.", Rewriter.clean("Il a dit « oui » hier."))
        assertEquals("Bonjour", Rewriter.clean("« Bonjour »"))
    }
}
