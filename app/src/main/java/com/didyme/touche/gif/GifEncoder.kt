package com.didyme.touche.gif

import java.io.OutputStream

/** Des images à la suite, de même taille, parcourues deux fois (palette, puis écriture). */
interface FrameSource : java.io.Closeable {
    val width: Int
    val height: Int
    /** Appelle [frame] pour chaque image : pixels ARGB (réutilisables), durée en millisecondes. */
    fun forEach(frame: (pixels: IntArray, delayMs: Int) -> Unit)
    override fun close() {}
}

/**
 * Écrit un GIF animé (GIF89a, en boucle), Kotlin pur. Une seule palette pour toutes les images
 * (coupe médiane sur les couleurs réduites à 5 bits par canal), pour éviter le scintillement ;
 * un index transparent si des pixels le sont.
 */
object GifEncoder {

    fun encode(src: FrameSource, out: OutputStream) {
        val w = src.width
        val h = src.height
        // 1re passe : histogramme des couleurs.
        val hist = IntArray(1 shl 15)
        var transparent = false
        src.forEach { px, _ ->
            for (p in px) {
                if (p ushr 24 < 128) transparent = true else hist[key(p)]++
            }
        }
        val palette = palette(hist, if (transparent) 255 else 256)
        val map = nearest(hist, palette)
        val tIndex = if (transparent) 255 else -1

        val b = Bits(out)
        b.bytes("GIF89a".toByteArray())
        b.short(w); b.short(h)
        b.byte(0xF7); b.byte(0); b.byte(0)              // palette globale de 256 couleurs
        for (i in 0 until 256) {
            val c = palette.getOrElse(i) { 0 }
            b.byte(c shr 16 and 0xFF); b.byte(c shr 8 and 0xFF); b.byte(c and 0xFF)
        }
        b.bytes(byteArrayOf(0x21, 0xFF.toByte(), 0x0B)); b.bytes("NETSCAPE2.0".toByteArray())
        b.bytes(byteArrayOf(3, 1, 0, 0, 0))               // boucle infinie

        // 2e passe : chaque image, indexée puis compressée.
        val indices = ByteArray(w * h)
        val lzw = Lzw()
        var elapsed = 0L
        src.forEach { px, delay ->
            for (i in px.indices) {
                val p = px[i]
                indices[i] = (if (p ushr 24 < 128) tIndex else map[key(p)]).toByte()
            }
            // Durées en centièmes, arrondies sans dériver ; moins de 2 est ralenti par les lecteurs.
            val cs = maxOf(2L, (elapsed + delay + 5) / 10 - (elapsed + 5) / 10).toInt()
            elapsed += delay
            b.bytes(byteArrayOf(0x21, 0xF9.toByte(), 4))
            // Transparent : chaque image remplace la précédente (« restaurer le fond »).
            b.byte(if (transparent) (2 shl 2) or 1 else 1 shl 2)
            b.short(cs); b.byte(if (transparent) tIndex else 0); b.byte(0)
            b.byte(0x2C); b.short(0); b.short(0); b.short(w); b.short(h); b.byte(0)
            lzw.write(indices, b)
        }
        b.byte(0x3B)
        out.flush()
    }

    private fun key(p: Int) = (p shr 9 and 0x7C00) or (p shr 6 and 0x3E0) or (p shr 3 and 0x1F)

    private fun rgbOf(k: Int): Triple<Int, Int, Int> = Triple((k shr 10) * 8 + 4, (k shr 5 and 31) * 8 + 4, (k and 31) * 8 + 4)

    /** Coupe médiane : au plus [max] couleurs (RGB) pour les teintes de l'histogramme. */
    internal fun palette(hist: IntArray, max: Int): IntArray {
        val used = hist.indices.filter { hist[it] > 0 }.toIntArray()
        if (used.isEmpty()) return IntArray(1)
        val boxes = ArrayList<IntArray>().apply { add(used) }
        while (boxes.size < max) {
            // La boîte la plus étendue (pondérée par le nombre de pixels) est coupée en deux.
            var best = -1
            var bestScore = 0L
            var bestAxis = 0
            for ((bi, box) in boxes.withIndex()) {
                if (box.size < 2) continue
                for (axis in 0..2) {
                    var lo = 31; var hi = 0
                    for (k in box) { val v = channel(k, axis); if (v < lo) lo = v; if (v > hi) hi = v }
                    var n = 0L
                    for (k in box) n += hist[k]
                    val score = (hi - lo).toLong() * n
                    if (score > bestScore) { bestScore = score; best = bi; bestAxis = axis }
                }
            }
            if (best < 0) break
            val box = boxes[best].sortedBy { channel(it, bestAxis) }
            var total = 0L
            for (k in box) total += hist[k]
            var acc = 0L
            var cut = 1
            for (i in box.indices) {
                acc += hist[box[i]]
                if (acc * 2 >= total) { cut = (i + 1).coerceIn(1, box.size - 1); break }
            }
            boxes[best] = box.subList(0, cut).toIntArray()
            boxes += box.subList(cut, box.size).toIntArray()
        }
        return IntArray(boxes.size) { i ->
            var r = 0L; var g = 0L; var bl = 0L; var n = 0L
            for (k in boxes[i]) {
                val c = hist[k].toLong()
                val (cr, cg, cb) = rgbOf(k)
                r += cr * c; g += cg * c; bl += cb * c; n += c
            }
            ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (bl / n).toInt()
        }
    }

