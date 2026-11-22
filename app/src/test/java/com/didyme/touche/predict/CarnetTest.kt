package com.didyme.touche.predict

import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Test

/**
 * Les ratés du carnet (export du 21/11/2026, Pixel 9 Pro XL), rejoués avec l'endroit où le doigt
 * est tombé : « s(+0.4,-0.3) » = 0,4 touche à droite et 0,3 rangée au-dessus du centre du s ;
 * « s(?) » = endroit inconnu (lettre d'un mot repris).
 */
class CarnetTest {
    companion object {
        @BeforeClass @JvmStatic fun setUp() = SuggestTest.setUp()
    }

    private val e get() = SuggestTest.engine
    private val p get() = SuggestTest.prox

    private fun typed(frappe: String) = Typed().also { t ->
        for (tok in frappe.split(" ")) {
            val ch = tok[0]
            val m = Regex("\\(([+-][0-9.]+),([+-][0-9.]+)\\)").find(tok)
            val j = p.index(ch.lowercaseChar())
            if (m == null || j < 0) t.add(ch.toString())
            else t.add(ch.toString(), p.xs[j] + m.groupValues[1].toFloat() * p.keyWidth, p.ys[j] + m.groupValues[2].toFloat() * p.rowHeight)
        }
    }

    private fun ac(frappe: String, prev: String? = null, start: Boolean = false) =
        e.forWord(typed(frappe), Context(prev, start)).autoCorrect

    @Test fun missedCorrections() {
        assertEquals("d'un", ac("d(-0.1,+0.2) '(?) u(-0.1,+0.1) k(-0.5,+0.5)", "niveau"))
        assertEquals("T'es", ac("T(-0.2,+0.3) '(?) d(-0.2,-0.5) s(+0.2,+0.0)", start = true))
        assertEquals("se", ac("s(+0.1,+0.1) r(-0.5,-0.1)", "pour"))
        assertEquals("l'aire", ac("l(+0.3,+0.2) '(?) a(+0.2,+0.1) o(-0.5,+0.1) r(+0.2,+0.0) e(+0.1,+0.2)", "après"))
        assertEquals("route", ac("r(-0.3,+0.1) o(+0.0,-0.1) j(-0.2,-0.3) t(-0.3,+0.1) e(+0.0,+0.1)", "la"))
        assertEquals("chevillère", ac("c(?) h(?) e(?) v(?) i(?) l(?) l(?) e(?) r(-0.1,+0.3) e(+0.2,+0.2)", "une"))
    }

    @Test fun keptAsTyped() {
        // Trois lettres : seulement une touche voisine ou un accent.
        assertEquals(null, ac("t(+0.0,+0.4) d(+0.2,-0.5) j(-0.1,-0.5)", "ou"))
        assertEquals(null, ac("j(+0.4,-0.4) e(-0.3,-0.1) j(+0.2,+0.3)", "que"))
        // Allongé exprès, sigles, apostrophe tapée, nom en milieu de phrase.
        assertEquals(null, ac("Y(+0.0,+0.0) e(-0.1,+0.3) s(+0.1,-0.1) s(+0.1,+0.0) s(+0.1,+0.0)", start = true))
        assertEquals(null, ac("M(-0.4,+0.1) T(+0.0,+0.2) E(+0.1,-0.1)", "No"))
        assertEquals(null, ac("P(-0.2,-0.1) B(+0.3,+0.0) X(-0.2,+0.0)", "du"))
        assertEquals(null, ac("t(-0.1,+0.1) a(+0.3,+0.2) b(-0.4,+0.1) l(-0.2,+0.1) e(+0.2,-0.1) '(?)"))
        assertEquals(null, ac("m(+0.0,+0.0) '(?) e(-0.2,+0.0)", "de"))
        assertEquals(null, ac("P(+0.0,+0.2) i(-0.1,+0.2) x(+0.0,-0.1)", "un"))
        assertEquals(null, ac("P(?) x(-0.3,-0.3) e(-0.3,-0.2) l(+0.0,+0.2)", "un"))
        assertEquals(null, ac("P(-0.1,+0.2) m(-0.4,+0.1) a(+0.3,+0.0) y(+0.2,+0.1)", "le"))
        // Mots rares ou noms propres à la place d'un mot inconnu.
        assertEquals(null, ac("g(+0.1,+0.1) a(-0.2,+0.0) l(+0.1,+0.1) g(+0.2,+0.0) o(+0.0,+0.0) n(+0.2,+0.1)", start = true))
        // Mots ajoutés au dictionnaire.
        assertEquals(null, ac("a(+0.1,+0.2) p(-0.1,+0.0) p(-0.2,+0.2) s(-0.2,+0.0)", "des"))
        assertEquals(null, ac("h(+0.5,+0.1) e(+0.0,+0.2) h(+0.2,+0.1) e(-0.2,+0.0)"))
        assertEquals(null, ac("d(+0.0,-0.1) i(-0.4,+0.3) s(+0.0,+0.0) p(-0.4,+0.2) o(-0.3,+0.0)", "serait"))
        assertEquals(null, ac("r(-0.2,+0.1) e(+0.0,+0.1) p(+0.0,+0.2) r(+0.0,+0.1) o(-0.1,+0.0) p(-0.2,+0.2) o(-0.3,+0.1) s(+0.4,-0.2) e(+0.4,+0.1)", "me"))
        // Deux accents possibles, ou un verbe juste sans accent.
        assertEquals(null, ac("A(-0.2,+0.1) c(-0.3,+0.0) h(+0.2,+0.1) e(-0.5,+0.0) t(+0.3,+0.2) e(+0.0,-0.1)", start = true))
        assertEquals(null, ac("m(?) o(?) d(?) i(?) f(?) i(?) e(+0.0,+0.2)", "qu'on"))
    }

