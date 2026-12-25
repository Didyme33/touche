package com.didyme.touche.moteurs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GemmaTest {
    private val both = Gemma.ALL

    @Test fun chipAnswersButAnotherVersionStaysOrdinary() {
        assertEquals(Gemma.CHIP, Gemma.choose(both, chipOk = true, another = false))
        assertEquals(Gemma.MODEL, Gemma.choose(both, chipOk = true, another = true))
        // Le Gemma ordinaire n'est pas là : la puce fait aussi « Autre version ».
        assertEquals(Gemma.CHIP, Gemma.choose(setOf(Gemma.CHIP), chipOk = true, another = true))
        assertEquals(Gemma.MODEL, Gemma.choose(both, chipOk = false, another = false))
        assertEquals(null, Gemma.choose(setOf(Gemma.CHIP), chipOk = false, another = false))
        assertEquals(null, Gemma.choose(emptySet(), chipOk = true, another = false))
    }

    @Test fun chipModelIsOnlyForItsChip() {
        val all = Catalog.parse(File("src/main/assets/catalog.json").readText())
        assertEquals("Tensor G6", all.getValue(Gemma.CHIP).soc)
        assertEquals(all.getValue(Gemma.MODEL).engine, all.getValue(Gemma.CHIP).engine)
        assertTrue(Gemma.CHIP in Catalog.forDevice(all, "Tensor G6"))
        assertFalse(Gemma.CHIP in Catalog.forDevice(all, "Tensor G5"))
        assertTrue(Gemma.MODEL in Catalog.forDevice(all, ""))
    }

    @Test fun twoCrashesSetTheChipAside() {
        val f = File.createTempFile("puce", ""); var t = 1_000_000L
        fun guard(version: Int = 64) = ChipGuard(f, version) { t }
        f.delete()
        // Deux arrêts au chargement.
        guard().starting(); assertFalse(guard().blocked())
        guard().starting(); assertTrue(guard().blocked())
        assertFalse(guard(65).blocked())
        t += 25 * 3600 * 1000L; assertFalse(guard().blocked())
        guard().passed()
        // Deux arrêts à la première réponse, malgré des chargements réussis.
        guard().starting(); guard().loaded(); guard().starting()
        guard().starting(); guard().loaded(); assertFalse(guard().blocked())
        guard().starting(); assertTrue(guard().blocked())
        // Une réponse rendue efface l'ardoise ; un chargement réussi, sans suite, ne laisse rien.
        guard().passed(); guard().starting(); guard().loaded(); assertFalse(f.exists())
    }
}
