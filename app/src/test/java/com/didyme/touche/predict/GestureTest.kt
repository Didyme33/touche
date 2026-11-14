package com.didyme.touche.predict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.Random
import kotlin.math.sqrt

/**
 * Le banc des gestes : des tracés artificiels, avec ce qu'a un vrai doigt (il vise à côté des
 * lettres, coupe les virages, tremble un peu), pour les mots les plus courants.
 */
class GestureTest {

    companion object {
        lateinit var engine: Suggest
        lateinit var prox: Proximity
        lateinit var decoder: GestureDecoder

        @BeforeClass @JvmStatic fun setUp() {
            SuggestTest.setUp()
            engine = SuggestTest.engine
            prox = SuggestTest.prox
            decoder = GestureDecoder(engine)
        }

        /** Tracé de [word] : centres des touches décalés au hasard, virages arrondis, tremblement. */
        fun trace(word: String, rnd: Random, aim: Float = 0.22f, jitter: Float = 0.03f, cut: Float = 0.4f, apos: Boolean = false): GesturePath {
            // [apos] : le doigt passe par la touche apostrophe (« d » → ' → « appoint »).
            val key = if (apos) Dictionary.keyOf(word.replace('\'', '\u0001')).replace('\u0001', '\'') else Dictionary.keyOf(word)
            val tx = ArrayList<Float>(); val ty = ArrayList<Float>()
            var last = ' '
            for (c in key) {
                if (c == last) continue
                last = c
                val j = prox.index(c)
                val x = if (c == '\'') prox.aposX else prox.xs[j]
                val y = if (c == '\'') prox.aposY else prox.ys[j]
                tx += x / prox.keyWidth + (rnd.nextGaussian() * aim).toFloat()
                ty += y / prox.rowHeight + (rnd.nextGaussian() * aim).toFloat()
            }
            if (tx.size == 1) { tx += tx[0] + 0.6f; ty += ty[0] }
            // Virages arrondis sur une distance bornée (un doigt coupe un peu, jamais d'une touche entière).
            val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
            xs += tx[0]; ys += ty[0]
            for (i in 1 until tx.size - 1) {
                val inL = sqrt((tx[i] - tx[i - 1]) * (tx[i] - tx[i - 1]) + (ty[i] - ty[i - 1]) * (ty[i] - ty[i - 1]))
                val outL = sqrt((tx[i + 1] - tx[i]) * (tx[i + 1] - tx[i]) + (ty[i + 1] - ty[i]) * (ty[i + 1] - ty[i]))
                val r = minOf(cut, inL / 3, outL / 3)
                val ax = tx[i] - (tx[i] - tx[i - 1]) / inL * r; val ay = ty[i] - (ty[i] - ty[i - 1]) / inL * r
                val bx = tx[i] + (tx[i + 1] - tx[i]) / outL * r; val by = ty[i] + (ty[i + 1] - ty[i]) / outL * r
                for (k in 0..4) {
                    val t = k / 4f; val u = 1 - t
                    xs += u * u * ax + 2 * u * t * tx[i] + t * t * bx; ys += u * u * ay + 2 * u * t * ty[i] + t * t * by
                }
            }
            xs += tx.last(); ys += ty.last()
            val p = GesturePath()
            for (i in 0 until xs.size - 1) {
                val seg = sqrt((xs[i + 1] - xs[i]) * (xs[i + 1] - xs[i]) + (ys[i + 1] - ys[i]) * (ys[i + 1] - ys[i]))
                val n = maxOf(1, (seg / 0.08f).toInt())
                for (k in 0 until n) {
                    val f = k / n.toFloat()
                    p.add((xs[i] + (xs[i + 1] - xs[i]) * f + rnd.nextGaussian().toFloat() * jitter) * prox.keyWidth,
                        (ys[i] + (ys[i + 1] - ys[i]) * f + rnd.nextGaussian().toFloat() * jitter) * prox.rowHeight)
                }
            }
            p.add(xs.last() * prox.keyWidth, ys.last() * prox.rowHeight)
            return p
        }

        /** Les [n] mots les plus fréquents d'une langue, traçables (deux lettres ou plus). */
        fun common(lang: String, n: Int): List<String> {
            val d = engine.dictionary(lang)!!
            val idx = (0 until d.wordCount).filter { !d.isOffensive(it) }.sortedBy { d.cost(it) }
            val out = ArrayList<String>(); val seen = HashSet<String>()
            for (i in idx) {
                val w = d.word(i)
                val k = Dictionary.keyOf(w)
                if (k.length < 2 || k.any { prox.index(it) < 0 } || w.any { it.isDigit() } || w.first().isUpperCase()) continue
                if (!seen.add(k)) continue
                out += w
                if (out.size == n) break
            }
            return out
        }
    }

