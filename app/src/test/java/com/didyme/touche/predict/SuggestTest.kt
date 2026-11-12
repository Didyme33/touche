package com.didyme.touche.predict

import com.didyme.touche.keyboard.Geometry
import com.didyme.touche.keyboard.KeyType
import com.didyme.touche.keyboard.LayoutParser
import com.didyme.touche.keyboard.Metrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** Le moteur sur les vrais dictionnaires embarqués, avec un AZERTY de la taille d'un Pixel. */
class SuggestTest {

    companion object {
        lateinit var engine: Suggest
        lateinit var prox: Proximity

        private fun dict(lang: String): Dictionary {
            val raf = RandomAccessFile(File("src/main/assets/dict/$lang.dict"), "r")
            return Dictionary(raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length()), lang)
        }

        @BeforeClass @JvmStatic fun setUp() {
            val langs = listOf("fr", "en").filter { File("src/main/assets/dict/$it.dict").exists() }
            engine = Suggest(langs.map { dict(it) })
            val layout = LayoutParser.parseLayout(File("src/main/assets/layouts/azerty.txt").readText())
            // 1344 px de large, touches de 52 dp à 3,5 px/dp : les cotes du Pixel 9 Pro XL.
            val g = Geometry(layout, Metrics(1344f, 182f, 21f, 31f, 10f, 28f, 21f))
            val keys = g.keys.filter { it.spec.type == KeyType.CHAR && it.spec.text[0].isLetter() }
            prox = Proximity(
                CharArray(keys.size) { keys[it].spec.text[0] },
                FloatArray(keys.size) { keys[it].centerX },
                FloatArray(keys.size) { (keys[it].top + keys[it].bottom) / 2 },
                keys[0].width + 21f,
            )
            engine.proximity = prox
        }
    }

    /** Frappe au centre de chaque touche, décalée de [dx] largeurs de touche sur les lettres [off]. */
    private fun type(word: String, off: Set<Int> = emptySet(), dx: Float = 0.45f): Typed {
        val t = Typed()
        word.forEachIndexed { i, ch ->
            val j = prox.index(ch.lowercaseChar())
            if (j < 0) t.add(ch.toString())
            else t.add(ch.toString(), prox.xs[j] + if (i in off) dx * prox.keyWidth else 0f, prox.ys[j])
        }
        return t
    }

    private fun ac(word: String, prev: String? = null, start: Boolean = false, off: Set<Int> = emptySet()) =
        engine.forWord(type(word, off), Context(prev, start)).autoCorrect

    @Test fun neighbourKeyTypos() {
        // « bonjiur » : le doigt est tombé sur i en visant o (voisines sur AZERTY).
        assertEquals("bonjour", ac("bonjiur", off = setOf(4)))
        assertEquals("merci", ac("mercu", off = setOf(4)))
    }

    @Test fun missingApostrophesAndAccents() {
        assertEquals("j'ai", ac("jai"))
        assertEquals("c'est", ac("cest"))
        assertEquals("été", ac("ete"))
        assertEquals("été", ac("ete", prev = "faim"))
        assertEquals("aujourd'hui", ac("aujourdhui"))
        assertEquals("peut-être", ac("peutetre"))
    }

    @Test fun editsAndCase() {
        assertEquals("Bonjour", ac("Bonjoru"))      // lettres inversées, majuscule gardée
        assertEquals("demain", ac("demian"))
        assertEquals("rendez-vous", ac("rendezvous"))
    }

    @Test fun realWordsAreKept() {
        assertNull(ac("merci"))
        assertNull(ac("bon"))
        assertNull(ac("a"))
    }

    @Test fun completions() {
        val r = engine.forWord(type("aujour"), Context(null, false))
        assertTrue(r.candidates.map { it.text }.toString(), r.candidates.any { it.text == "aujourd'hui" })
    }

    @Test fun nextWords() {
        val after = engine.predict(Context("merci", false)).map { it.text }
        assertTrue(after.toString(), "beaucoup" in after)
        val start = engine.predict(Context(null, true)).map { it.text }
        assertTrue(start.toString(), "Je" in start)
    }

    @Test fun english() {
        assertEquals("thanks", ac("thnaks"))
        assertEquals("tomorrow", ac("tomorow", prev = "see"))
        assertNull(ac("hello"))
        val after = engine.predict(Context("thank", false)).map { it.text }
        assertTrue(after.toString(), "you" in after)
    }

    @Test fun offensiveIsNeverACorrection() {
        // « merdi » est plus proche de « merde » que de « merci » : on ne corrige pas vers un gros mot.
        val r = engine.forWord(type("merdr"), Context(null, false))
        assertTrue(r.autoCorrect != "merde")
    }

    @Test fun speed() {
        val words = listOf("bonjiur", "aujourdhui", "jai", "rendezvous", "mercu", "demian", "telephone", "anniversaire")
        repeat(3) { words.forEach { w -> engine.forWord(type(w), Context("je", false)) } }
        val t0 = System.nanoTime()
        var n = 0
        repeat(5) { words.forEach { w -> for (k in 1..w.length) { engine.forWord(type(w.substring(0, k)), Context("je", false)); n++ } } }
        val ms = (System.nanoTime() - t0) / 1e6 / n
        println("forWord : %.2f ms par lettre (JVM)".format(ms))
        assertTrue("trop lent : $ms ms", ms < 15)
    }
}
