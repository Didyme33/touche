package com.didyme.touche.gif

import java.io.ByteArrayOutputStream

/**
 * Lit la structure d'un WebP animé (conteneur RIFF : ANIM, ANMF). Android sait afficher ces
 * fichiers mais pas en donner les images une à une : chaque image est donc réemballée en WebP
 * fixe, que le décodeur du système sait lire, et l'assemblage se fait ensuite sur un canevas.
 */
class WebpAnim private constructor(val width: Int, val height: Int, val frames: List<Frame>) {

    class Frame(
        val x: Int, val y: Int, val width: Int, val height: Int,
        val durationMs: Int,
        /** Mélange avec l'image précédente (sinon, remplace la zone). */
        val blend: Boolean,
        /** Zone effacée (transparente) après affichage. */
        val dispose: Boolean,
        /** WebP fixe autonome. */
        val webp: ByteArray,
    )

    companion object {
        /** null si ce n'est pas un WebP animé (WebP fixe, ou fichier abîmé). */
        fun parse(b: ByteArray): WebpAnim? = try { read(b) } catch (_: IndexOutOfBoundsException) { null }

        private fun read(b: ByteArray): WebpAnim? {
            if (b.size < 30 || tag(b, 0) != "RIFF" || tag(b, 8) != "WEBP") return null
            var w = 0
            var h = 0
            var animated = false
            val frames = ArrayList<Frame>()
            forEachChunk(b, 12, b.size) { t, at, size ->
                when (t) {
                    "VP8X" -> { w = u24(b, at + 4) + 1; h = u24(b, at + 7) + 1 }
                    "ANIM" -> animated = true
                    "ANMF" -> frame(b, at, size)?.let { frames += it }
                }
            }
            if (!animated || frames.isEmpty() || w <= 0 || h <= 0) return null
            return WebpAnim(w, h, frames)
        }

        private fun frame(b: ByteArray, at: Int, size: Int): Frame? {
            val flags = b[at + 15].toInt()
            var alph: Pair<Int, Int>? = null
            var image: Triple<String, Int, Int>? = null
            forEachChunk(b, at + 16, at + size) { t, cAt, cSize ->
                when (t) {
                    "ALPH" -> alph = cAt to cSize
                    "VP8 ", "VP8L" -> if (image == null) image = Triple(t, cAt, cSize)
                }
            }
            val (kind, iAt, iSize) = image ?: return null
            val fw = u24(b, at + 6) + 1
            val fh = u24(b, at + 9) + 1
            val out = ByteArrayOutputStream()
            val a = alph
            if (kind == "VP8 " && a != null) {
                // Image avec une couche alpha à part : il faut l'en-tête étendu VP8X.
                val vp8x = ByteArray(10)
                vp8x[0] = 0x10
                put24(vp8x, 4, fw - 1); put24(vp8x, 7, fh - 1)
                chunk(out, "VP8X", vp8x, 0, 10)
                chunk(out, "ALPH", b, a.first, a.second)
            }
            chunk(out, kind, b, iAt, iSize)
            val body = out.toByteArray()
            val file = ByteArrayOutputStream(body.size + 12)
            file.write("RIFF".toByteArray()); le32(file, body.size + 4); file.write("WEBP".toByteArray()); file.write(body)
            return Frame(
                x = u24(b, at) * 2, y = u24(b, at + 3) * 2, width = fw, height = fh,
                durationMs = u24(b, at + 12),
                blend = flags and 2 == 0, dispose = flags and 1 != 0,
                webp = file.toByteArray(),
            )
        }

        /** Parcourt les blocs RIFF de [from] à [to] : (nom, début des données, taille). */
        private inline fun forEachChunk(b: ByteArray, from: Int, to: Int, f: (String, Int, Int) -> Unit) {
            var p = from
            while (p + 8 <= to) {
                val size = u32(b, p + 4)
                if (size < 0 || p + 8 + size > to) break
                f(tag(b, p), p + 8, size)
                p += 8 + size + (size and 1)
            }
        }

        private fun chunk(out: ByteArrayOutputStream, t: String, b: ByteArray, at: Int, size: Int) {
            out.write(t.toByteArray()); le32(out, size); out.write(b, at, size)
            if (size and 1 == 1) out.write(0)
        }

        private fun tag(b: ByteArray, at: Int) = String(b, at, 4, Charsets.ISO_8859_1)
        private fun u24(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or (b[at + 1].toInt() and 0xFF shl 8) or (b[at + 2].toInt() and 0xFF shl 16)
        private fun u32(b: ByteArray, at: Int) = u24(b, at) or (b[at + 3].toInt() and 0xFF shl 24)
        private fun put24(b: ByteArray, at: Int, v: Int) { b[at] = v.toByte(); b[at + 1] = (v shr 8).toByte(); b[at + 2] = (v shr 16).toByte() }
        private fun le32(o: ByteArrayOutputStream, v: Int) { o.write(v and 0xFF); o.write(v shr 8 and 0xFF); o.write(v shr 16 and 0xFF); o.write(v ushr 24) }
    }
}