    private fun first(word: String, prev: String? = null, seed: Long = 1, apos: Boolean = false) =
        decoder.decode(trace(word, Random(seed), apos = apos), Context(prev, false)).firstOrNull()?.text

    @Test fun show() {
        for (w in listOf("que", "bonjour", "deja", "and", "dans", "bien")) {
            val c = decoder.decode(trace(w, Random(3)), Context(null, false), 5)
            println("VOIR $w : " + c.joinToString { "%s %.1f/%.1f".format(it.text, it.total, it.match) })
        }
    }

    @Test fun simpleWords() {
        assertEquals("bonjour", first("bonjour"))
        assertEquals("merci", first("merci"))
        assertEquals("maison", first("maison", prev = "la"))
    }

    @Test fun accentsAndApostrophes() {
        assertEquals("déjà", first("deja"))
        assertEquals("j'ai", first("jai"))
        assertEquals("aujourd'hui", first("aujourdhui"))
        assertEquals("belle", first("belle"))
    }

    @Test fun throughApostropheKey() {
        assertEquals("d'appoint", first("d'appoint", apos = true))
        assertEquals("l'école", first("l'école", apos = true))
        assertEquals("aujourd'hui", first("aujourd'hui", apos = true))
        assertEquals("qu'il", first("qu'il", apos = true))
        // Sans passer par la touche, rien ne change.
        assertEquals("d'appoint", first("d'appoint"))
    }

