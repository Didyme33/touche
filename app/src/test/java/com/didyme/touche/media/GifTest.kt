package com.didyme.touche.media

import com.didyme.touche.gif.FrameSource
import com.didyme.touche.gif.GifEncoder
import com.didyme.touche.gif.MyGifs
import com.didyme.touche.gif.WebpAnim
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** Conversion en GIF : écriture (relue par le lecteur GIF de Java), lecture des WebP animés. */
class GifTest {
    private fun res(name: String) = File("src/test/resources/gif/$name").readBytes()

    /** [n] images w×h : un dégradé qui se décale, et une bande transparente si [alpha]. */
    private fun source(w: Int, h: Int, n: Int, alpha: Boolean, delay: Int = 100) = object : FrameSource {
        override val width = w
        override val height = h
        override fun forEach(frame: (IntArray, Int) -> Unit) {
            val px = IntArray(w * h)
            for (f in 0 until n) {
                for (y in 0 until h) for (x in 0 until w) {
                    val a = if (alpha && x < 4) 0 else 255
                    val r = (x * 255 / w + f * 20) % 256
                    val g = y * 255 / h
                    val b = (f * 60) % 256
                    px[y * w + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
                frame(px, delay)
            }
        }
    }

    /** Une image lue : pixels ARGB (0 = transparent). */
    private class Img(val width: Int, val height: Int, val px: IntArray) {
        fun getRGB(x: Int, y: Int) = px[y * width + x]
    }

    /** Lecteur GIF minimal, indépendant de l'encodeur (palette globale, images pleines). */
    private fun readGif(b: ByteArray): Pair<List<Img>, List<Int>> {
        fun u16(i: Int) = (b[i].toInt() and 255) or (b[i + 1].toInt() and 255 shl 8)
        val w = u16(6); val h = u16(8)
        val flags = b[10].toInt() and 255
        val size = 2 shl (flags and 7)
        val pal = IntArray(size) { i -> val o = 13 + 3 * i; (b[o].toInt() and 255 shl 16) or (b[o + 1].toInt() and 255 shl 8) or (b[o + 2].toInt() and 255) }
        var p = 13 + 3 * size
        val images = ArrayList<Img>(); val delays = ArrayList<Int>()
        var trans = -1
        while (p < b.size) {
            when (b[p].toInt() and 255) {
                0x21 -> {
                    val label = b[p + 1].toInt() and 255
                    if (label == 0xF9) { delays += u16(p + 4); trans = if (b[p + 3].toInt() and 1 == 1) b[p + 6].toInt() and 255 else -1 }
                    p += 2
                    while (b[p].toInt() != 0) p += (b[p].toInt() and 255) + 1
                    p++
                }
                0x2C -> {
                    p += 10
                    val min = b[p++].toInt()
                    val data = ByteArrayOutputStream()
                    while (b[p].toInt() != 0) { val n = b[p].toInt() and 255; data.write(b, p + 1, n); p += n + 1 }
                    p++
                    val idx = lzwDecode(data.toByteArray(), min, w * h)
                    images += Img(w, h, IntArray(w * h) { i -> if (idx[i] == trans) 0 else 0xFF000000.toInt() or pal[idx[i]] })
                }
                0x3B -> break
                else -> error("octet inattendu à $p")
            }
        }
        return images to delays
    }

    private fun lzwDecode(d: ByteArray, min: Int, n: Int): IntArray {
        val clear = 1 shl min
        val eoi = clear + 1
        val out = IntArray(n)
        var o = 0
        val prefix = IntArray(4096); val suffix = IntArray(4096); val first = IntArray(4096) { it }
        val stack = IntArray(4096)
        var size = min + 1; var next = eoi + 1; var prev = -1; var bit = 0
        while (true) {
            var code = 0
            for (i in 0 until size) if ((d[(bit + i) / 8].toInt() shr ((bit + i) % 8)) and 1 == 1) code = code or (1 shl i)
            bit += size
            if (code == clear) { size = min + 1; next = eoi + 1; prev = -1; continue }
            if (code == eoi) break
            if (prev < 0) { out[o++] = code; prev = code; continue }
            var sp = 0
            if (code >= next) stack[sp++] = first[prev]          // cas « KwKwK »
            var c = if (code < next) code else prev
            while (c > eoi) { stack[sp++] = suffix[c]; c = prefix[c] }
            stack[sp++] = c
            while (sp > 0) out[o++] = stack[--sp]
            if (next < 4096) { prefix[next] = prev; suffix[next] = c; first[next] = first[prev]; next++ }
            if (next == 1 shl size && size < 12) size++
            prev = code
        }
        assertEquals(n, o)
        return out
    }

    @Test fun gifIsReadBackWithAllFramesAndColors() {
        val out = ByteArrayOutputStream()
        GifEncoder.encode(source(120, 90, 12, alpha = false, delay = 83), out)
        val bytes = out.toByteArray()
        File("build/test-gif.gif").writeBytes(bytes)   // pour un contrôle à la main (ffprobe…)
        assertEquals("GIF89a", String(bytes, 0, 6))
        val (images, delays) = readGif(bytes)
        assertEquals(12, images.size)
        assertEquals(120, images[0].width)
        // 83 ms → 8 ou 9 centièmes, sans dériver : 12 × 83 ms ≈ 100 cs.
        assertEquals(100, delays.sum())
        // Couleurs proches de l'original (palette de 256 sur des dégradés : écart modéré).
        val src = IntArray(120 * 90)
        var worst = 0
        source(120, 90, 12, false).forEach { px, _ -> px.copyInto(src) } // dernière image
        val last = images.last()
        for (y in 0 until 90 step 7) for (x in 0 until 120 step 7) {
            val a = src[y * 120 + x]; val b = last.getRGB(x, y)
            for (sh in intArrayOf(16, 8, 0)) worst = maxOf(worst, Math.abs((a shr sh and 255) - (b shr sh and 255)))
        }
        assertTrue("écart de couleur $worst", worst <= 40)
    }

    @Test fun transparencyIsKept() {
        val out = ByteArrayOutputStream()
        GifEncoder.encode(source(40, 30, 3, alpha = true), out)
        val (images, _) = readGif(out.toByteArray())
        assertEquals(3, images.size)
        assertEquals(0, images[1].getRGB(1, 10) ushr 24)
        assertEquals(255, images[1].getRGB(20, 10) ushr 24)
    }

    @Test fun bigFramesStayValid() {
        // Beaucoup de couleurs différentes : la table LZW se remplit et repart à zéro.
        val src = object : FrameSource {
            override val width = 320
            override val height = 320
            override fun forEach(frame: (IntArray, Int) -> Unit) {
                val r = java.util.Random(1)
                val px = IntArray(320 * 320) { 0xFF000000.toInt() or r.nextInt(0x1000000) }
                frame(px, 50); frame(px, 50)
            }
        }
        val out = ByteArrayOutputStream()
        GifEncoder.encode(src, out)
        File("build/test-gif-noise.gif").writeBytes(out.toByteArray())
        val (images, _) = readGif(out.toByteArray())
        assertEquals(2, images.size)
        assertEquals(320, images[1].height)
    }

    @Test fun animatedWebpFramesAreRepacked() {
        val lossless = WebpAnim.parse(res("lossless.webp"))
        assertNotNull(lossless)
        assertEquals(64, lossless!!.width)
        assertEquals(5, lossless.frames.size)
        assertEquals(200, lossless.frames[0].durationMs)
        for (f in lossless.frames) {
            assertEquals("RIFF", String(f.webp, 0, 4))
            assertEquals("WEBP", String(f.webp, 8, 4))
            assertEquals(f.webp.size - 8, (f.webp[4].toInt() and 255) or (f.webp[5].toInt() and 255 shl 8) or (f.webp[6].toInt() and 255 shl 16))
            assertEquals("VP8L", String(f.webp, 12, 4))
        }
        // Image avec couche alpha séparée : VP8X + ALPH + VP8.
        val alpha = WebpAnim.parse(res("alpha.webp"))!!
        assertEquals(3, alpha.frames.size)
        val f = alpha.frames[0].webp
        assertEquals("VP8X", String(f, 12, 4))
        assertEquals(0x10, f[20].toInt())
        assertEquals("ALPH", String(f, 30, 4))
        // Un WebP fixe n'est pas animé.
        assertNull(WebpAnim.parse(res("still.webp")))
        assertNull(WebpAnim.parse(ByteArray(40)))
    }

    @Test fun realTypeIsReadFromTheFile() {
        assertEquals("image/webp", MyGifs.sniff(res("lossless.webp").copyOf(16)))
        assertEquals("video/mp4", MyGifs.sniff(res("clip.mp4").copyOf(16)))
        assertEquals("image/gif", MyGifs.sniff("GIF89a0000000000".toByteArray()))
        assertNull(MyGifs.sniff(ByteArray(16)))
        // Un « GIF » qui est en fait un WebP est rangé comme WebP, et aura sa version GIF.
        val dir = Files.createTempDirectory("gifs").toFile()
        val gifs = MyGifs(dir)
        val g = gifs.add(ByteArrayInputStream(res("lossless.webp")), "image/gif", listOf("bravo"), true, 1)!!
        assertEquals("image/webp", g.mime)
        assertEquals("webp", g.ext)
        assertTrue(gifs.needsGifVersion(g))
        assertArrayEquals(res("lossless.webp"), gifs.file(g).readBytes())
        dir.deleteRecursively()
    }
}
