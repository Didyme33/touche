package com.didyme.touche.gif

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

/**
 * Prépare un sticker à l'import : bords transparents rognés, image centrée sur 512 × 512 px
 * (la taille des stickers dans les messageries), transparence gardée, en WebP. Un WebP animé
 * est gardé tel quel : Android ne sait pas en écrire.
 */
object StickerMaker {
    const val SIZE = 512
    private const val MARGIN = 8
    /** Alpha en dessous duquel un pixel compte comme transparent (ombres très légères, bruit). */
    private const val ALPHA_MIN = 8

    /** Le sticker prêt à ranger, ou null si l'image est illisible ou entièrement transparente. */
    fun make(bytes: ByteArray): ByteArray? {
        if (WebpAnim.parse(bytes) != null) return bytes
        val src = decode(bytes) ?: return null
        val box = opaqueBounds(src) ?: return null
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val room = (SIZE - 2 * MARGIN).toFloat()
        val scale = minOf(room / box.width(), room / box.height())
        val w = Math.round(box.width() * scale)
        val h = Math.round(box.height() * scale)
        val left = (SIZE - w) / 2
        val top = (SIZE - h) / 2
        Canvas(out).drawBitmap(src, box, Rect(left, top, left + w, top + h), Paint(Paint.FILTER_BITMAP_FLAG))
        src.recycle()
        return ByteArrayOutputStream().use { o ->
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= 30) out.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, o)
            else out.compress(Bitmap.CompressFormat.WEBP, 100, o)
            out.recycle()
            o.toByteArray()
        }
    }

    /** La version PNG (fixe) d'un sticker, pour les apps qui refusent le WebP. */
    fun png(src: File, out: File): Boolean {
        val b = decode(src.readBytes()) ?: return false
        val tmp = File(out.path + ".tmp")
        tmp.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b.recycle()
        return tmp.renameTo(out)
    }

    /** Une image fixe (la première d'une animation), en ARGB, ramenée à 2048 px au plus. */
    private fun decode(bytes: ByteArray): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val big = maxOf(info.size.width, info.size.height)
            if (big > 2048) d.setTargetSampleSize(big / 2048 + 1)
        }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
    } catch (_: Exception) { null }

    /** Le plus petit rectangle qui contient tous les pixels visibles ; null si l'image est vide. */
    private fun opaqueBounds(b: Bitmap): Rect? {
        val w = b.width
        val h = b.height
        val row = IntArray(w)
        var l = w; var t = h; var r = -1; var bot = -1
        for (y in 0 until h) {
            b.getPixels(row, 0, w, 0, y, w, 1)
            var first = -1; var last = -1
            for (x in 0 until w) if ((row[x] ushr 24) >= ALPHA_MIN) { if (first < 0) first = x; last = x }
            if (first < 0) continue
            if (first < l) l = first
            if (last > r) r = last
            if (y < t) t = y
            bot = y
        }
        return if (r < 0) null else Rect(l, t, r + 1, bot + 1)
    }
}