    /** Les mots à apostrophe, tracés en passant par la touche ' ou non. */
    private fun rateApostrophes(aim: Float, apos: Boolean) {
        val words = common("fr", 5000).filter { '\'' in it }
        val rnd = Random(42); var ok = 0; var ok3 = 0; val misses = ArrayList<String>()
        for (w in words) {
            val c = decoder.decode(trace(w, rnd, aim, apos = apos), Context(null, false), 3)
            val k = Dictionary.keyOf(w)
            if (c.firstOrNull()?.let { Dictionary.keyOf(it.text) } == k) ok++ else if (misses.size < 30) misses += "$w→${c.firstOrNull()?.text}"
            if (c.any { Dictionary.keyOf(it.text) == k }) ok3++
        }
        println("GESTE apostrophes n=${words.size} visée ±$aim${if (apos) " par la touche '" else ""} : 1er %.1f %% · 3 premiers %.1f %%".format(
            100f * ok / words.size, 100f * ok3 / words.size))
        println("  ratés : " + misses.joinToString(" "))
    }

    /** Taux de réussite : premier choix (même clé), et parmi les trois premiers. Rendu pour le README. */
    private fun rate(lang: String, n: Int, aim: Float = 0.22f): Triple<Float, Float, List<String>> {
        val words = common(lang, n)
        val rnd = Random(42)
        var top1 = 0; var top3 = 0
        val misses = ArrayList<String>()
        val times = ArrayList<Double>()
        val slow = ArrayList<Pair<Double, String>>()
        for (w in words) {
            val t = trace(w, rnd, aim)
            val a = System.nanoTime()
            val c = decoder.decode(t, Context(null, false), 3)
            times += (System.nanoTime() - a) / 1e6
            slow += times.last() to w
            val key = Dictionary.keyOf(w)
            val keys = c.map { Dictionary.keyOf(it.text) }
            if (keys.firstOrNull() == key) top1++ else if (misses.size < 40) misses += "$w→${c.firstOrNull()?.text}"
            if (key in keys) top3++
        }
        times.sort()
        println("GESTE $lang n=${words.size} visée ±$aim : 1er %.1f %% · 3 premiers %.1f %% · temps p50 %.2f p95 %.2f max %.2f ms".format(
            100f * top1 / words.size, 100f * top3 / words.size, times[times.size / 2], times[times.size * 95 / 100], times.last()))
        println("  ratés : " + misses.joinToString(" "))
        println("  lents : " + slow.sortedBy { -it.first }.take(8).joinToString { "%s=%.0f".format(it.second, it.first) })
        return Triple(top1.toFloat() / words.size, top3.toFloat() / words.size, misses)
    }

    /** Recherche de réglages : présente si le fichier build/gesture-tune existe. */
    @Test fun tune() {
        if (!java.io.File("build/gesture-tune").exists()) return
        val fr = common("fr", 1500); val en = common("en", 1500)
        fun score1(aim: Float): Float {
            var ok = 0; var n = 0
            for ((ws, seed) in listOf(fr to 7L, en to 8L)) {
                val rnd = Random(seed)
                for (w in ws) {
                    val c = decoder.decode(trace(w, rnd, aim), Context(null, false), 1)
                    if (c.firstOrNull()?.let { Dictionary.keyOf(it.text) } == Dictionary.keyOf(w)) ok++
                    n++
                }
            }
            return 100f * ok / n
        }
        val D = GestureDecoder
        fun score(): String = "%.1f / %.1f".format(score1(0.22f), score1(0.35f))
        println("TUNE base " + score())
        for (v in listOf(2.5f, 3f)) { val o = D.LOC; D.LOC = v; println("TUNE LOC=$v " + score()); D.LOC = o }
        for (v in listOf(1.4f)) { val o = D.RADIUS; D.RADIUS = v; println("TUNE RAD=$v " + score()); D.RADIUS = o }
        for (v in listOf(8)) { val o = D.START_POINTS; D.START_POINTS = v; println("TUNE START=$v " + score()); D.START_POINTS = o }
        for (v in listOf(0.5f)) { val o = D.START_SKIP; D.START_SKIP = v; D.END_SKIP = v; println("TUNE SKIP=$v " + score()); D.START_SKIP = o; D.END_SKIP = o }
        for (v in listOf(0.25f)) { val o = D.TOLERANCE; D.TOLERANCE = v; println("TUNE TOL=$v " + score()); D.TOLERANCE = o }
    }

    /**
     * Rejoue les tracés d'un rapport du banc (lignes « · mot → choisi : x,y x,y… », collées dans
     * build/gesture-replay.txt) avec la géométrie du Pixel : ce que le décodeur en tire, et pourquoi.
     */
    @Test fun replay() {
        val f = java.io.File("build/gesture-replay.txt")
        if (!f.exists()) return
        for (line in f.readLines()) {
            val i = line.indexOf(" : ")
            if (i < 0 || !line.substring(i + 3).trim().first().isDigit()) continue
            val label = line.substring(0, i).trim().removePrefix("·").trim()
            val path = GesturePath.decode(line.substring(i + 3))
            val c = decoder.decode(path, Context(null, false), 6)
            println("REJOUÉ $label (${path.size} points) : " + c.joinToString { "%s %.1f (forme %.1f)".format(it.text, it.total, it.match) })
        }
    }

    /** Des phrases, chaque mot tracé avec le mot d'avant comme contexte, comme au clavier. */
    private fun sentences() {
        val texts = listOf(
            "bonjour je voulais te dire que tout va bien ici on se voit demain soir pour le dîner",
            "merci beaucoup pour hier c'était vraiment très sympa on refait ça bientôt",
            "je suis déjà à la maison tu peux passer quand tu veux",
            "est-ce que tu as reçu mon message à propos de la réunion de jeudi",
            "il fait beau aujourd'hui alors on va se promener au bord de la mer",
            "hello I just wanted to say thank you for the lovely evening",
            "can you send me the address of the restaurant please",
            "we are going to be a little late because of the traffic",
        )
        val rnd = Random(5)
        var ok = 0; var n = 0
        val misses = ArrayList<String>()
        for (t in texts) {
            var prev: String? = null
            for (w in t.split(" ")) {
                if (Dictionary.keyOf(w).length >= 2) {
                    val c = decoder.decode(trace(w, rnd), Context(prev, prev == null), 3)
                    if (c.firstOrNull()?.text.equals(w, ignoreCase = true)) ok++ else misses += "$w→${c.firstOrNull()?.text}"
                    n++
                }
                prev = w
            }
        }
        println("GESTE phrases : %d/%d mots exacts (%.1f %%) ; ratés : %s".format(ok, n, 100f * ok / n, misses.joinToString(" ")))
    }

    @Test fun bench() {
        // Chauffe.
        common("fr", 200).forEach { decoder.decode(trace(it, Random(1)), Context(null, false)) }
        val n = System.getProperty("gesture.n")?.toInt() ?: 5000
        val fr = rate("fr", n)
        val en = rate("en", n)
        rate("fr", n, aim = 0.35f)
        for (aim in listOf(0.22f, 0.35f)) for (apos in listOf(false, true)) rateApostrophes(aim, apos)
        sentences()
        assertTrue(fr.first > 0.7f && en.first > 0.7f)
    }
}
