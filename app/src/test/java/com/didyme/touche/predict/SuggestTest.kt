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
                182f + 31f,
            )
            g.keys.firstOrNull { it.spec.type == KeyType.CHAR && it.spec.text == "'" }?.let {
                prox.aposX = it.centerX; prox.aposY = (it.top + it.bottom) / 2
            }
            engine.proximity = prox
        }
    }

    /** Frappe au centre des touches de [typedAs], le mot visé étant ce qu'on tape. */
    private fun typeAs(word: String): Typed {
        val t = Typed()
        for (ch in word) { val j = prox.index(ch); t.add(ch.toString(), prox.xs[j], prox.ys[j]) }
        return t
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

    @Test fun innerCapitalsAreKept() {
        // Vu sur le Pixel : « ZapStore » devenait « Same-store ».
        for (w in listOf("ZapStore", "iPhone", "WhatsApp")) assertEquals(null, engine.forWord(typeAs2(w), Context(null, false)).autoCorrect)
        // Tout en capitales (verrouillage) : corrigé comme avant.
        assertEquals("BONJOUR", engine.forWord(typeAs2("BONJOJR"), Context(null, false)).autoCorrect)
    }

    /** Frappe au centre des touches, majuscules comprises. */
    private fun typeAs2(word: String): Typed {
        val t = Typed()
        for (ch in word) { val j = prox.index(ch.lowercaseChar()); t.add(ch.toString(), prox.xs[j], prox.ys[j]) }
        return t
    }

    @Test fun noHyphenAddedToKnownWords() {
        // « Offline » s'écrit aussi : pas de « Off-line » imposé (vu sur le Pixel).
        for (w in listOf("Offline", "email", "weekend")) assertEquals(null, ac(w))
        // Un mot qui n'existe pas sans trait d'union le reçoit toujours.
        assertEquals("lui-même", ac("luimeme"))
        assertEquals("peut-être", ac("peutetre"))
        assertEquals("été", ac("ete"))
        // Anglais seulement : le français l'écrit avec un trait d'union.
        assertEquals("rendez-vous", ac("rendezvous"))
    }

    @Test fun neighbourKeyTypos() {
        // « bonjiur » : le doigt est tombé sur i en visant o (voisines sur AZERTY).
        assertEquals("bonjour", ac("bonjiur", off = setOf(4)))
        assertEquals("merci", ac("mercu", off = setOf(4)))
    }

    @Test fun verticalNeighbours() {
        // u visé, j touché (juste en dessous) ; a visé, q touché (en dessous).
        assertEquals("bonjour", engine.forWord(typeAs("bonjojr"), Context(null, false)).autoCorrect)
        assertEquals("salut", engine.forWord(typeAs("sqlut"), Context(null, false)).autoCorrect)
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
        assertEquals("Bonjour", ac("Bonjoru", start = true))      // lettres inversées, majuscule gardée
        assertEquals("demain", ac("demian"))
        assertEquals("rendez-vous", ac("rendezvous"))
    }

    @Test fun realWordsAreKept() {
        assertNull(ac("merci"))
        assertNull(ac("ou"))
        assertNull(ac("la"))
        assertNull(ac("sur"))
        assertNull(ac("des"))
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

    @Test fun contextLanguage() {
        // Vu sur le Pixel : « un tesr » restait tel quel, « Ted » (une suite de « un » en anglais) devant.
        assertEquals("test", ac("tesr", prev = "un"))
        // « tes » est un mot : il reste, mais « test » est dans la barre (les deux cases à côté).
        val r = engine.forWord(type("tes"), Context("un", false))
        assertNull(r.autoCorrect)
        val bar = r.candidates.map { it.text }.filter { it != "tes" }.take(2)
        assertTrue(r.candidates.joinToString { it.text }, "test" in bar)
        // Après « un », plus de suites anglaises de hasard (« crunched », « poco »).
        val after = engine.predict(Context("un", false)).map { it.text }
        assertTrue(after.toString(), after.all { engine.dictionary("fr")!!.find(it) >= 0 })
    }

    @Test fun offensiveIsNeverACorrection() {
        // « merdi » est plus proche de « merde » que de « merci » : on ne corrige pas vers un gros mot.
        val r = engine.forWord(type("merdr"), Context(null, false))
        assertTrue(r.autoCorrect != "merde")
    }

    @Test fun learning() {
        val u = UserWords()
        val e = Suggest(listOf(dict("fr")), u).also { it.proximity = prox }
        // Un mot inconnu, tapé deux fois, devient une suggestion.
        repeat(2) { e.committed("Touchéphone", null, learn = true) }
        assertTrue(e.forWord(type("toucheph"), Context(null, false)).candidates.any { it.text == "Touchéphone" })
        // Oublié : plus proposé.
        u.forget("beaucoup")
        assertTrue("beaucoup" !in e.predict(Context("merci", false)).map { it.text })
        // Le doigt tombe toujours un peu à droite du « o » : le modèle se recentre.
        val j = prox.index('o')
        repeat(30) { e.learnTouch(Typed().apply { add("o", prox.xs[j] + 0.3f * prox.keyWidth, prox.ys[j]) }, "o") }
        assertTrue(u.offsetX('o') > 0.25f)
        // Sérialisation complète.
        val back = UserWords().apply { load(u.serialize()) }
        assertTrue(back.isKnown("Touchéphone") && back.isBlocked("beaucoup") && back.offsetX('o') > 0.25f)
    }

    @Test fun doubledLetters() {
        assertEquals("fonctionne", ac("fonctione", prev = "ça"))
        assertEquals("fonctionne", ac("fonctionnne", prev = "ça"))
        assertEquals("ça", ac("ca"))
        assertEquals("appelle", ac("apelle", prev = "je"))
        assertEquals("tomorrow", ac("tommorow", prev = "see"))
    }

    /** Toutes les fautes simples d'un mot : touche voisine, lettre oubliée, lettres inversées. */
    private fun slips(word: String): List<Pair<String, Typed>> {
        val out = ArrayList<Pair<String, Typed>>()
        for (i in word.indices) {
            // Doigt tombé sur une voisine : touché à mi-chemin du centre voisin (frappe réaliste).
            val j = prox.index(word[i])
            for (k in prox.chars.indices) {
                if (k == j) continue
                val dx = (prox.xs[k] - prox.xs[j]) / prox.keyWidth
                val dy = (prox.ys[k] - prox.ys[j]) / prox.rowHeight
                if (dx * dx + dy * dy > 1.3f * 1.3f) continue
                val t = Typed()
                word.forEachIndexed { q, ch ->
                    val m = prox.index(ch)
                    if (q == i) t.add(prox.chars[k].toString(), (prox.xs[m] + prox.xs[k] * 2) / 3, (prox.ys[m] + prox.ys[k] * 2) / 3)
                    else t.add(ch.toString(), prox.xs[m], prox.ys[m])
                }
                out += t.toString() to t
            }
            out += (word.removeRange(i, i + 1)).let { it to typeAs(it) }
            if (i < word.length - 1) out += (word.substring(0, i) + word[i + 1] + word[i] + word.substring(i + 2)).let { it to typeAs(it) }
        }
        return out
    }

    @Test fun slipsNeverBecomeAnotherWord() {
        val bad = ArrayList<String>()
        for ((target, prev) in listOf("bien" to "très", "bien" to "ça", "marche" to "ça", "marche" to "ne", "merci" to null, "demain" to "à")) {
            for ((typed, t) in slips(target)) {
                val ac = engine.forWord(t, Context(prev, prev == null)).autoCorrect
                if (ac != null && ac != target) bad += "$prev $typed → $ac"
            }
        }
        println("GLISSEMENTS mal corrigés (${bad.size}) : " + bad.joinToString(" ; "))
        // Référence au 12/11 : 3 cas discutables (« ça vien » → « vient », « ça ien » → « in »,
        // « ne marce » → « parce ») ; au-delà, c'est une régression.
        assertTrue(bad.toString(), bad.size <= 3)
    }

    @Test fun sentenceBench() {
        val text = "bonjour je voulais te dire que ca fonctione tres bien maintenant et que les suggestions arrivent vite merci beaucoup pour hier soir on se voit demain apres le travail"
        val words = text.split(" ")
        repeat(2) { words.forEach { w -> for (k in 1..w.length) engine.forWord(type(w.substring(0, k)), Context("je", false)) } }
        val times = ArrayList<Pair<Double, String>>()
        repeat(3) {
            var prev: String? = null
            words.forEach { w ->
                for (k in 1..w.length) {
                    val a = System.nanoTime(); engine.forWord(type(w.substring(0, k)), Context(prev, prev == null))
                    times += (System.nanoTime() - a) / 1e6 to w.substring(0, k)
                }
                prev = w
            }
        }
        val sorted = times.map { it.first }.sorted()
        times.sortBy { -it.first }
        println("PHRASE p50 %.2f p95 %.2f max %.2f ; pires : %s".format(sorted[sorted.size / 2], sorted[sorted.size * 95 / 100], sorted.last(),
            times.distinctBy { it.second }.take(8).joinToString { "%s=%.1f".format(it.second, it.first) }))
    }

    @Test fun speed() {
        val words = listOf("bonjiur", "aujourdhui", "jai", "rendezvous", "mercu", "demian", "telephone", "anniversaire")
        repeat(3) { words.forEach { w -> engine.forWord(type(w), Context("je", false)) } }
        val t0 = System.nanoTime()
        var n = 0
        repeat(5) { words.forEach { w -> for (k in 1..w.length) { engine.forWord(type(w.substring(0, k)), Context("je", false)); n++ } } }
        val ms = (System.nanoTime() - t0) / 1e6 / n
        println("forWord : %.2f ms par lettre (JVM)".format(ms))
        val times = ArrayList<Pair<Double, String>>()
        val more = words + listOf("extraordinaire", "malheureusement", "félicitations", "probablement", "qu'est-ce", "anticonstitutionnellement", "rendezvoud", "telephonr")
        repeat(3) { more.forEach { w -> for (k in 1..w.length) {
            val a = System.nanoTime(); engine.forWord(type(w.substring(0, k)), Context("je", false))
            times += (System.nanoTime() - a) / 1e6 to w.substring(0, k) } } }
        times.sortBy { -it.first }
        val sorted = times.map { it.first }.sorted()
        println("forWord p50 %.2f p95 %.2f max %.2f ; pires : %s".format(sorted[sorted.size / 2], sorted[sorted.size * 95 / 100], sorted.last(), times.take(6).joinToString { "%s=%.1f".format(it.second, it.first) }))
        assertTrue("trop lent : $ms ms", ms < 15)
    }

    /** Un moteur neuf (mêmes dictionnaires, rien d'appris), pour ne pas toucher aux autres tests. */
    private fun fresh() = Suggest(engine.dicts, UserWords()).also { it.proximity = prox }

    @Test fun refusedCorrectionIsNotRepeated() {
        val e = fresh()
        fun ac() = e.forWord(typeAs("bonjojr"), Context(null, false)).autoCorrect
        assertEquals("bonjour", ac())
        // ⌫ juste après : plus de correction dans ce champ…
        e.refused("bonjojr", "bonjour", learn = true)
        assertNull(ac())
        // … mais de nouveau dans le suivant : un seul refus peut être un accident.
        e.newField()
        assertEquals("bonjour", ac())
        // Deux refus : c'est fini, sauf si vous la choisissez vous-même dans la barre.
        e.refused("bonjojr", "bonjour", learn = true)
        e.newField()
        assertNull(ac())
        assertTrue(e.forWord(typeAs("bonjojr"), Context(null, false)).candidates.any { it.text == "bonjour" })
        e.picked("bonjojr", "bonjour")
        assertEquals("bonjour", ac())
        // Hors apprentissage (mot de passe, navigation privée) : rien n'est gardé.
        val f = fresh()
        f.refused("bonjojr", "bonjour", learn = false); f.refused("bonjojr", "bonjour", learn = false)
        f.newField()
        assertEquals("bonjour", f.forWord(typeAs("bonjojr"), Context(null, false)).autoCorrect)
    }

    @Test fun refusedJoinIsNotRepeated() {
        val e = fresh()
        e.refused("vec", "avec", learn = false)
        assertTrue(e.isRefused("vec", "avec", false))
        e.newField()
        assertTrue(!e.isRefused("vec", "avec", false))
    }

    @Test fun handFixIsLearned() {
        val e = fresh()
        fun r() = e.forWord(typeAs("sqlut"), Context(null, false))
        assertEquals("salut", r().autoCorrect)
        // Corrigé à la main en « salue » : proposé en tête, et « salut » n'est plus mis d'office.
        e.fixedByHand("sqlut", "salut", "salue")
        assertEquals("salue", r().candidates.first().text)
        assertNull(r().autoCorrect)
        // Une 2ᵉ fois : Touche le corrige seul.
        e.fixedByHand("sqlut", "salut", "salue")
        assertEquals("salue", r().autoCorrect)
        assertEquals("Salue", e.forWord(typeAs2("Sqlut"), Context(null, true)).autoCorrect)
        // Défaite ensuite par ⌫ : la faute apprise est oubliée.
        e.refused("sqlut", "salue", learn = true)
        e.newField()
        assertTrue(r().autoCorrect != "salue")
    }

    @Test fun changedMindIsNotAFix() {
        val e = fresh()
        // Un vrai mot remplacé par un autre : pas une faute.
        e.fixedByHand("chat", "chat", "chien"); e.fixedByHand("chat", "chat", "chien")
        assertTrue(e.forWord(typeAs("chat"), Context(null, false)).autoCorrect == null)
        // Trop loin de la frappe : un autre mot, pas une correction.
        e.fixedByHand("bjrr", "bjrr", "bonjour"); e.fixedByHand("bjrr", "bjrr", "bonjour")
        assertTrue(e.forWord(typeAs("bjrr"), Context(null, false)).autoCorrect != "bonjour")
        // Retapé tel qu'avant la correction : compté comme un refus.
        e.fixedByHand("bonjojr", "bonjour", "bonjojr"); e.fixedByHand("bonjojr", "bonjour", "bonjojr")
        e.newField()
        assertNull(e.forWord(typeAs("bonjojr"), Context(null, false)).autoCorrect)
    }

    @Test fun memoryIsSaved() {
        val u = UserWords()
        u.refuse("bonjojr", "bonjour"); u.fixed("sqlut", "salue"); u.fixed("sqlut", "salue")
        val v = UserWords().also { it.load(u.serialize()) }
        assertEquals(1, v.refusals("bonjojr", "bonjour"))
        assertEquals("salue" to 2, v.fixOf("sqlut"))
    }
}
