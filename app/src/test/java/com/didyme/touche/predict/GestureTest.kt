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
        fun trace(word: String, rnd: Random, aim: Float = 0.22f, jitter: Float = 0.03f, cut: Float = 0.4f, apos: Boolean = false, short: Float = 0f): GesturePath {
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
            // Un vrai doigt fait demi-tour avant la touche (vu sur le Pixel : jusqu'à 1,4 touche au
            // bord du clavier) : chaque virage recule vers le point d'avant, de 0 à [short] touche.
            if (short > 0f) for (i in 1 until tx.size - 1) {
                val dx = tx[i] - tx[i - 1]; val dy = ty[i] - ty[i - 1]
                val l = sqrt(dx * dx + dy * dy)
                if (l < 1e-3f) continue
                val back = minOf(short * rnd.nextFloat(), l * 0.5f)
                tx[i] -= dx / l * back; ty[i] -= dy / l * back
            }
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

    /** De vrais tracés du Pixel (rapport 0.7.8), avec sa géométrie : le doigt tourne avant les touches. */
    @Test fun realTraces() {
        engine.proximity = proxFromReport(PIXEL_GEOMETRY)
        try {
            // « clavier » : le demi-tour vers le a se fait à 1,4 touche du centre (donnait « fléchie »).
            assertEquals("clavier", decoder.decode(GesturePath.decode(CLAVIER), Context(null, false)).first().text)
        } finally { engine.proximity = prox }
    }

    /**
     * Rapport 0.10.1 : les décalages appris à la frappe (rangée du haut tapée 0,2 touche plus bas)
     * ne doivent pas déplacer les touches des gestes ; décalé, « gisement » devenait « cisaillent ».
     */
    @Test fun tapOffsetsDoNotMoveGestures() {
        engine.proximity = proxFromReport(PIXEL_GEOMETRY)
        try {
            for (c in "azertyuiop") repeat(25) { engine.user.touched(c, 0f, 0.22f) }
            for (c in "qsdfghjklm") repeat(25) { engine.user.touched(c, 0.1f, 0.1f) }
            assertEquals("gisement", decoder.decode(GesturePath.decode(GISEMENT), Context(null, false)).first().text)
        } finally { engine.proximity = prox; engine.user.clear() }
    }

    /**
     * Rejoue les tracés d'un rapport du banc (lignes « · mot → choisi : x,y x,y… », collées dans
     * build/gesture-replay.txt) avec la géométrie du Pixel : ce que le décodeur en tire, et pourquoi.
     */
    @Test fun replay() {
        val f = java.io.File("build/gesture-replay.txt")
        if (!f.exists()) return
        val lines = f.readLines()
        // La géométrie du téléphone, lue dans le rapport (« touche 99×137 px ; centres a=56,76 q=… w=… »).
        lines.firstOrNull { "centres" in it }?.let { g -> engine.proximity = proxFromReport(g) }
        // Les décalages appris du téléphone (« a +0,12/+0,17 · … »), s'ils sont collés aussi.
        val offsets = lines.firstOrNull { "décalages appris" in it }
        if (offsets != null && System.getenv("REPLAY_OFFSETS") != null) {
            Regex("([a-z]) ([+-]\\d,\\d+)/([+-]\\d,\\d+)").findAll(offsets).forEach { m ->
                val c = m.groupValues[1][0]
                val dx = m.groupValues[2].replace(',', '.').toFloat(); val dy = m.groupValues[3].replace(',', '.').toFloat()
                repeat(25) { engine.user.touched(c, dx, dy) }
            }
            println("REJOUÉ avec les décalages appris")
        }
        for (line in lines) {
            val i = line.indexOf(" : ")
            if (i < 0 || !line.substring(i + 3).trim().first().isDigit()) continue
            val label = line.substring(0, i).trim().removePrefix("·").trim()
            val path = GesturePath.decode(line.substring(i + 3))
            val c = decoder.decode(path, Context(null, false), 6)
            if (" → " !in label) continue
            println("REJOUÉ $label (${path.size} points) : " + c.joinToString { "%s %.1f (forme %.1f)".format(it.text, it.total, it.match) })
            for (w in "toujours,autre".split(',').filter { it.isNotBlank() })
                println("   $w : forme %.1f · %s".format(decoder.shapeOf(path, w), decoder.trace(path, w)))
        }
        engine.proximity = prox
        engine.user.clear()
    }

    private val PIXEL_GEOMETRY = "touche 99×137 px ; centres a=56,76 q=56,213 w=205,351 p=951,76 m=951,213 '=802,351"
    /** « autre » au Pixel (rapport 0.10.2) : le doigt dépasse le u d'une touche et demie avant de revenir. */
    @Test fun overshootBeforeTurn() {
        engine.proximity = proxFromReport(PIXEL_GEOMETRY)
        try {
            assertEquals("autre", decoder.decode(GesturePath.decode(AUTRE), Context(null, false)).first().text)
        } finally { engine.proximity = prox }
    }

    private val AUTRE = "49,73 143,70 173,66 208,63 232,60 266,58 293,59 321,60 349,62 378,65 405,65 434,66 467,65 499,65 528,65 553,66 579,69 612,75 641,84 669,91 695,98 720,104 749,112 774,120 749,127 724,118 699,113 673,107 649,100 621,91 596,83 568,77 543,74 515,73 490,69 460,64 432,61 404,59 376,58 350,57 325,59 299,63 276,71 251,67 249,64"
    private val GISEMENT = "428,267 518,220 545,207 567,195 593,178 621,162 651,149 679,139 703,130 727,116 746,97 716,88 688,84 657,80 631,82 600,92 574,100 549,110 518,119 492,126 467,134 441,141 414,147 389,153 358,162 332,169 304,174 275,180 249,183 224,190 198,198 173,205 171,177 187,152 198,129 212,100 223,77 236,53 256,33 277,18 301,9 327,10 353,13 386,20 412,26 444,34 468,40 493,45 517,53 541,61 564,70 597,81 627,92 656,102 683,109 708,118 735,126 769,139 792,150 820,164 851,180 878,197 901,209 870,197 848,180 821,161 789,139 755,120 718,101 682,86 649,74 617,64 588,58 559,51 531,47 506,44 480,43 449,44 420,45 386,46 358,46 331,44 304,43 279,43 253,44 228,46 252,64 279,73 303,83 329,93 354,104 379,114 411,130 432,143 455,156 478,169 501,183 521,198 541,215 562,234 583,257 607,280 628,302 647,320 667,342 683,364 694,388 698,413 682,393 664,370 649,349 635,328 620,302 602,271 588,249 573,226 558,203 543,182 523,155 507,135 491,115 475,95 457,88"
    private val CLAVIER = "384,372 474,325 502,313 535,299 569,286 603,274 636,263 671,255 705,248 731,243 761,238 786,232 815,227 841,227 865,234 841,243 810,238 777,231 746,222 709,212 672,203 639,194 607,186 575,181 544,175 515,171 489,168 454,163 428,159 401,155 372,150 344,145 319,140 292,135 267,128 245,115 224,101 199,93 211,119 223,146 235,172 248,196 262,217 280,242 302,266 325,287 348,307 368,324 389,339 412,357 432,372 458,388 486,396 513,394 539,387 561,373 577,352 591,328 610,302 631,276 647,258 664,239 682,219 699,199 716,179 728,155 734,128 724,102 697,86 673,78 642,71 617,66 591,62 563,59 536,57 509,55 482,55 452,57 419,61 383,64 351,68 325,73 299,81 275,89 251,100 263,72 291,59 314,51 338,43 363,36 386,40"

    /** Les touches AZERTY d'après les centres du rapport (rangées régulières). */
    private fun proxFromReport(line: String): Proximity {
        val m = Regex("touche (\\d+)×(\\d+)").find(line)!!
        val kw = m.groupValues[1].toFloat(); val rh = m.groupValues[2].toFloat()
        fun at(c: String) = Regex(" ${Regex.escape(c)}=(\\d+),(\\d+)").find(line)!!.groupValues.let { it[1].toFloat() to it[2].toFloat() }
        val a = at("a"); val q = at("q"); val w = at("w"); val p = at("p")
        val step = (p.first - a.first) / 9
        val chars = ArrayList<Char>(); val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        "azertyuiop".forEachIndexed { i, c -> chars += c; xs += a.first + i * step; ys += a.second }
        "qsdfghjklm".forEachIndexed { i, c -> chars += c; xs += q.first + i * step; ys += q.second }
        "wxcvbn".forEachIndexed { i, c -> chars += c; xs += w.first + i * step; ys += w.second }
        return Proximity(chars.toCharArray(), xs.toFloatArray(), ys.toFloatArray(), kw, rh).apply {
            if ("'=" in line) at("'").let { aposX = it.first; aposY = it.second }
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

    /** Banc des sauts de lettre : réglages comparés (fichier build/gesture-skip pour lancer). */
    @Test fun skipCompare() {
        if (!java.io.File("build/gesture-skip").exists()) return
        val D = GestureDecoder
        val n = System.getenv("SKIP_N")?.toInt() ?: 1500
        // « sauts:dépassement:coût » ; le dernier réglage reste pour le rejeu.
        val configs = (System.getenv("SKIP_CONFIGS") ?: "0:0:0.6,0:1.6:0.6").split(',')
        for (c in configs) {
            val f = c.split(':')
            D.MAX_SKIPS = f[0].toInt(); D.OVERSHOOT = f[1].toFloat(); D.OVER_DEV = f[2].toFloat(); D.TURN_SLACK = f.getOrNull(3)?.toFloat() ?: 1f; D.REVERSAL_MIN = f.getOrNull(4)?.toFloat() ?: 0.7f
            println("SKIP config $c")
            if (n > 0) { rate("fr", n); rate("en", n); rate("fr", n, aim = 0.35f) }
            replay()
        }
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

    /**
     * Tracés appris : présent si build/gesture-shapes existe. SHAPE_CONFIGS = « écart:gain,… ».
     * 1. Tracés du Pixel (build/gesture-replay.txt) : chaque tracé raté de « autre » et « toujours »,
     *    décodé après avoir appris les autres (comme si on les avait effacés puis retapés).
     * 2. Banc : 400 mots appris d'un tracé chacun, puis 5 000 mots retracés autrement ; les mots
     *    appris doivent gagner, les autres ne pas perdre.
     */
    @Test fun shapeCompare() {
        if (!java.io.File("build/gesture-shapes").exists()) return
        val configs = (System.getenv("SHAPE_CONFIGS") ?: "0.6:6").split(',').map { c -> c.split(':').map { it.toFloat() } }
        val f = java.io.File("build/gesture-replay.txt")
        val lines = if (f.exists()) f.readLines() else emptyList()
        val geo = lines.firstOrNull { "centres" in it }
        val traces = lines.mapNotNull { line ->
            val i = line.indexOf(" : ")
            if (i < 0 || !line.substring(i + 3).trim().first().isDigit()) return@mapNotNull null
            line.substring(0, i).trim().removePrefix("·").trim().substringBefore(" →") to GesturePath.decode(line.substring(i + 3))
        }.toMap()
        val groups = mapOf("autre" to listOf("aime", "allez", "aille", "aie"), "toujours" to listOf("robots", "Robbie", "Tobie"))
        // Les endroits de début et de fin des tracés de « toujours » (contrôle d'[endsMatch]).
        geo?.let { g -> val pr = proxFromReport(g); for (nm in listOf("robots", "Robbie", "Tobie")) traces[nm]?.let { t ->
            println("  $nm : début %.1f,%.1f fin %.1f,%.1f · t %.1f,%.1f s %.1f,%.1f".format(t.xs[0] / pr.keyWidth, t.ys[0] / pr.rowHeight,
                t.xs[t.size - 1] / pr.keyWidth, t.ys[t.size - 1] / pr.rowHeight, pr.xs[pr.index('t')] / pr.keyWidth, pr.ys[pr.index('t')] / pr.rowHeight,
                pr.xs[pr.index('s')] / pr.keyWidth, pr.ys[pr.index('s')] / pr.rowHeight)) } }
        val n = System.getenv("SHAPE_N")?.toInt() ?: 5000
        for (cfg in configs) {
            GestureDecoder.SHAPE_MATCH = cfg[0]; GestureDecoder.SHAPE_GAIN = cfg[1]; GestureDecoder.SHAPE_MAX_WEIGHT = cfg.getOrElse(2) { 0f }
            println("FORMES écart ${cfg[0]} gain ${cfg[1]} part du max ${cfg.getOrElse(2) { 0f }}")
            if (geo != null) for ((word, names) in groups) {
                val ranks = names.filter { it in traces }.map { name ->
                    val e = Suggest(engine.dicts, UserWords()).also { it.proximity = proxFromReport(geo) }
                    val costs = names.filter { it != name && it in traces }.map { o ->
                        val sh = e.gestures.shape(traces.getValue(o))!!
                        e.gestures.learnErased(word, sh)
                    }
                    val c = e.gestures.decode(traces.getValue(name), Context(null, false), 6)
                    val r = c.indexOfFirst { it.text == word }
                    "$name→${c.first().text}" + (if (r > 0) " ($word ${r + 1}ᵉ)" else if (r < 0) " ($word absent)" else "") + " appris ${costs.count { it }}/${costs.size}"
                }
                println("  $word : " + ranks.joinToString(" · "))
            }
            // Banc synthétique.
            val e = Suggest(engine.dicts, UserWords()).also { it.proximity = prox }
            val words = common("fr", n)
            val learned = words.shuffled(Random(7)).take(400).toSet()
            val rnd0 = Random(99)
            for (w in learned) e.gestures.learnShape(w, e.gestures.shape(trace(w, rnd0, 0.35f, short = 0.6f))!!)
            var hitL = 0; var hitO = 0; var baseL = 0; var baseO = 0
            val rnd = Random(42)
            val times = ArrayList<Double>()
            val lost = ArrayList<String>()
            for (w in words) {
                val t = trace(w, rnd, 0.3f, short = 0.6f)
                val key = Dictionary.keyOf(w)
                val a = System.nanoTime()
                val got = e.gestures.decode(t, Context(null, false), 1).firstOrNull()?.let { Dictionary.keyOf(it.text) }
                times += (System.nanoTime() - a) / 1e6
                val base = decoder.decode(t, Context(null, false), 1).firstOrNull()?.let { Dictionary.keyOf(it.text) }
                if (w in learned) { if (got == key) hitL++; if (base == key) baseL++ } else { if (got == key) hitO++; if (base == key) baseO++
                    if (base == key && got != key && lost.size < 25) lost += "$w→$got" }
            }
            times.sort()
            val nl = learned.size; val no = words.size - nl
            println("  banc : mots appris %.1f %% (sans : %.1f %%) · autres %.1f %% (sans : %.1f %%) · p95 %.2f ms".format(
                100f * hitL / nl, 100f * baseL / nl, 100f * hitO / no, 100f * baseO / no, times[times.size * 95 / 100]))
            println("  perdus : " + lost.joinToString(" "))
        }
        GestureDecoder.SHAPE_MATCH = 1.0f; GestureDecoder.SHAPE_GAIN = 10f; GestureDecoder.SHAPE_MAX_WEIGHT = 0.4f
    }

    // Tracés ratés du Pixel (rapport 0.10.2) : « autre » lu « aime » et « allez », « toujours » lu « robots » et « Tobie ».
    private val AUTRE_AIME = "55,87 145,105 171,106 199,106 226,106 261,106 297,106 334,105 370,105 405,105 439,103 477,101 511,98 541,95 568,94 597,95 624,97 650,102 677,108 703,117 728,126 754,135 780,147 803,157 782,141 757,133 725,125 699,119 671,113 642,104 613,95 580,86 548,77 516,69 486,63 458,58 431,54 404,51 377,50 352,52 325,61 299,69 272,76 246,82 221,70 217,66"
    private val AUTRE_ALLEZ = "49,76 145,73 173,74 202,74 231,73 262,72 295,72 322,72 356,76 387,79 415,82 441,86 468,91 492,98 517,104 550,110 587,116 616,120 646,125 676,131 703,137 737,147 768,155 793,159 767,156 739,149 714,144 685,138 657,134 628,128 596,122 569,117 541,113 509,106 483,101 456,94 429,91 401,89 374,88 349,87 323,91 298,94 273,96 248,95 223,100 208,99"
    private val TOUJOURS_ROBOTS = "423,64 515,84 544,84 569,81 604,75 634,70 664,66 690,63 725,63 750,65 779,67 810,71 837,74 853,97 842,124 824,149 805,172 788,191 770,210 751,232 733,250 713,268 693,286 669,297 643,294 633,271 646,247 666,229 684,210 694,187 700,159 717,137 727,112 705,92 681,74 651,59 620,50 595,48 569,48 542,51 516,55 491,55 463,52 435,51 408,53 383,56 358,61 336,75 318,92 300,112 283,132 264,152 246,170 227,188 206,202 189,204"
    private val TOUJOURS_TOBIE = "451,70 539,88 566,84 589,75 620,67 644,64 678,61 713,59 747,59 773,60 798,63 823,64 849,72 857,96 841,124 824,143 806,165 788,188 769,214 750,239 732,257 712,275 692,291 677,270 680,244 689,217 700,192 711,164 719,138 730,116 713,95 684,89 648,83 621,79 590,76 556,74 530,71 497,66 461,60 436,56 403,52 373,51 344,55 316,65 294,79 279,104 260,125 242,143 222,165 205,183 185,202 174,208"

    /** Votre façon de tracer un mot, apprise d'un tracé effacé puis réécrit, sert au tracé suivant. */
    @Test fun learnedShapes() {
        val e = Suggest(engine.dicts, UserWords()).also { it.proximity = proxFromReport(PIXEL_GEOMETRY) }
        val g = e.gestures
        fun first(t: String) = g.decode(GesturePath.decode(t), Context(null, false)).first().text
        assertTrue(first(AUTRE_ALLEZ) != "autre")
        assertTrue(first(TOUJOURS_TOBIE) != "toujours")
        // « aime » tracé, effacé, puis « autre » écrit : la prochaine fois, c'est « autre ».
        assertTrue(g.learnErased("autre", g.shape(GesturePath.decode(AUTRE_AIME))!!))
        assertEquals("autre", first(AUTRE_ALLEZ))
        // « toujours » : le virage o → j est coupé (pas d'alignement), mais début et fin concordent.
        assertTrue(g.learnErased("toujours", g.shape(GesturePath.decode(TOUJOURS_ROBOTS))!!))
        assertEquals("toujours", first(TOUJOURS_TOBIE))
        // Un tracé qui ne peut pas être celui du mot (ni début ni fin) n'est pas appris.
        assertTrue(!g.learnErased("bonjour", g.shape(GesturePath.decode(AUTRE_AIME))!!))
        // Gardé dans le fichier des mots appris.
        val again = Suggest(engine.dicts, UserWords().also { it.load(e.user.serialize()) }).also { it.proximity = e.proximity }
        assertEquals("autre", again.gestures.decode(GesturePath.decode(AUTRE_ALLEZ), Context(null, false)).first().text)
        // « autre » effacé à son tour sur ce tracé : la forme s'en va.
        g.forgetShape("autre", g.shape(GesturePath.decode(AUTRE_AIME))!!)
        assertTrue(first(AUTRE_ALLEZ) != "autre")
    }

    /** Une forme apprise ne prend pas la place d'un mot bien tracé qui n'a rien à voir. */
    @Test fun learnedShapeLeavesOthers() {
        val e = Suggest(engine.dicts, UserWords()).also { it.proximity = prox }
        val rnd = Random(3)
        for (w in listOf("autre", "toujours", "maison", "bonjour")) e.gestures.learnShape(w, e.gestures.shape(trace(w, rnd))!!)
        for (w in listOf("aime", "allez", "tous", "raison", "jour", "merci", "demain")) {
            val t = trace(w, Random(11))
            assertEquals(w, Dictionary.keyOf(e.gestures.decode(t, Context(null, false)).first().text).let { k -> if (k == Dictionary.keyOf(w)) w else k })
        }
    }
}