    @Test fun spaceInsideAWord() {
        // Le b, juste au-dessus de l'espace, touché par son bord bas.
        assertEquals("que pense", ac("q(+0.1,+0.4) u(-0.1,-0.1) e(+0.2,+0.4) b(+0.0,+0.5) p(-0.4,+0.0) e(+0.1,-0.1) n(+0.0,+0.0) s(+0.2,-0.2) e(+0.4,-0.2)"))
        // Une espace en trop : le mot d'avant et la frappe sont recollés.
        assertEquals("avec", e.joined("a", "vec"))
        assertEquals("contrôler", e.joined("cont", "roler"))
        assertEquals("pharmacienne", e.joined("pharmacien", "nne"))
        assertEquals("manquerait", e.joined("m", "anquerait"))
        assertEquals("Avec", e.joined("A", "vec"))
        assertEquals(null, e.joined("de", "main"))   // « main » est un mot
    }

    // --- Deuxième export (22/11/2026) -----------------------------------------------------------

    @Test fun secondExportCorrected() {
        // Frappe sans accent : la forme sans accent plutôt que rien (Touché, Résumé restent dans la barre).
        assertEquals("Touche", ac("T(+0.0,+0.2) o(+0.2,-0.1) u(+0.1,-0.1) c(-0.1,+0.3) j(-0.4,+0.0) e(-0.1,+0.3)", "Pour"))
        assertEquals("Resume", ac("R(+0.4,+0.2) e(-0.1,-0.1) s(+0.1,+0.3) u(-0.1,+0.3) l(+0.3,-0.1) e(+0.3,+0.1)", start = true))
        // Déjà corrigés depuis la 0.9.5.
        assertEquals("service", ac("s(+0.0,+0.1) e(-0.1,+0.0) r(-0.2,-0.2) v(-0.3,-0.4) i(-0.3,+0.0) x(+0.4,-0.1) e(-0.1,-0.1)", "stztuon"))
        assertEquals("carrefour", ac("c(-0.4,+0.0) a(+0.2,+0.2) r(-0.2,+0.1) e(+0.3,-0.1) e(-0.2,+0.0) g(-0.4,-0.2) p(-0.4,-0.2) u(+0.2,-0.1) r(-0.2,-0.1)", "service"))
    }

    @Test fun secondExportKept() {
        assertEquals(null, ac("u(+0.3,+0.2) d(+0.1,-0.5)", start = true))                        // pas « je »
        assertEquals(null, ac("s(-0.2,+0.5) i(-0.4,+0.2) d(+0.1,-0.3)", "pas"))                   // pas « que »
        assertEquals(null, ac("P(-0.1,+0.2) E(-0.1,+0.2) R(+0.0,-0.1) C(+0.3,+0.2) O(-0.2,+0.0)", start = true)) // pas « MERCI »
        assertEquals(null, ac("é(?) s(-0.1,-0.1)", "cl"))                                        // l'accent tapé reste
        assertEquals(null, ac("b(+0.3,+0.1) t(+0.0,+0.4) w(+0.0,+0.0)", "le"))                    // pas « BTW »
        assertEquals(null, ac("p(?) o(?) u(?) r(?) r(?) a(?) i(?) t(?) -(?)", "où"))               // « pourrait-il » à suivre
        // Un mot mieux tapé, battu par la langue seule : rien d'imposé, les deux dans la barre.
        assertEquals(null, ac("t(-0.2,+0.4) z(+0.5,-0.1) w(+0.3,-0.3) t(-0.1,+0.3) e(-0.4,+0.1)", "le"))  // reste / texte
        assertEquals(null, ac("c(+0.0,+0.1) o(-0.2,+0.2) m(-0.4,+0.0) l(+0.4,+0.1) e(-0.3,+0.4) t(-0.2,+0.3)", "moi")) // pas « comme »
    }

    @Test fun spaceTookALetter() {
        // L'espace touchée par son bord haut, sous le n : c'était le n.
        assertEquals("dans", e.joined("da", "s", 'n'))
        assertEquals("correspondants", e.joined("correspo", "dants", 'n'))
        // Une seule lettre après l'espace, sans indice : pas recollée (« Vas t »).
        assertEquals(null, e.joined("Vas", "t"))
        val j = p.index('n')
        assertEquals('n', e.letterAboveSpace(p.xs[j] + 0.1f * p.keyWidth, p.ys[j] + 0.5f * p.rowHeight))
        assertEquals(null, e.letterAboveSpace(p.xs[j], p.ys[j] + 1.0f * p.rowHeight))
    }
}