    private fun channel(k: Int, axis: Int) = when (axis) { 0 -> k shr 10; 1 -> k shr 5 and 31; else -> k and 31 }

    /** Pour chaque teinte présente, l'index de la couleur la plus proche de la palette. */
    private fun nearest(hist: IntArray, palette: IntArray): IntArray {
        val map = IntArray(hist.size)
        for (k in hist.indices) {
            if (hist[k] == 0) continue
            val (r, g, b) = rgbOf(k)
            var best = 0
            var bestD = Int.MAX_VALUE
            for ((i, c) in palette.withIndex()) {
                val dr = r - (c shr 16 and 0xFF); val dg = g - (c shr 8 and 0xFF); val db = b - (c and 0xFF)
                val d = 2 * dr * dr + 4 * dg * dg + 3 * db * db
                if (d < bestD) { bestD = d; best = i }
            }
            map[k] = best
        }
        return map
    }

    // --- LZW (codes de 9 à 12 bits) ------------------------------------------------------------

    private const val CLEAR = 256
    private const val EOI = 257

    /** Tables d'un encodage, réutilisées d'une image à l'autre (8 Mo). */
    private class Lzw {
        val table = IntArray(4096 shl 8)
        val stamp = IntArray(4096 shl 8)
        var gen = 0

        fun write(data: ByteArray, b: Bits) {
            b.byte(8)
            gen++
            var next = EOI + 1
            var nBits = 9
            var maxCode = (1 shl nBits) - 1
            var clearFlag = false
            b.startBlocks()

            fun output(code: Int) {
                b.code(code, nBits)
                if (clearFlag) {
                    nBits = 9; maxCode = (1 shl nBits) - 1; clearFlag = false
                } else if (next > maxCode) {
                    nBits++
                    maxCode = if (nBits == 12) 4096 else (1 shl nBits) - 1
                }
            }

            output(CLEAR)
            var prefix = data[0].toInt() and 0xFF
            for (i in 1 until data.size) {
                val c = data[i].toInt() and 0xFF
                val k = (prefix shl 8) or c
                if (stamp[k] == gen) { prefix = table[k]; continue }
                output(prefix)
                prefix = c
                if (next < 4096) {
                    table[k] = next++; stamp[k] = gen
                } else {
                    gen++; next = EOI + 1; clearFlag = true
                    output(CLEAR)
                }
            }
            output(prefix)
            output(EOI)
            b.endBlocks()
        }
    }

    /** Écriture par octets, et par codes de longueur variable en sous-blocs de 255 octets. */
    private class Bits(private val out: OutputStream) {
        private val block = ByteArray(255)
        private var n = 0
        private var acc = 0
        private var accBits = 0

        fun byte(v: Int) = out.write(v)
        fun bytes(v: ByteArray) = out.write(v)
        fun short(v: Int) { out.write(v and 0xFF); out.write(v shr 8 and 0xFF) }

        fun startBlocks() { n = 0; acc = 0; accBits = 0 }
        fun code(code: Int, bits: Int) {
            acc = acc or (code shl accBits)
            accBits += bits
            while (accBits >= 8) { put(acc and 0xFF); acc = acc ushr 8; accBits -= 8 }
        }
        private fun put(v: Int) {
            block[n++] = v.toByte()
            if (n == 255) flush()
        }
        private fun flush() {
            if (n == 0) return
            out.write(n); out.write(block, 0, n); n = 0
        }
        fun endBlocks() {
            if (accBits > 0) put(acc and 0xFF)
            acc = 0; accBits = 0
            flush()
            out.write(0)
        }
    }
}
